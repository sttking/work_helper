package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;

/**
 * Purpose: invariant — 결과의 「적용된 권한」 은 이 SQL 에 실제로 들어간 규칙을 Model 이름·규칙 종류·운영자가 쓴
 * 사용자용 설명으로만 말하고, 규칙 표현식·권한값·물리 테이블명은 사용자에게 내보내지 않는다.
 *
 * Rule: AS-C2, AS-I9
 */
@DisplayName("적용된 권한 — 사용자에게 나가는 사본")
class AccessDisclosureTest {

    private static Map<String, Object> rule(String type, String enforcement, String expression, String description) {
        Map<String, Object> r = new HashMap<>(Map.of("type", type, "enforcement", enforcement, "expression", expression));
        if (description != null) {
            r.put("description", description);
        }
        return r;
    }

    private static Map<String, Object> manifest(List<Map<String, Object>> rules) {
        return Map.of("semantic_tables", List.of(Map.of(
                        "name", "계좌",
                        "node_relation", Map.of("alias", "acct_mst"),
                        "columns", List.of(Map.of("name", "branch", "column", "BRNC_CD"),
                                Map.of("name", "product", "column", "PRDT_CD")),
                        "access_rules", rules)),
                "expressions", List.of());
    }

    private static List<Map<String, Object>> disclose(String sql, List<Map<String, Object>> rules) {
        ShapeResult result = AccessShaper.shape(sql, "postgres", manifest(rules));
        assertThat(result.isApplied()).isTrue();
        return AccessDisclosure.of(result.getAppliedRules());
    }

    @Test
    @DisplayName("Model 이름·종류·설명만 싣고 표현식·권한값·물리 테이블명은 싣지 않는다")
    void carriesOnlyTableTypeAndDescription() {
        List<Map<String, Object>> shown = disclose("SELECT PRDT_CD FROM acct_mst",
                List.of(rule("where", "mandatory",
                        "EXISTS (SELECT 1 FROM auth_branch_user u WHERE u.BRNC_CD = BRNC_CD AND u.USER_ID = 'kim')",
                        "본인 소속 부점의 계좌만")));

        assertThat(shown).containsExactly(Map.of("table", "계좌", "type", "where", "description", "본인 소속 부점의 계좌만"));
        assertThat(shown.toString()).doesNotContain("auth_branch_user", "kim", "acct_mst", "BRNC_CD");
    }

    @Test
    @DisplayName("설명이 없는 규칙은 Model 이름과 종류만 나간다")
    void withoutDescriptionOnlyTableAndType() {
        List<Map<String, Object>> shown = disclose("SELECT PRDT_CD FROM acct_mst",
                List.of(rule("where", "mandatory", "BRNC_CD = '1000'", null)));

        assertThat(shown).containsExactly(Map.of("table", "계좌", "type", "where"));
    }

    @Test
    @DisplayName("건너뛴 best-effort 규칙의 설명은 나가지 않는다 — 실제로 들어간 규칙만 말한다")
    void skippedRuleIsNotDisclosed() {
        List<Map<String, Object>> shown = disclose("SELECT PRDT_CD FROM acct_mst",
                List.of(rule("where", "mandatory", "BRNC_CD = '1000'", "부점 1000 만"),
                        rule("where", "best_effort", "NO_SUCH_COL = 1", "걸리지 않는 규칙")));

        assertThat(shown).containsExactly(Map.of("table", "계좌", "type", "where", "description", "부점 1000 만"));
    }

    @Test
    @DisplayName("셰이핑이 없으면 null 이다")
    void nothingAppliedIsNull() {
        assertThat(AccessDisclosure.of(List.of())).isNull();
        assertThat(AccessDisclosure.of(null)).isNull();
    }
}
