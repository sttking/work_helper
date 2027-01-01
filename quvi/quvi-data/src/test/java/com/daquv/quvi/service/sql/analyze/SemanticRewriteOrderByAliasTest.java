package com.daquv.quvi.service.sql.analyze;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — ORDER BY 의 단독 키가 같은 SELECT 의 별칭과 이름이 같으면 그 키는 별칭이라 물리 컬럼으로 바꾸지 않는다. 바꾸면
 * 별칭의 식(NVL·CASE·집계)이 아니라 원래 컬럼으로 정렬해 상위 N 행이 오류 없이 바뀐다. GROUP BY·HAVING 과 ORDER BY 의 식 안에서는
 * 방언이 입력 컬럼을 먼저 보므로 지금처럼 바꾼다.
 *
 * Rule: SL-I2
 */
@DisplayName("SL 치환 — ORDER BY 의 별칭 키는 별칭이다")
class SemanticRewriteOrderByAliasTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "Accounts",
                            "node_relation", Map.of("alias", "tb_acct"),
                            "columns", List.of(
                                    Map.of("name", "balance", "column", "bal_amt"),
                                    Map.of("name", "customer", "column", "cust_nm")))),
            "expressions", List.of());

    private static String rewritten(String sql) {
        return SqlAnalyzer.analyze(sql, "postgres", MANIFEST, true).rewrittenSql();
    }

    @Test
    @DisplayName("ORDER BY 의 단독 키가 같은 SELECT 의 별칭이면 그대로 둔다")
    void anOrderByKeyNamingASelectAliasStaysTheAlias() {
        assertThat(rewritten("SELECT customer, COALESCE(balance, 0) AS balance FROM Accounts ORDER BY balance DESC"))
                .isEqualTo("SELECT cust_nm AS customer, COALESCE(bal_amt, 0) AS balance FROM tb_acct ORDER BY balance DESC");
    }

    @Test
    @DisplayName("ORDER BY 의 식 안, GROUP BY·HAVING, 한정자 붙은 이름은 지금처럼 물리 컬럼으로 바꾼다")
    void otherPositionsStillRewrite() {
        assertThat(rewritten("SELECT COALESCE(balance, 0) AS balance FROM Accounts ORDER BY ABS(balance)"))
                .isEqualTo("SELECT COALESCE(bal_amt, 0) AS balance FROM tb_acct ORDER BY ABS(bal_amt)");
        assertThat(rewritten("SELECT customer AS customer, SUM(balance) AS balance FROM Accounts GROUP BY customer "
                + "HAVING SUM(balance) > 0"))
                .isEqualTo("SELECT cust_nm AS customer, SUM(bal_amt) AS balance FROM tb_acct GROUP BY cust_nm "
                        + "HAVING SUM(bal_amt) > 0");
        assertThat(rewritten("SELECT COALESCE(a.balance, 0) AS balance FROM Accounts a ORDER BY a.balance"))
                .isEqualTo("SELECT COALESCE(a.bal_amt, 0) AS balance FROM tb_acct a ORDER BY a.bal_amt");
    }

    @Test
    @DisplayName("같은 이름의 별칭이 없으면 ORDER BY 의 키도 물리 컬럼으로 바꾼다")
    void anOrderByKeyWithoutSuchAliasRewrites() {
        assertThat(rewritten("SELECT customer AS name FROM Accounts ORDER BY balance"))
                .isEqualTo("SELECT cust_nm AS name FROM tb_acct ORDER BY bal_amt");
    }
}
