package com.daquv.quvi.service.sql.analyze;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 헤더(적재 컬럼 포함)는 문장에 쓴 이름 그대로다. semantic 이름으로 쓴 bare 컬럼은 물리 컬럼 뒤에 그
 * 이름이 별칭으로 붙고, 물리 이름으로 쓴 컬럼에는 별칭을 새로 달지 않는다. 안쪽 서브쿼리·CTE 의 컬럼은 바깥이 같은 이름으로 다시
 * 읽으므로 별칭을 달지 않는다.
 *
 * Rule: SL-I3
 */
@DisplayName("SL 치환 — 결과 헤더는 쓴 이름")
class SemanticRewriteResultHeaderTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "Customers",
                            "node_relation", Map.of("alias", "tb_cust"),
                            "columns", List.of(
                                    Map.of("name", "customer_acct_4", "column", "acct_no"),
                                    Map.of("name", "region", "column", "region")))),
            "expressions", List.of());

    private static SqlAnalyzer.Analysis analyze(String sql) {
        return SqlAnalyzer.analyze(sql, "postgres", MANIFEST, true);
    }

    @Test
    @DisplayName("별칭 없이 고른 element 는 물리 컬럼 뒤에 쓴 이름이 별칭으로 붙는다")
    void bareColumnKeepsItsNameAsHeader() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT customer_acct_4, region FROM Customers");

        assertThat(analysis.rewrittenSql())
                .isEqualTo("SELECT acct_no AS customer_acct_4, region FROM tb_cust");
        assertThat(analysis.selectAliasTrace()).containsKey("customer_acct_4").doesNotContainKey("acct_no");
    }

    @Test
    @DisplayName("물리 이름으로 쓴 컬럼에는 별칭을 달지 않는다 — 헤더는 그 물리 이름이다")
    void physicalColumnKeepsItsWrittenNameAsHeader() {
        SqlAnalyzer.Analysis bare = analyze("SELECT acct_no, customer_acct_4 FROM tb_cust");
        SqlAnalyzer.Analysis qualified = analyze("SELECT c.acct_no FROM Customers c");

        assertThat(bare.rewrittenSql()).isEqualTo("SELECT acct_no, acct_no AS customer_acct_4 FROM tb_cust");
        assertThat(bare.selectAliasTrace()).containsKeys("acct_no", "customer_acct_4");
        assertThat(qualified.rewrittenSql()).isEqualTo("SELECT c.acct_no FROM tb_cust c");
    }

    @Test
    @DisplayName("물리 이름만 쓴 문장은 바꿀 것이 없다")
    void physicalOnlyStatementIsUnchanged() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT acct_no, region FROM tb_cust");

        assertThat(analysis.rewrittenSql()).isNull();
        assertThat(analysis.selectAliasTrace()).containsKeys("acct_no", "region");
    }

    @Test
    @DisplayName("한정자가 붙어도 별칭은 컬럼 뒤에 붙고 인용한 표기는 그대로 따라간다")
    void qualifiedAndQuotedColumnKeepsItsWrittenForm() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT c.\"customer_acct_4\" FROM Customers c");

        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT c.acct_no AS \"customer_acct_4\" FROM tb_cust c");
    }

    @Test
    @DisplayName("agent 가 별칭을 쓴 컬럼에는 별칭을 더 달지 않는다")
    void writtenAliasIsKept() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT customer_acct_4 AS acct FROM Customers");

        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT acct_no AS acct FROM tb_cust");
    }

    @Test
    @DisplayName("함수 안의 element 와 WHERE·ORDER BY 의 element 에는 별칭을 달지 않는다")
    void onlyBareSelectListColumnIsAliased() {
        SqlAnalyzer.Analysis analysis = analyze(
                "SELECT COUNT(customer_acct_4) FROM Customers WHERE customer_acct_4 > '1' ORDER BY customer_acct_4");

        assertThat(analysis.rewrittenSql()).isEqualTo(
                "SELECT COUNT(acct_no) FROM tb_cust WHERE acct_no > '1' ORDER BY acct_no");
    }

    @Test
    @DisplayName("서브쿼리·CTE 안쪽 컬럼에는 별칭을 달지 않아 바깥의 치환과 맞는다")
    void innerSelectListIsNotAliased() {
        SqlAnalyzer.Analysis subquery = analyze(
                "SELECT customer_acct_4 FROM (SELECT customer_acct_4 FROM Customers) t");
        SqlAnalyzer.Analysis cte = analyze(
                "WITH t AS (SELECT customer_acct_4 FROM Customers) SELECT customer_acct_4 FROM t");

        assertThat(subquery.rewrittenSql())
                .isEqualTo("SELECT acct_no AS customer_acct_4 FROM (SELECT acct_no FROM tb_cust) t");
        assertThat(cte.rewrittenSql())
                .isEqualTo("WITH t AS (SELECT acct_no FROM tb_cust) SELECT acct_no AS customer_acct_4 FROM t");
    }

    @Test
    @DisplayName("집합 연산의 각 갈래에도 같은 이름이 붙는다")
    void everyBranchOfASetOperationIsAliased() {
        SqlAnalyzer.Analysis analysis = analyze(
                "SELECT customer_acct_4 FROM Customers UNION ALL SELECT customer_acct_4 FROM Customers");

        assertThat(analysis.rewrittenSql()).isEqualTo(
                "SELECT acct_no AS customer_acct_4 FROM tb_cust UNION ALL SELECT acct_no AS customer_acct_4 FROM tb_cust");
    }
}
