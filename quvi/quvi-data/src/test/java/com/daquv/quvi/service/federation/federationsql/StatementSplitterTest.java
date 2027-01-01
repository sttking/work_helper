package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.service.federation.federationsql.StatementSplitter.Plan;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — source 를 걸치는 gold 는 방언을 번역하지 않고 semantic table 을 읽는 CTE·서브쿼리 경계에서만 나뉜다.
 * 조각은 작성자가 쓴 글자 그대로 나가고, 조각이 읽는 semantic table 은 조합 문장이 아니라 그 안에서만 읽힌다.
 *
 * Rule: TI-I87
 */
class StatementSplitterTest {

    private static final Set<String> SEMANTIC_TABLES = Set.of("orders", "customers");

    private static Plan split(String sql) {
        return StatementSplitter.split(sql, SEMANTIC_TABLES).orElseThrow();
    }

    // semantic table 하나가 곧 source 하나인 세계 — 한 범위가 semantic table 둘을 읽으면 source 가 갈린 것이다.
    private static Plan splitBySourcePerTable(String sql) {
        return StatementSplitter.split(sql, SEMANTIC_TABLES, read -> read.size() <= 1).orElseThrow();
    }

    @Test
    @DisplayName("방언이 다른 두 조각은 각자 쓴 글자 그대로 나오고 조합 문장은 조각 이름만 읽는다")
    void splitsDialectFragmentsVerbatim() {
        Plan plan = split("""
                WITH o AS (SELECT cust_id, amt::numeric AS amt FROM orders WHERE ordered_at >= DATE '2026-01-01'),
                     c AS (SELECT cust_id, grade FROM customers WHERE grade_dt >= TO_DATE('2026-01-01','YYYY-MM-DD'))
                SELECT c.grade, SUM(o.amt) FROM o JOIN c ON o.cust_id = c.cust_id GROUP BY c.grade
                """);

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name).containsExactly("o", "c");
        assertThat(plan.fragments().get(0).sql())
                .isEqualTo("SELECT cust_id, amt::numeric AS amt FROM orders WHERE ordered_at >= DATE '2026-01-01'");
        assertThat(plan.fragments().get(1).sql()).contains("TO_DATE('2026-01-01','YYYY-MM-DD')");
        assertThat(plan.fragments().get(0).semanticTables()).containsExactly("orders");
        assertThat(plan.assemblySql())
                .isEqualTo("SELECT c.grade, SUM(o.amt) FROM o JOIN c ON o.cust_id = c.cust_id GROUP BY c.grade");
    }

    @Test
    @DisplayName("semantic table 을 안 읽는 CTE 는 조각이 아니라 조합 쪽에 남는다")
    void cteWithoutTableStaysInAssembly() {
        Plan plan = split("""
                WITH params AS (SELECT 0.5 AS min_share),
                     o AS (SELECT cust_id FROM orders)
                SELECT o.cust_id FROM o, params
                """);

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name).containsExactly("o");
        assertThat(plan.assemblySql())
                .isEqualTo("WITH params AS (SELECT 0.5 AS min_share) SELECT o.cust_id FROM o, params");
    }

    @Test
    @DisplayName("semantic table 이름은 대소문자·따옴표 식별자와 상관없이 잡힌다")
    void tableNameMatchIsCaseAndQuoteInsensitive() {
        Plan plan = split("WITH a AS (SELECT * FROM \"Orders\"), b AS (SELECT * FROM CUSTOMERS) SELECT 1 FROM a, b");

        assertThat(plan.fragments()).hasSize(2);
    }

    @Test
    @DisplayName("문자열·주석 안의 semantic table 이름과 괄호는 읽지 않는다")
    void literalsAndCommentsAreNotRead() {
        Plan plan = split("""
                WITH a AS (SELECT ')' AS p, 'orders' AS s, q'[)(]' AS q FROM customers /* orders ) */ -- orders )
                          ),
                     b AS (SELECT 1 AS k FROM dual)
                SELECT * FROM a, b
                """);

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name).containsExactly("a");
        assertThat(plan.fragments().get(0).semanticTables()).containsExactly("customers");
        assertThat(plan.assemblySql()).startsWith("WITH b AS (SELECT 1 AS k FROM dual)");
    }

    @Test
    @DisplayName("끝의 세미콜론은 조합 문장에 남기지 않는다")
    void trailingSemicolonDropped() {
        assertThat(split("WITH a AS (SELECT * FROM orders) SELECT * FROM a;").assemblySql())
                .isEqualTo("SELECT * FROM a");
    }

    @Test
    @DisplayName("WITH 가 없거나 semantic table 을 읽는 CTE 가 없으면 나눌 것이 없다")
    void nothingToSplit() {
        assertThat(StatementSplitter.split("SELECT * FROM orders", SEMANTIC_TABLES)).isEmpty();
        assertThat(StatementSplitter.split("WITH t AS (SELECT 1 AS k) SELECT * FROM t", SEMANTIC_TABLES)).isEmpty();
        assertThat(StatementSplitter.split(null, SEMANTIC_TABLES)).isEmpty();
        assertThat(StatementSplitter.split("SELECT * FROM (SELECT 1 AS k) t", SEMANTIC_TABLES)).isEmpty();
    }

    @Test
    @DisplayName("조합 문장이 semantic table 을 직접 읽으면 거부한다")
    void assemblyReadingTableIsRejected() {
        assertThatThrownBy(() -> StatementSplitter.split(
                "WITH a AS (SELECT * FROM orders) SELECT * FROM a JOIN customers c ON 1=1", SEMANTIC_TABLES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("직접 읽");
    }

    @Test
    @DisplayName("semantic table 을 읽는 CTE 가 다른 CTE 도 읽으면 거부한다")
    void fragmentReadingAnotherCteIsRejected() {
        assertThatThrownBy(() -> StatementSplitter.split(
                "WITH a AS (SELECT * FROM orders), b AS (SELECT * FROM customers JOIN a ON 1=1) SELECT * FROM b",
                SEMANTIC_TABLES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("다른 CTE");
    }

    @Test
    @DisplayName("조각 이름이 semantic table 이름과 같으면 거부한다")
    void fragmentNamedLikeTableIsRejected() {
        assertThatThrownBy(() -> StatementSplitter.split(
                "WITH orders AS (SELECT * FROM customers) SELECT * FROM orders", SEMANTIC_TABLES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("table 이름과 같");
    }

    @Test
    @DisplayName("재귀 CTE 와 컬럼 목록이 붙은 조각은 거부한다")
    void recursiveAndColumnListRejected() {
        assertThatThrownBy(() -> StatementSplitter.split(
                "WITH RECURSIVE a AS (SELECT * FROM orders) SELECT * FROM a", SEMANTIC_TABLES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RECURSIVE");
        assertThatThrownBy(() -> StatementSplitter.split(
                "WITH a (x, y) AS (SELECT 1, 2 FROM orders) SELECT * FROM a", SEMANTIC_TABLES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("컬럼 목록");
    }

    @Test
    @DisplayName("FROM 절의 서브쿼리도 CTE 와 같이 조각이 되고, 그 자리는 적재 이름을 읽는다")
    void fromClauseSubqueriesAreFragments() {
        Plan plan = split("""
                SELECT c.grade, SUM(o.amt)
                FROM (SELECT cust_id, amt::numeric AS amt FROM orders) o
                JOIN (SELECT cust_id, grade FROM customers WHERE grade_dt >= TO_DATE('2026-01-01','YYYY-MM-DD')) c
                  ON o.cust_id = c.cust_id
                GROUP BY c.grade
                """);

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name)
                .containsExactly("piece_1", "piece_2");
        assertThat(plan.fragments().get(0).sql()).isEqualTo("SELECT cust_id, amt::numeric AS amt FROM orders");
        assertThat(plan.fragments().get(1).semanticTables()).containsExactly("customers");
        assertThat(plan.assemblySql()).contains("FROM piece_1 o").contains("JOIN piece_2 c")
                .doesNotContain("orders").doesNotContain("customers");
    }

    @Test
    @DisplayName("FROM·JOIN 밖의 서브쿼리는 값을 돌려주는 괄호로 남는다")
    void subqueryOutsideFromIsWrapped() {
        Plan plan = split("""
                SELECT o.cust_id FROM (SELECT cust_id FROM orders) o
                WHERE o.cust_id IN (SELECT cust_id FROM customers)
                """);

        assertThat(plan.assemblySql()).contains("FROM piece_1 o")
                .contains("IN (SELECT * FROM piece_2)");
    }

    @Test
    @DisplayName("CTE 조각과 서브쿼리 조각이 한 문장에 섞여도 각자 나뉜다")
    void cteAndSubqueryFragmentsMix() {
        Plan plan = split("""
                WITH o AS (SELECT cust_id FROM orders)
                SELECT o.cust_id FROM o JOIN (SELECT cust_id FROM customers) c ON o.cust_id = c.cust_id
                """);

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name)
                .containsExactly("o", "piece_1");
        assertThat(plan.assemblySql()).isEqualTo(
                "SELECT o.cust_id FROM o JOIN piece_1 c ON o.cust_id = c.cust_id");
    }

    @Test
    @DisplayName("semantic table 을 읽지 않는 CTE 안의 서브쿼리는 조각이 되지 않고 그대로 조합 쪽에 남는다")
    void subqueryWithoutTableIsUntouched() {
        Plan plan = split("""
                WITH params AS (SELECT * FROM (SELECT 0.5 AS min_share) p),
                     o AS (SELECT cust_id FROM orders)
                SELECT o.cust_id FROM o, params
                """);

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name).containsExactly("o");
        assertThat(plan.assemblySql()).startsWith("WITH params AS (SELECT * FROM (SELECT 0.5 AS min_share) p) SELECT");
    }

    @Test
    @DisplayName("두 source 를 읽는 CTE 는 조각이 못 되고 그 안의 서브쿼리가 조각이 된다")
    void scopeSpanningSourcesDescendsIntoItsSubqueries() {
        Plan plan = splitBySourcePerTable("""
                WITH j AS (
                  SELECT o.cust_id, c.grade
                  FROM (SELECT cust_id FROM orders) o JOIN (SELECT cust_id, grade FROM customers) c
                    ON o.cust_id = c.cust_id)
                SELECT grade, COUNT(*) FROM j GROUP BY grade
                """);

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name)
                .containsExactly("piece_1", "piece_2");
        assertThat(plan.assemblySql()).startsWith("WITH j AS (").contains("FROM piece_1 o JOIN piece_2 c")
                .endsWith("SELECT grade, COUNT(*) FROM j GROUP BY grade");
    }

    @Test
    @DisplayName("두 source 를 읽는데 더 내려갈 서브쿼리가 없으면 거부한다")
    void scopeSpanningSourcesWithoutSubqueriesIsRejected() {
        assertThatThrownBy(() -> splitBySourcePerTable(
                "WITH j AS (SELECT * FROM orders JOIN customers ON 1=1) SELECT * FROM j"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("직접 읽");
        assertThatThrownBy(() -> splitBySourcePerTable("""
                SELECT * FROM (SELECT * FROM orders o JOIN (SELECT cust_id FROM customers) c ON 1=1) j
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("직접 읽")
                // 서브쿼리에는 작성자가 붙인 이름이 없어, 그 서브쿼리가 읽는 table 과 직접 읽는 table 로 짚는다.
                .hasMessageContaining("table orders, customers 을(를) 읽는 서브쿼리")
                .hasMessageContaining("orders 을(를) 서브쿼리 없이 직접 읽");
    }

    @Test
    @DisplayName("서브쿼리 조각 이름은 문장에 이미 있는 이름과 겹치지 않는다")
    void generatedNameAvoidsNamesInTheStatement() {
        Plan plan = split("""
                WITH piece_1 AS (SELECT 1 AS k)
                SELECT * FROM (SELECT cust_id FROM orders) piece_2, piece_1
                """);

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name).containsExactly("piece_3");
    }

    @Test
    @DisplayName("table 과 CTE 를 함께 읽는 서브쿼리는 그 table 과 CTE 를 짚어 거부한다")
    void subqueryReadingTableAndCteIsRejected() {
        assertThatThrownBy(() -> StatementSplitter.split(
                "WITH a AS (SELECT 1 AS k) SELECT * FROM (SELECT * FROM orders JOIN a ON 1=1) x", SEMANTIC_TABLES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("table orders 을(를) 읽는 서브쿼리")
                .hasMessageContaining("CTE 'a'");
    }

    /**
     * BigQuery 의 {@code #} 주석·역슬래시 이스케이프·삼중 따옴표 안의 괄호는 경계가 아니다. 방언을 모르는 분할은 이 셋을
     * 글자로 읽어 괄호 짝을 잘못 맞춘다.
     */
    @Test
    @DisplayName("방언을 넘기면 그 방언의 문자열·주석 규칙으로 나눈다 — BigQuery")
    void splitsWithTheGivenDialectsLexicalRules() {
        String sql = """
                WITH o AS (SELECT cust_id, 'it\\'s (' AS memo FROM orders  # 주문 (
                           ),
                     c AS (SELECT cust_id, \"""a ( b\""" AS note FROM customers)
                SELECT c.note FROM o JOIN c ON o.cust_id = c.cust_id
                """;

        Plan plan = StatementSplitter.split(sql, SEMANTIC_TABLES, semanticTables -> true, Dialect.of("bigquery")).orElseThrow();

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name).containsExactly("o", "c");
        assertThat(plan.fragments().get(0).sql())
                .isEqualTo("SELECT cust_id, 'it\\'s (' AS memo FROM orders  # 주문 (");
        assertThat(plan.fragments().get(1).sql())
                .isEqualTo("SELECT cust_id, \"\"\"a ( b\"\"\" AS note FROM customers");
        assertThat(plan.assemblySql()).isEqualTo("SELECT c.note FROM o JOIN c ON o.cust_id = c.cust_id");
    }
    // 표준 객체 Case·Group·Order 는 SQL 예약어와 같은 글자다 — CASE 식이 table 읽기로 잡히면 한 source 를 읽는 조각이 둘을 읽는 것이 된다.
    private static final Set<String> KEYWORD_NAMED_TABLES = Set.of("readings", "Opportunity", "Case", "Group", "Order");

    private static boolean notMixingCaseAndHourly(Set<String> read) {
        return !(read.contains("readings") && read.size() > 1);
    }

    @Test
    @DisplayName("table 이름과 같은 글자의 CASE 식·GROUP BY·ORDER BY 는 table 읽기로 세지 않는다")
    void keywordNamedTableIsNotReadOutsideTablePosition() {
        Plan plan = StatementSplitter.split("""
                WITH wx AS (SELECT CASE stn_nm WHEN 'a' THEN 'b' END AS city,
                                   CASE WHEN stn_nm = 'a' THEN 'b' ELSE 'c' END AS city2
                            FROM readings GROUP BY stn_nm ORDER BY stn_nm)
                SELECT COUNT(*) FROM wx
                """, KEYWORD_NAMED_TABLES, StatementSplitterTest::notMixingCaseAndHourly).orElseThrow();

        assertThat(plan.fragments()).extracting(StatementSplitter.Fragment::name).containsExactly("wx");
        assertThat(plan.fragments().get(0).semanticTables()).containsExactly("readings");
    }

    @Test
    @DisplayName("FROM·JOIN·FROM 목록의 쉼표 뒤에 쓴 예약어 이름은 table 로 읽는다")
    void keywordNamedTableIsReadInTablePosition() {
        assertThat(StatementSplitter.split("WITH c AS (SELECT Id FROM Case) SELECT COUNT(*) FROM c",
                KEYWORD_NAMED_TABLES).orElseThrow().fragments().get(0).semanticTables()).containsExactly("Case");
        assertThat(StatementSplitter.split("WITH c AS (SELECT o.Id FROM Opportunity o JOIN Case ON 1 = 1) SELECT 1 FROM c",
                KEYWORD_NAMED_TABLES).orElseThrow().fragments().get(0).semanticTables())
                .containsExactlyInAnyOrder("Opportunity", "Case");
        assertThat(StatementSplitter.split("WITH c AS (SELECT 1 FROM Opportunity, Case) SELECT 1 FROM c",
                KEYWORD_NAMED_TABLES).orElseThrow().fragments().get(0).semanticTables())
                .containsExactlyInAnyOrder("Opportunity", "Case");
    }

    @Test
    @DisplayName("따옴표를 친 Case 는 어디에 있어도 table 이다")
    void quotedKeywordNamedTableIsAlwaysATable() {
        assertThat(StatementSplitter.split("WITH c AS (SELECT 1 FROM Opportunity WHERE \"Case\" = 1) SELECT 1 FROM c",
                KEYWORD_NAMED_TABLES).orElseThrow().fragments().get(0).semanticTables())
                .containsExactlyInAnyOrder("Opportunity", "Case");
    }
}
