package com.daquv.quvi.service.sql.analyze;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 물리 이름으로 쓴 문장도 semantic 이름으로 쓴 문장과 같은 테이블·컬럼으로 풀린다. schema 없는 물리 테이블
 * 이름은 그 소스에서 찾아 schema 를 붙이고, 한 소스 안의 두 테이블에 맞으면 DB 처럼 그 소스의 기본 schema 에 있는 하나로 풀며,
 * 그런 하나가 없거나 semantic 이름이 다른 테이블의 물리 이름과 겹치면 고르지 않고 거부한다. 한정자 없는 컬럼은 문장이
 * FROM·JOIN 에 세운 테이블 중 그 이름을 가진 하나로만 풀린다 — 문장이 읽지 않는 테이블의 같은 이름 컬럼으로 바뀌지 않는다.
 * 문장에 같은 이름의 별칭·CTE 가 있어도, 그 자리에서 보이는 CTE 를 가리키지 않는 테이블 이름은 똑같이 풀리고 똑같이 거부된다.
 *
 * Rule: SL-I2, SL-I5, SL-A1, DB-C7
 */
@DisplayName("SL 치환 — 물리 이름과 컬럼 바인딩")
class SemanticRewritePhysicalNameTest {

    private static Map<String, Object> model(String name, String table, String schema, Object sourceId,
                                             List<Map<String, Object>> elements) {
        return Map.of("name", name, "universe_source_id", sourceId,
                "node_relation", Map.of("alias", table, "schema_name", schema),
                "columns", elements);
    }

    private static Map<String, Object> model(String name, String table, String schema, Object sourceId,
                                             String sourceSchema, List<Map<String, Object>> elements) {
        Map<String, Object> model = new HashMap<>(model(name, table, schema, sourceId, elements));
        model.put("source_schema", sourceSchema);
        return model;
    }

    private static Map<String, Object> element(String name, String column) {
        return Map.of("name", name, "column", column);
    }

    private static Map<String, Object> manifest(Map<String, Object>... models) {
        return Map.of("semantic_tables", List.of(models), "expressions", List.of());
    }

    private static final Map<String, Object> ORDERS = manifest(
            model("Orders", "t_order", "sales", 1L, List.of(element("amount", "amt"), element("status", "ord_stat"))),
            model("Shipments", "t_ship", "sales", 1L, List.of(element("status", "ship_stat"))));

    private static SqlAnalyzer.Analysis analyze(String sql, Map<String, Object> manifest) {
        return SqlAnalyzer.analyze(sql, "postgres", manifest, true);
    }

    @Test
    @DisplayName("schema 없는 물리 테이블 이름은 그 model 의 schema 가 붙는다 — model 이름으로 쓴 것과 같은 테이블이다")
    void schemaLessPhysicalTableIsQualifiedLikeTheTableName() {
        assertThat(analyze("SELECT amt FROM t_order", ORDERS).rewrittenSql())
                .isEqualTo("SELECT amt FROM sales.t_order");
        assertThat(analyze("SELECT amount FROM Orders", ORDERS).rewrittenSql())
                .isEqualTo("SELECT amt AS amount FROM sales.t_order");
    }

    @Test
    @DisplayName("물리 테이블로 읽은 블록의 semantic 컬럼 이름도 그 테이블의 물리 컬럼으로 바뀐다")
    void semanticColumnOverAPhysicalTableIsResolved() {
        assertThat(analyze("SELECT o.amount FROM sales.t_order o", ORDERS).rewrittenSql())
                .isEqualTo("SELECT o.amt AS amount FROM sales.t_order o");
    }

    @Test
    @DisplayName("다른 schema 의 같은 이름은 그 model 이 아니다 — 풀지 않는다")
    void anotherSchemaIsAnotherTable() {
        SqlAnalyzer.Analysis analysis = analyze("SELECT amount FROM archive.t_order", ORDERS);

        assertThat(analysis.rewrittenSql()).isNull();
        assertThat(analysis.expressionRejection()).isNull();
    }

    @Test
    @DisplayName("한정자 없는 컬럼은 문장이 읽는 테이블의 것으로 풀린다 — 먼저 나온 다른 model 의 같은 이름 element 가 아니다")
    void bareColumnBindsToTheTableTheStatementReads() {
        assertThat(analyze("SELECT status FROM Shipments", ORDERS).rewrittenSql())
                .isEqualTo("SELECT ship_stat AS status FROM sales.t_ship");
        assertThat(analyze("SELECT s.status FROM t_ship s WHERE status = 'X'", ORDERS).rewrittenSql())
                .isEqualTo("SELECT s.ship_stat AS status FROM sales.t_ship s WHERE ship_stat = 'X'");
    }

