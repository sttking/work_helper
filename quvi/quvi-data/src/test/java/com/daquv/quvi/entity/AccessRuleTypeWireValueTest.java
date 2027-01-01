package com.daquv.quvi.entity;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — rule type 의 wire 토큰은 <b>셰이핑이 어느 자리에 무엇을 넣을지를 고르는
 * 값</b>이다. 셰이핑은 이 토큰을 문자열로 비교해 분기하고, 아는 토큰이 아니면 술어로 읽는다.
 *
 * <p>그래서 토큰이 바뀌면 그 규칙은 사라지지 않고 <b>다른 규칙이 된다</b> — 열람 컬럼 목록이
 * {@code WHERE ({{cols}})} 로 주입돼도 셰이핑은 {@code applied=true} 로 성공하고, 화면에도
 * "적용됨" 으로 보인다. 조용히 틀린 SQL 이 나가는 형태이므로 값을 고정한다.
 *
 * <p>토큰은 저장된 데이터이기도 하다 — export 파일이 이 이름을 그대로 싣는다.
 *
 * Rule: AS-A13
 */
class AccessRuleTypeWireValueTest {

    @Test
    void wireTokensAreFrozen() {
        Map<AccessRuleType, String> expected = new LinkedHashMap<>();
        expected.put(AccessRuleType.WHERE, "where");
        expected.put(AccessRuleType.RELATION, "relation");
        expected.put(AccessRuleType.COLUMN, "column");
        expected.put(AccessRuleType.DENY, "deny");

        assertThat(AccessRuleType.values())
                .as("값을 늘렸다면 여기에도 적는다 — 셰이핑·프롬프트 블록·프론트 select 가 함께 넓어져야 한다")
                .hasSize(expected.size());
        expected.forEach((type, token) ->
                assertThat(type.token()).as("%s", type.name()).isEqualTo(token));
    }

    /**
     * COLUMN·DENY 도 RELATION 처럼 저장 enforcement 와 무관하게 mandatory 다. 근거는 셋 다 다르다 —
     * RELATION 은 생략하면 SQL 이 invalid 이고, COLUMN 은 생략해도 valid 한 채 제한 컬럼이 나가며,
     * DENY 는 못 걸면 그냥 열린다.
     */
    @Test
    void relationColumnAndDenyAreAlwaysMandatory() {
        for (AccessRuleType type : new AccessRuleType[]{
                AccessRuleType.RELATION, AccessRuleType.COLUMN, AccessRuleType.DENY}) {
            SemanticAccessRule rule = SemanticAccessRule.builder()
                    .tableId(1L).versionId(1L).ruleType(type)
                    .enforcement(AccessRuleEnforcement.BEST_EFFORT)
                    .expression("{{x}}")
                    .build();

            assertThat(rule.getEnforcement()).as("%s", type.name())
                    .isEqualTo(AccessRuleEnforcement.MANDATORY);
        }
    }

    /**
     * 모델의 규칙 목록 키는 domain 개명(rls → access_shaping) 전 이름으로 저장된 export 가 있어
     * 읽기는 둘 다, 쓰기는 새 키만이다. 새 키가 있으면 옛 키는 보지 않는다.
     */
    @Test
    void manifestKeyReaderPrefersCurrentAndFallsBackToLegacy() {
        List<Map<String, String>> current = List.of(Map.of("type", "where"));
        List<Map<String, String>> legacy = List.of(Map.of("type", "column"));

        assertThat(AccessRuleType.rulesOf(Map.of(AccessRuleType.MANIFEST_KEY, current))).isSameAs(current);
        assertThat(AccessRuleType.rulesOf(Map.of(AccessRuleType.LEGACY_MANIFEST_KEY, legacy))).isSameAs(legacy);
        assertThat(AccessRuleType.rulesOf(Map.of(
                AccessRuleType.MANIFEST_KEY, current,
                AccessRuleType.LEGACY_MANIFEST_KEY, legacy))).isSameAs(current);
        assertThat(AccessRuleType.rulesOf(Map.of("name", "t"))).isNull();
        assertThat(AccessRuleType.rulesOf(Map.of(AccessRuleType.MANIFEST_KEY, "not a list"))).isNull();
        assertThat(AccessRuleType.rulesOf(null)).isNull();
    }

    /**
     * 화면 저장과 가져오기는 이 한 벌로 읽는다 — 표기를 넓히거나 좁히면 두 입구가 같이 바뀐다.
     * 빈 type 은 WHERE, 모르는 type 은 empty(호출자가 거부), 모르는 enforcement 는 MANDATORY(fail-closed).
     */
    @Test
    void inputParsingIsOneRuleForEveryEntryPoint() {
        assertThat(AccessRuleType.parse(null)).contains(AccessRuleType.WHERE);
        assertThat(AccessRuleType.parse("  ")).contains(AccessRuleType.WHERE);
        assertThat(AccessRuleType.parse(" column ")).contains(AccessRuleType.COLUMN);
        assertThat(AccessRuleType.parse("DENY")).contains(AccessRuleType.DENY);
        assertThat(AccessRuleType.parse("mask")).isEmpty();

        assertThat(AccessRuleEnforcement.parse("best_effort")).isEqualTo(AccessRuleEnforcement.BEST_EFFORT);
        assertThat(AccessRuleEnforcement.parse("BEST_EFFORT")).isEqualTo(AccessRuleEnforcement.BEST_EFFORT);
        assertThat(AccessRuleEnforcement.parse(" Best-Effort ")).isEqualTo(AccessRuleEnforcement.BEST_EFFORT);
        assertThat(AccessRuleEnforcement.parse("mandatory")).isEqualTo(AccessRuleEnforcement.MANDATORY);
        assertThat(AccessRuleEnforcement.parse(null)).isEqualTo(AccessRuleEnforcement.MANDATORY);
        assertThat(AccessRuleEnforcement.parse("optional")).isEqualTo(AccessRuleEnforcement.MANDATORY);
    }

    @Test
    void whereKeepsTheStoredEnforcement() {
        SemanticAccessRule rule = SemanticAccessRule.builder()
                .tableId(1L).versionId(1L).ruleType(AccessRuleType.WHERE)
                .enforcement(AccessRuleEnforcement.BEST_EFFORT)
                .expression("a = 1")
                .build();

        assertThat(rule.getEnforcement()).isEqualTo(AccessRuleEnforcement.BEST_EFFORT);
    }
}
