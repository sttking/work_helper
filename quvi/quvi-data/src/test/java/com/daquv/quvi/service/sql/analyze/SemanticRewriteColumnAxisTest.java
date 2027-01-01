package com.daquv.quvi.service.sql.analyze;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — element 축에서는 물리 컬럼이 먼저고 논리 이름이 대체다. 물리 이름으로 저장된 SQL 은
 *          다른 element 의 논리 이름에 가로채이지 않는다 — 그 물리 컬럼이 질의 표면에서 내려간(EXCLUDED) 열이어도 그렇다.
 *
 * Rule: SL-A1
 */
@DisplayName("SL 치환 — element 축은 물리 컬럼 우선")
class SemanticRewriteColumnAxisTest {

    // element a 는 논리 이름이 다르고 물리 acct_no 를 그대로 쓰며, element acct_no 는 다른 물리 컬럼 ACCT_NO_X 를 가리킨다.
    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "Accounts",
                            "node_relation", Map.of("alias", "TB_ACCT"),
                            "columns", List.of(
                                    Map.of("name", "account_number", "column", "acct_no"),
                                    Map.of("name", "acct_no", "column", "ACCT_NO_X"),
                                    Map.of("name", "amount", "column", "AMT")))),
            "expressions", List.of());

    private static SqlAnalyzer.Analysis analyze(String sql) {
        return SqlAnalyzer.analyze(sql, "postgres", MANIFEST, true);
    }

    @Test
    @DisplayName("한정자가 model 이면 물리 컬럼으로 쓴 이름은 다른 element 의 논리 이름으로 바뀌지 않는다")
    void qualifiedPhysicalColumnIsNotCaptured() {
        assertThat(analyze("SELECT Accounts.acct_no FROM Accounts").rewrittenSql())
                .isEqualTo("SELECT TB_ACCT.acct_no FROM TB_ACCT");
    }

    @Test
    @DisplayName("한정자가 없어도 물리 컬럼이 먼저다")
    void unqualifiedPhysicalColumnIsNotCaptured() {
        assertThat(analyze("SELECT acct_no FROM Accounts").rewrittenSql())
                .isEqualTo("SELECT acct_no FROM TB_ACCT");
    }

    @Test
    @DisplayName("물리 컬럼이 아닌 논리 이름은 대체로 여전히 물리 컬럼으로 바뀐다")
    void logicalNameStillFallsBack() {
        assertThat(analyze("SELECT account_number, amount FROM Accounts").rewrittenSql())
                .isEqualTo("SELECT acct_no AS account_number, AMT AS amount FROM TB_ACCT");
    }

    @Test
    @DisplayName("질의 표면에서 내려간 열의 물리 이름도 다른 element 의 논리 이름으로 바뀌지 않는다")
    void inactivePhysicalColumnIsNotCaptured() {
        // 활성 element status 는 STAT_CD 를 가리키고, 숨긴 element 가 물리 컬럼 status 를 가리킨다.
        Map<String, Object> manifest = Map.of(
                "semantic_tables", List.of(Map.of("name", "Accounts",
                        "node_relation", Map.of("alias", "TB_ACCT"),
                        "columns", List.of(Map.of("name", "status", "column", "STAT_CD")),
                        "inactive_columns", List.of(Map.of("name", "status_raw", "column", "status",
                                "visibility", "EXCLUDED")))),
                "expressions", List.of());

        assertThat(SqlAnalyzer.analyze("SELECT a.status FROM Accounts a", "postgres", manifest, true)
                .rewrittenSql()).isEqualTo("SELECT a.status FROM TB_ACCT a");
        assertThat(SqlAnalyzer.analyze("SELECT status FROM TB_ACCT", "postgres", manifest, true)
                .rewrittenSql()).isNull();
    }
}
