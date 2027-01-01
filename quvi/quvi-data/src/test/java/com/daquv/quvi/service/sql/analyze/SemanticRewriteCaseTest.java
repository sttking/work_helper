package com.daquv.quvi.service.sql.analyze;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-13 BIRD public_review_platform Eval 에서 gold 가 테이블 이름을
 *          model 이름과 대소문자만 다르게 쓰면(`Business_hours` ↔ model `Business_Hours`) 그 테이블만
 *          치환되지 않았다. 소스 판정은 대소문자를 접어 같은 model 로 잡는데 치환은 글자 그대로 찾아,
 *          wrapping 한 model 이면 논리 이름이 그대로 DB 로 간다. 인용하지 않은 식별자만 접는다.
 *
 * Rule: SL-I2
 */
@DisplayName("SL 치환 — 대소문자만 다른 이름")
class SemanticRewriteCaseTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "Business_Hours",
                            "node_relation", Map.of("alias", "Business_Hours"),
                            "columns", List.of()),
                    Map.of("name", "Orders",
                            "node_relation", Map.of("alias", "TB_ORD"),
                            "columns", List.of(Map.of("name", "amount", "column", "AMT")))),
            "expressions", List.of());

    private static SqlAnalyzer.Analysis analyze(String sql, Map<String, Object> manifest) {
        return SqlAnalyzer.analyze(sql, "postgres", manifest, true);
    }

    @Test
    @DisplayName("대소문자만 다른 테이블 이름도 model 로 치환되고, 실행문엔 저장된 표기가 들어간다")
    void tableNameDifferingOnlyInCaseIsRewritten() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT opening_time FROM Business_hours", MANIFEST);

        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT opening_time FROM Business_Hours");
        assertThat(analysis.appliedRewrites())
                .filteredOn(rule -> "TABLE".equals(rule.kind()))
                .extracting(SemanticRewrite.Applied::from, SemanticRewrite.Applied::to)
                .containsExactly(Tuple.tuple("Business_hours", "Business_Hours"));
    }

    @Test
    @DisplayName("wrapping 한 model 을 대소문자 다르게 쓰면 논리 이름이 남지 않고 물리 이름으로 바뀐다")
    void wrappedTableInOtherCaseReachesThePhysicalName() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT amount FROM orders", MANIFEST);

        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT AMT AS amount FROM TB_ORD");
    }

    @Test
    @DisplayName("한정자도 대소문자만 다르면 model 로 보고 물리 이름으로 바꾼다")
    void qualifierDifferingOnlyInCaseIsRewritten() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT orders.amount FROM orders", MANIFEST);

        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT TB_ORD.AMT AS amount FROM TB_ORD");
    }

    @Test
    @DisplayName("한정자로 model 이 정해진 element 는 대소문자만 달라도 치환된다")
    void columnDifferingOnlyInCaseIsRewritten() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT Orders.AMOUNT FROM Orders", MANIFEST);

        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT TB_ORD.AMT AS AMOUNT FROM TB_ORD");
    }

    @Test
    @DisplayName("감싸지 않은 element 도 대소문자만 다르면 저장된 표기로 바뀐다")
    void unwrappedColumnDifferingOnlyInCaseGetsTheStoredSpelling() {
        Map<String, Object> unwrapped = Map.of(
                "semantic_tables", List.of(
                        Map.of("name", "Orders",
                                "node_relation", Map.of("alias", "Orders"),
                                "columns", List.of(Map.of("name", "order_id", "column", "order_id")))),
                "expressions", List.of());

        SqlAnalyzer.Analysis analysis = analyze("SELECT Orders.ORDER_ID FROM Orders", unwrapped);

        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT Orders.order_id FROM Orders");
        assertThat(analyze("SELECT Orders.order_id FROM Orders", unwrapped).appliedRewrites()).isEmpty();
    }

    @Test
    @DisplayName("질의가 지은 별칭이 model 이름과 대소문자만 같으면 한정자를 model 로 보지 않는다")
    void aliasThatFoldsToATableNameStaysAnAlias() {
        SqlAnalyzer.Analysis analysis =
                analyze("SELECT orders.amount FROM Orders AS orders", MANIFEST);

        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT orders.AMT AS amount FROM TB_ORD AS orders");
    }

    @Test
    @DisplayName("CTE 이름이 model 이름과 대소문자만 같으면 그 자리를 model 로 바꾸지 않는다")
    void cteThatFoldsToATableNameStaysTheCte() {
        SqlAnalyzer.Analysis analysis = analyze(
                "WITH orders AS (SELECT amount FROM Orders) SELECT amount FROM orders", MANIFEST);

        assertThat(analysis.rewrittenSql())
                .isEqualTo("WITH orders AS (SELECT AMT FROM TB_ORD) SELECT AMT AS amount FROM orders");
    }

    @Test
    @DisplayName("인용한 이름은 접지 않는다 — 인용은 대소문자를 지키라는 표시다")
    void quotedNameIsNotFolded() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT opening_time FROM \"business_hours\"", MANIFEST);

        assertThat(analysis.appliedRewrites())
                .filteredOn(rule -> "TABLE".equals(rule.kind()))
                .isEmpty();
    }

    @Test
    @DisplayName("대소문자만 다른 model 이 둘이면 접어서 고르지 않는다 — 글자가 같은 쪽만 잡는다")
    void caseOnlyTwinsAreNotGuessed() {
        Map<String, Object> twins = Map.of(
                "semantic_tables", List.of(
                        Map.of("name", "orders",
                                "node_relation", Map.of("alias", "TB_ORD_LOWER"),
                                "columns", List.of()),
                        Map.of("name", "Orders",
                                "node_relation", Map.of("alias", "TB_ORD_UPPER"),
                                "columns", List.of())),
                "expressions", List.of());

        assertThat(analyze("SELECT 1 FROM ORDERS", twins).appliedRewrites()).isEmpty();
        assertThat(analyze("SELECT 1 FROM Orders", twins).rewrittenSql())
                .isEqualTo("SELECT 1 FROM TB_ORD_UPPER");
    }
}