    @Test
    @DisplayName("한정자 없는 컬럼이 조인한 두 테이블에 다 있으면 고르지 않는다")
    void bareColumnHeldByTwoJoinedTablesIsLeftAlone() {
        SqlAnalyzer.Analysis analysis = analyze(
                "SELECT status FROM Orders o JOIN Shipments s ON o.amount > 0", ORDERS);

        assertThat(analysis.rewrittenSql()).startsWith("SELECT status FROM");
    }

    @Test
    @DisplayName("schema 없는 이름이 한 소스 안의 두 테이블에 맞으면 schema 를 붙이라며 거부한다")
    void schemaLessNameMatchingTwoTablesInOneSourceIsRefused() {
        // 이름을 비워 물리 이름으로 채워진 model 과, 다른 schema 의 같은 이름 테이블을 감싼 model.
        Map<String, Object> manifest = manifest(
                model("orders", "orders", "s1", 1L, List.of(element("id", "id"))),
                model("ArchivedOrders", "orders", "s2", 1L, List.of(element("id", "id"))));

        SqlAnalyzer.Analysis analysis = analyze("SELECT id FROM orders", manifest);

        assertThat(analysis.expressionRejection()).isNotNull();
        assertThat(analysis.expressionRejection().code()).isEqualTo(ExpressionRejection.AMBIGUOUS_TABLE);
        assertThat(analysis.expressionRejection().message()).contains("s1.orders").contains("s2.orders")
                .contains("schema");
        assertThat(analyze("SELECT id FROM s2.orders", manifest).expressionRejection()).isNull();
        assertThat(analyze("SELECT id FROM ArchivedOrders", manifest).rewrittenSql())
                .isEqualTo("SELECT id FROM s2.orders");
    }

    @Test
    @DisplayName("schema 없는 물리 이름이 한 소스의 두 테이블에 맞으면 DB 처럼 그 소스의 기본 schema 쪽으로 풀린다")
    void schemaLessNameMatchingTwoTablesPicksTheSourcesDefaultSchema() {
        Map<String, Object> manifest = manifest(
                model("CurrentOrders", "orders", "s1", 1L, "s2", List.of(element("id", "id"))),
                model("ArchivedOrders", "orders", "s2", 1L, "s2", List.of(element("id", "id"))));

        SqlAnalyzer.Analysis analysis = analyze("SELECT id FROM orders", manifest);

        assertThat(analysis.expressionRejection()).isNull();
        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT id FROM s2.orders");
        assertThat(analyze("SELECT id FROM s1.orders", manifest).expressionRejection()).isNull();
        assertThat(analyze("SELECT id FROM ORDERS", manifest).rewrittenSql()).isEqualTo("SELECT id FROM s2.orders");
    }

    @Test
    @DisplayName("semantic 이름이 제 물리 이름과 같은 테이블이 기본 schema 에 있으면 semantic 이름과 DB 가 같은 테이블을 가리켜 풀린다")
    void semanticNameEqualToItsPhysicalNameInTheDefaultSchemaResolves() {
        Map<String, Object> manifest = manifest(
                model("orders", "orders", "s2", 1L, "s2", List.of(element("id", "id"))),
                model("ArchivedOrders", "orders", "s1", 1L, "s2", List.of(element("id", "id"))));

        SqlAnalyzer.Analysis analysis = analyze("SELECT id FROM orders", manifest);

        assertThat(analysis.expressionRejection()).isNull();
        assertThat(analysis.rewrittenSql()).isEqualTo("SELECT id FROM s2.orders");
    }

    @Test
    @DisplayName("semantic 이름이 제 물리 이름과 같은 테이블이 기본 schema 밖이면 DB 가 읽을 다른 테이블로 풀지 않고 거부한다")
    void semanticNameEqualToItsPhysicalNameOutsideTheDefaultSchemaIsRefused() {
        // 에이전트는 semantic 이름 orders(s1)를 쓴다 — 기본 schema 의 s2.orders 로 풀면 오류 없이 다른 테이블을 읽는다(SL-I5).
        Map<String, Object> manifest = manifest(
                model("orders", "orders", "s1", 1L, "s2", List.of(element("id", "id"))),
                model("ArchivedOrders", "orders", "s2", 1L, "s2", List.of(element("id", "id"))));

        assertThat(analyze("SELECT id FROM orders", manifest).expressionRejection().code())
                .isEqualTo(ExpressionRejection.AMBIGUOUS_TABLE);
        assertThat(analyze("SELECT id FROM s1.orders", manifest).expressionRejection()).isNull();
    }

