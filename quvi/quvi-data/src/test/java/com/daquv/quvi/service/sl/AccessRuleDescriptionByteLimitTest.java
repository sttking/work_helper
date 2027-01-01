package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Purpose: boundary — Access Rule 의 사용자에게 보일 설명은 UTF-8 500바이트까지 받는다. 컬럼 폭이 바이트인 DB(Oracle)에서도
 * 받은 설명이 저장에서 터지지 않는 길이다 — 한글은 166자까지, ASCII 는 500자까지. 규칙 식·적용 조건도 같은 이유로 4000바이트에서
 * DB 오류가 아니라 길이 안내로 거절된다.
 */
class AccessRuleDescriptionByteLimitTest extends BaseSlIntegrationTest {

    @Autowired private SemanticAccessRuleService accessService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;

    @Test
    void 한글_167자는_거절된다() {
        SemanticTable model = branchTable();

        assertThatThrownBy(() -> save(model, "가".repeat(167)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("UTF-8 500바이트");
    }

    @Test
    void ASCII_501자는_거절된다() {
        SemanticTable model = branchTable();

        assertThatThrownBy(() -> save(model, "a".repeat(501)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("UTF-8 500바이트");
    }

    @Test
    void 한글_166자와_ASCII_500자는_길이로_거절되지_않는다() {
        SemanticTable model = branchTable();

        // 길이 검사를 지나면 규칙 검증(엔진)으로 간다 — 여기서 보는 것은 길이로 막히지 않는다는 것뿐이다.
        for (String description : List.of("가".repeat(166), "a".repeat(500))) {
            Throwable thrown = catchThrowable(() -> save(model, description));
            assertThat(thrown == null ? "" : String.valueOf(thrown.getMessage()))
                    .as("%d자 설명", description.length())
                    .doesNotContain("바이트")
                    .doesNotContain("설명");
        }
    }

    @Test
    void 한글_1334자_규칙_식과_적용_조건은_DB에_닿기_전에_거절된다() {
        SemanticTable model = branchTable();
        String longKorean = "'" + "가".repeat(1334) + "'";

        assertThatThrownBy(() -> saveRule(model, "dept_no = " + longKorean, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("규칙 식").hasMessageContaining("UTF-8 4000바이트");
        assertThatThrownBy(() -> saveRule(model, "dept_no = 1", "region = " + longKorean))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("적용 조건").hasMessageContaining("UTF-8 4000바이트");
    }

    private void saveRule(SemanticTable model, String expression, String condition) {
        accessService.saveConfig(model.getVersionId(), model.getTableId(), SlAccessRuleDto.builder()
                .rules(List.of(SlAccessRuleDto.Rule.builder()
                        .type("where").enforcement("mandatory").expression(expression).condition(condition).build()))
                .build());
    }

    private void save(SemanticTable model, String description) {
        accessService.saveConfig(model.getVersionId(), model.getTableId(), SlAccessRuleDto.builder()
                .rules(List.of(SlAccessRuleDto.Rule.builder()
                        .type("where").enforcement("mandatory").expression("dept_no = 1")
                        .description(description).build()))
                .build());
    }

    private SemanticTable branchTable() {
        LayerVersion branch = versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1)).version(1).branchName("rls-desc")
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build());
        return tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(1))
                .name("Orders").tableName("orders").build());
    }
}
