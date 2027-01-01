package com.daquv.quvi.dto.setting;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant + incident — `Setting.mergeScalarFields(JsonNode)` 의 **partial update
 *          semantic**: "키 부재 (ignore)" vs "키=null (clear)" vs "키=값 (overwrite)" 의 3-way
 *          구분. JsonNode 기반 (POJO 아닌) 머지로 *null incoming = "clear 의도"* 를 보존.
 *
 *          Incident: eval popover 에서 NL2SQL TIME=5 저장 후 비워서 다시 저장하면 5 가 그대로
 *          남는 버그. 원인 — 머지가 null incoming 을 "변경 없음" 으로 해석. POJO 받아 머지하면
 *          omitted 필드와 null 필드가 구별 안 됨 (둘 다 null 로 들어옴). JsonNode 머지는 키
 *          존재 여부로 두 케이스를 구분.
 *
 *          호출자는 이제 TUI(`/llm`·`/agent`·`/test`) 뿐이다 — 화면과 HTTP 쓰기 경로가 사라져
 *          web 쪽 페어 테스트도 같이 없어졌다. 패치를 만드는 쪽이 빠진 필드를 null 로 채우면
 *          같은 회귀가 난다: 사용자가 한 필드만 바꿔도 나머지가 silent clear.
 *
 *          잠금 사례:
 *          (1) Long / Integer / Double / Boolean / String 모든 타입에서 explicit null → clear,
 *          (2) absent key → preserve existing (모든 필드 unchanged),
 *          (3) **eval popover 페이로드** 회귀 시나리오 — 5 threshold/retention null clear + 3
 *              boolean 토글 적용 + popover 외 필드 영향 X (사용자 의도 정확 매핑),
 *          (4) **boolean false ≠ null**: false 명시는 적용 (boolean falsy 함정 회피),
 *          (5) **non-object input no-op**: `null` / `[]` / java null 모두 변경 없음 (mutation
 *              방지 fail-soft).
 *          (CLAUDE.md `Testing > Test purpose`)
 */
class SettingMergeScalarFieldsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode node(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Setting baseSetting() {
        Setting s = Setting.builder().build();
        s.setWebSearchBackend("existing");
        s.setTableTopK(40);
        s.setAgentContextEnabled(true);
        s.setEvalGlobalTolerance(0.01);
        s.setEvalGlobalIgnoreRowOrder(true);
        s.setEvalGlobalMaxNl2sqlTimeMs(5000L);
        s.setEvalGlobalMaxSqlExecTimeMs(3000L);
        s.setEvalGlobalMaxTotalToolCalls(20);
        s.setEvalRetentionDays(30);
        s.setEvalRetentionMaxRuns(100);
        return s;
    }

    @Test
    void explicitNull_clearsExistingLongField_nl2sqlTime() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"evalGlobalMaxNl2sqlTimeMs\": null}"));
        assertThat(s.getEvalGlobalMaxNl2sqlTimeMs()).isNull();
    }

    @Test
    void explicitNull_clearsExistingLongField_sqlExecTime() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"evalGlobalMaxSqlExecTimeMs\": null}"));
        assertThat(s.getEvalGlobalMaxSqlExecTimeMs()).isNull();
    }

    @Test
    void explicitNull_clearsExistingIntegerField_totalToolCalls() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"evalGlobalMaxTotalToolCalls\": null}"));
        assertThat(s.getEvalGlobalMaxTotalToolCalls()).isNull();
    }

    @Test
    void explicitNull_clearsExistingIntegerField_retentionDays() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"evalRetentionDays\": null}"));
        assertThat(s.getEvalRetentionDays()).isNull();
    }

    @Test
    void explicitNull_clearsExistingIntegerField_retentionMaxRuns() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"evalRetentionMaxRuns\": null}"));
        assertThat(s.getEvalRetentionMaxRuns()).isNull();
    }

    @Test
    void numericValue_overwritesExistingLongField() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"evalGlobalMaxNl2sqlTimeMs\": 9999}"));
        assertThat(s.getEvalGlobalMaxNl2sqlTimeMs()).isEqualTo(9999L);
    }

    @Test
    void absentKey_preservesExistingValue() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{}"));
        assertThat(s.getEvalGlobalMaxNl2sqlTimeMs()).isEqualTo(5000L);
        assertThat(s.getEvalGlobalMaxSqlExecTimeMs()).isEqualTo(3000L);
        assertThat(s.getEvalGlobalMaxTotalToolCalls()).isEqualTo(20);
        assertThat(s.getEvalRetentionDays()).isEqualTo(30);
        assertThat(s.getEvalRetentionMaxRuns()).isEqualTo(100);
        assertThat(s.getWebSearchBackend()).isEqualTo("existing");
        assertThat(s.getTableTopK()).isEqualTo(40);
        assertThat(s.getAgentContextEnabled()).isTrue();
    }

    @Test
    void evalPopoverPayload_clearsThresholdsButKeepsTolerance() {
        // test-eval-settings.js 가 NL2SQL TIME 만 비웠을 때 보내는 페이로드 형태:
        // tolerance/boolean 토글은 값이 있고, 5개 threshold/retention 중 일부는 null.
        Setting s = baseSetting();
        s.mergeScalarFields(node("{"
                + "\"evalGlobalTolerance\": 0.05,"
                + "\"evalGlobalIgnoreRowOrder\": false,"
                + "\"evalGlobalIgnoreColumnOrder\": true,"
                + "\"evalGlobalAllowExtraColumn\": false,"
                + "\"evalGlobalMaxNl2sqlTimeMs\": null,"
                + "\"evalGlobalMaxSqlExecTimeMs\": null,"
                + "\"evalGlobalMaxTotalToolCalls\": null,"
                + "\"evalRetentionDays\": null,"
                + "\"evalRetentionMaxRuns\": null"
                + "}"));

        // threshold/retention 모두 null로 clear
        assertThat(s.getEvalGlobalMaxNl2sqlTimeMs()).isNull();
        assertThat(s.getEvalGlobalMaxSqlExecTimeMs()).isNull();
        assertThat(s.getEvalGlobalMaxTotalToolCalls()).isNull();
        assertThat(s.getEvalRetentionDays()).isNull();
        assertThat(s.getEvalRetentionMaxRuns()).isNull();

        // tolerance / 3 boolean 토글은 정상 적용
        assertThat(s.getEvalGlobalTolerance()).isEqualTo(0.05);
        assertThat(s.getEvalGlobalIgnoreRowOrder()).isFalse();
        assertThat(s.getEvalGlobalIgnoreColumnOrder()).isTrue();
        assertThat(s.getEvalGlobalAllowExtraColumn()).isFalse();

        // popover에 없는 필드는 영향 받지 않음
        assertThat(s.getWebSearchBackend()).isEqualTo("existing");
    }

    @Test
    void booleanFalse_isDistinguishedFromNull_andApplied() {
        Setting s = baseSetting();
        assertThat(s.getAgentContextEnabled()).isTrue();
        s.mergeScalarFields(node("{\"agentContextEnabled\": false}"));
        assertThat(s.getAgentContextEnabled()).isFalse();
    }

    @Test
    void booleanNull_clearsExistingBoolean() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"evalGlobalIgnoreRowOrder\": null}"));
        assertThat(s.getEvalGlobalIgnoreRowOrder()).isNull();
    }

    @Test
    void stringNull_clearsExistingString() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"webSearchBackend\": null}"));
        assertThat(s.getWebSearchBackend()).isNull();
    }

    @Test
    void nonObjectInput_isNoop() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("null"));
        s.mergeScalarFields(node("[]"));
        s.mergeScalarFields(null);
        assertThat(s.getEvalGlobalMaxNl2sqlTimeMs()).isEqualTo(5000L);
        assertThat(s.getWebSearchBackend()).isEqualTo("existing");
    }

    @Test
    void doubleNull_clearsExistingDouble() {
        Setting s = baseSetting();
        s.mergeScalarFields(node("{\"evalGlobalTolerance\": null}"));
        assertThat(s.getEvalGlobalTolerance()).isNull();
    }

    @Test
    void aValueOfTheWrongType_isNotCoercedToZeroOrFalse_andTheFieldStaysAsItWas() {
        Setting s = baseSetting();
        s.setTableTopK(4096);
        s.setEvalGlobalTolerance(0.7);
        s.setAgentContextEnabled(true);

        List<String> malformed = new ArrayList<>();
        s.mergeScalarFields(node("{\"tableTopK\": \"abc\", \"evalGlobalTolerance\": {}, "
                + "\"agentContextEnabled\": \"yes\", \"evalGlobalMaxNl2sqlTimeMs\": \"\"}"), malformed);

        // 오타가 0·false 로 저장되면 한참 뒤 조용히 바뀐 동작으로 나타난다.
        assertThat(s.getTableTopK()).isEqualTo(4096);
        assertThat(s.getEvalGlobalTolerance()).isEqualTo(0.7);
        assertThat(s.getAgentContextEnabled()).isTrue();
        assertThat(s.getEvalGlobalMaxNl2sqlTimeMs()).isEqualTo(5000L);
        assertThat(malformed).containsExactlyInAnyOrder(
                "tableTopK", "evalGlobalTolerance", "agentContextEnabled", "evalGlobalMaxNl2sqlTimeMs");
        assertThat(Setting.malformedScalarKeys(node("{\"tableTopK\": \"abc\"}"))).containsExactly("tableTopK");
    }

    @Test
    void numbersBooleansAndTheirCleanTextFormsAreStillAccepted() {
        Setting s = baseSetting();

        List<String> malformed = new ArrayList<>();
        s.mergeScalarFields(node("{\"tableTopK\": 2048, \"evalGlobalTolerance\": \"0.2\", "
                + "\"agentContextEnabled\": \"false\", \"evalGlobalMaxNl2sqlTimeMs\": 9000}"), malformed);

        assertThat(malformed).isEmpty();
        assertThat(s.getTableTopK()).isEqualTo(2048);
        assertThat(s.getEvalGlobalTolerance()).isEqualTo(0.2);
        assertThat(s.getAgentContextEnabled()).isFalse();
        assertThat(s.getEvalGlobalMaxNl2sqlTimeMs()).isEqualTo(9000L);
    }

    @Test
    void aPatchWithAWrongTypedValueIsRefusedByNameAtTheDoor() {
        assertThatThrownBy(() -> VersionSettingService
                        .requireWellTyped(node("{\"tableTopK\": \"abc\", \"expressionTopK\": 5}")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("tableTopK");
        VersionSettingService.requireWellTyped(node("{\"tableTopK\": 100, \"expressionTopK\": null}"));
    }
}