    @Test
    @DisplayName("기본 schema 에 맞는 것이 없거나 semantic 이름이 다른 테이블의 물리 이름과 겹치면 여전히 거부한다")
    void noneInTheDefaultSchemaOrASemanticShadowIsStillRefused() {
        Map<String, Object> neither = manifest(
                model("orders", "orders", "s1", 1L, "main", List.of(element("id", "id"))),
                model("ArchivedOrders", "orders", "s2", 1L, "main", List.of(element("id", "id"))));
        assertThat(analyze("SELECT id FROM orders", neither).expressionRejection().code())
                .isEqualTo(ExpressionRejection.AMBIGUOUS_TABLE);

        // DB 는 semantic 이름을 모른다 — ledger 가 hist 의 물리 이름이라도 Ledger 를 쓴 뜻을 기본 schema 로 가를 수 없다.
        Map<String, Object> shadow = manifest(
                model("Ledger", "t_ledger", "sales", 1L, "hist", List.of(element("id", "id"))),
                model("Archive", "ledger", "hist", 1L, "hist", List.of(element("id", "id"))));
        assertThat(analyze("SELECT id FROM ledger", shadow).expressionRejection().code())
                .isEqualTo(ExpressionRejection.AMBIGUOUS_TABLE);
    }

    @Test
    @DisplayName("schema 없는 이름이 한 semantic table 의 semantic 이름이자 같은 소스 다른 semantic table 의 물리 이름이면 거부한다")
    void semanticNameShadowingAnotherPhysicalNameInOneSourceIsRefused() {
        // 저장 검사를 거치지 않은 버전의 겹침 — semantic 이름 쪽으로 풀면 다른 테이블의 결과가 오류 없이 나간다.
        Map<String, Object> manifest = manifest(
                model("Ledger", "t_ledger", "sales", 1L, List.of(element("id", "id"))),
                model("Archive", "ledger", "hist", 1L, List.of(element("id", "id"))));

        for (String written : List.of("Ledger", "ledger")) {
            SqlAnalyzer.Analysis analysis = analyze("SELECT id FROM " + written, manifest);

            assertThat(analysis.expressionRejection()).isNotNull();
            assertThat(analysis.expressionRejection().code()).isEqualTo(ExpressionRejection.AMBIGUOUS_TABLE);
            assertThat(analysis.expressionRejection().message()).contains("sales.t_ledger").contains("hist.ledger");
        }
        assertThat(analyze("SELECT id FROM hist.ledger", manifest).expressionRejection()).isNull();
        assertThat(analyze("SELECT id FROM sales.t_ledger", manifest).expressionRejection()).isNull();
    }

    @Test
    @DisplayName("semantic 이름과 물리 이름이 다른 소스에서 겹치면 이 단계에서 거부하지 않는다")
    void semanticNameShadowingAPhysicalNameInAnotherSourceIsLeftToTheSourceDecision() {
        Map<String, Object> manifest = manifest(
                model("Ledger", "t_ledger", "sales", 1L, List.of(element("id", "id"))),
                model("Archive", "ledger", "hist", 2L, List.of(element("id", "id"))));

        assertThat(analyze("SELECT id FROM Ledger", manifest).expressionRejection()).isNull();
    }

    @Test
    @DisplayName("소스가 다른 같은 이름 테이블은 이 단계에서 거부하지 않는다 — 어느 소스인지는 소스 판정이 가른다")
    void sameNameInTwoSourcesIsLeftToTheSourceDecision() {
        Map<String, Object> manifest = manifest(
                model("orders", "orders", "s1", 1L, List.of(element("id", "id"))),
                model("RemoteOrders", "orders", "s1", 2L, List.of(element("id", "id"))));

        assertThat(analyze("SELECT id FROM orders", manifest).expressionRejection()).isNull();
    }

    @Test
    @DisplayName("여러 소스에 있는 schema 없는 물리 이름은 소스가 정해지면 그 소스의 테이블로 schema 가 붙는다 — 겹침도 그 소스 안에서만 본다")
    void sameNameInTwoSourcesIsQualifiedOnceTheSourceIsKnown() {
        // 소스 1 에는 기본 schema 밖의 같은 이름이 둘이라 그 소스로 정해지면 거부다. 소스 2 에는 하나뿐이다.
        Map<String, Object> manifest = manifest(
                model("LocalOrders", "orders", "s1", 1L, "main", List.of(element("id", "id"))),
                model("LocalArchive", "orders", "s3", 1L, "main", List.of(element("id", "id"))),
                model("RemoteOrders", "orders", "s2", 2L, "main", List.of(element("id", "id"))));

        assertThat(SqlAnalyzer.analyze("SELECT id FROM orders", "postgres", manifest, true, 2L).rewrittenSql())
                .isEqualTo("SELECT id FROM s2.orders");
        assertThat(SqlAnalyzer.analyze("SELECT id FROM orders", "postgres", manifest, true, 1L)
                .expressionRejection().code()).isEqualTo(ExpressionRejection.AMBIGUOUS_TABLE);
    }

    private static final Map<String, Object> SALES_ORDER = manifest(
            model("SalesOrder", "orders", "sales", 1L, List.of(element("amount", "amt"))),
            model("Shipments", "t_ship", "sales", 1L, List.of(element("sid", "s_id"))));

    @Test
    @DisplayName("별칭이 물리 테이블 이름과 같아도 FROM 의 이름은 테이블이라 schema 가 붙는다")
    void aliasSpelledLikeThePhysicalTableDoesNotHideIt() {
        assertThat(analyze("SELECT orders.amount FROM orders orders", SALES_ORDER).rewrittenSql())
                .isEqualTo("SELECT orders.amt AS amount FROM sales.orders orders");
        assertThat(analyze("SELECT o.amt FROM orders o JOIN Shipments orders ON o.amt = orders.sid", SALES_ORDER)
                .rewrittenSql())
                .isEqualTo("SELECT o.amt FROM sales.orders o JOIN sales.t_ship orders ON o.amt = orders.s_id");
    }

    @Test
    @DisplayName("CTE 가 물리 테이블 이름과 같으면 CTE 본문은 테이블을, 바깥은 CTE 를 읽는다")
    void cteSpelledLikeThePhysicalTableHidesItOnlyWhereItIsVisible() {
        assertThat(analyze("WITH orders AS (SELECT amount FROM orders) SELECT amount FROM orders", SALES_ORDER)
                .rewrittenSql())
                .isEqualTo("WITH orders AS (SELECT amt FROM sales.orders) SELECT amt AS amount FROM orders");
        assertThat(analyze("SELECT o.amt FROM orders o JOIN (WITH orders AS (SELECT s_id FROM sales.t_ship) "
                + "SELECT s_id FROM orders) x ON o.amt = x.s_id", SALES_ORDER).rewrittenSql())
                .isEqualTo("SELECT o.amt FROM sales.orders o JOIN (WITH orders AS (SELECT s_id FROM sales.t_ship) "
                        + "SELECT s_id FROM orders) x ON o.amt = x.s_id");
        // 재귀 항의 이름은 CTE 자신이다.
        assertThat(analyze("WITH RECURSIVE orders AS (SELECT amt FROM orders UNION ALL SELECT amt FROM orders) "
                + "SELECT amt FROM orders", SALES_ORDER).rewrittenSql())
                .isEqualTo("WITH RECURSIVE orders AS (SELECT amt FROM sales.orders UNION ALL SELECT amt FROM orders) "
                        + "SELECT amt FROM orders");
    }

    @Test
    @DisplayName("같은 이름의 별칭·CTE 가 있어도 두 테이블에 맞는 이름은 거부한다 — 보이는 CTE 를 읽는 자리는 아니다")
    void ambiguousNameIsRefusedDespiteAnAliasOrCteOfThatName() {
        Map<String, Object> manifest = manifest(
                model("CurrentOrders", "orders", "s1", 1L, "main", List.of(element("id", "id"))),
                model("ArchivedOrders", "orders", "s2", 1L, "main", List.of(element("id", "id"))));

        for (String sql : List.of("SELECT orders.id FROM orders orders",
                "WITH orders AS (SELECT id FROM orders) SELECT id FROM orders")) {
            assertThat(analyze(sql, manifest).expressionRejection()).as(sql).isNotNull();
            assertThat(analyze(sql, manifest).expressionRejection().code())
                    .isEqualTo(ExpressionRejection.AMBIGUOUS_TABLE);
        }
        assertThat(analyze("WITH orders AS (SELECT id FROM s1.orders) SELECT id FROM orders", manifest)
                .expressionRejection()).isNull();
    }
}
