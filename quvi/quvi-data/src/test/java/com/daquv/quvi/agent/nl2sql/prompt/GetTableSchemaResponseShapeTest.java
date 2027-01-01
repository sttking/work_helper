package com.daquv.quvi.agent.nl2sql.prompt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 응답은 <b>함께 읽을 수 있는 묶음</b> 단위이고, 묶음의 근거는 binding 이지
 * dialect 가 아니다. dialect 로 묶으면 "한 문장에 넣어도 된다"로 읽히는데 dialect 가 같아도 물리
 * 소스가 다르면 거짓이다. 거꾸로 dialect 는 묶음의 함수라 table 이 아니라 묶음에 달린다.
 *
 * <p>함께 잠그는 것(invariant): <b>소스 좌표는 0건이고, physical 이름은 semantic 이름과 다를 때만 그 table·column 의
 * {@code physical} 로만 실린다</b> — table 은 Universe 가 묶은 소스가 하나면 {@code schema.table}, 여럿이면 이름만,
 * column 은 physical column 이름이다. 같은 semantic table 의 alias 는 요청자에게 보이는 semantic table 이 어느 소스에
 * 있든 같다. 묶음은 여전히 익명이다.
 *
 * Rule: FED-C3, NR-C9, SL-C6, SL-I3, SL-I30, SL-I55
 */
@DisplayName("GetTableSchema 응답 모양 — 함께 읽을 수 있는 묶음 단위, physical 은 alias 로만, 소스는 안 샌다")
@SuppressWarnings("unchecked")
class GetTableSchemaResponseShapeTest {

    @Test
    @DisplayName("같은 dialect 라도 소스가 다르면 다른 묶음이다")
    void sameDialectDifferentSourcesStaySeparateGroups() {
        Map<String, Object> manifest = manifest(
                model("주문", "T_ORDERS", "PostgreSQL", 1L),
                model("재고", "T_STOCK", "PostgreSQL", 2L));

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest, List.of("주문", "재고"));

        // dialect 가 같다고 접히면 agent 가 한 문장에 넣어도 된다고 읽는다 — 거짓이다.
        assertThat(groups(response)).hasSize(2);
        assertThat(groups(response)).allSatisfy(g -> assertThat(tables(g)).hasSize(1));
    }

    @Test
    @DisplayName("dialect 가 달라도 소스가 같으면 한 묶음이다 — 묶음의 근거는 binding 이다")
    void groupingFollowsBindingNotDialect() {
        Map<String, Object> manifest = manifest(
                model("주문", "T_ORDERS", "Oracle", 1L),
                model("반품", "T_RETURNS", "Oracle", 1L));

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest, List.of("주문", "반품"));

        // 묶음이 하나면 언랩된 flat 응답이다.
        assertThat(response).doesNotContainKey("groups");
        assertThat(tables(response)).hasSize(2);
    }

    @Test
    @DisplayName("dialect 는 묶음에 달리고 table 에는 없다")
    void dialectSitsOnTheGroupNotTheTable() {
        Map<String, Object> manifest = manifest(
                model("주문", "T_ORDERS", "Oracle", 1L),
                model("재고", "T_STOCK", "PostgreSQL", 2L));

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest, List.of("주문", "재고"));

        assertThat(groups(response))
                .extracting(g -> g.get("dialect"))
                .containsExactly("Oracle", "PostgreSQL");
        assertThat(groups(response)).allSatisfy(g ->
                assertThat(tables(g)).allSatisfy(t -> assertThat(t).doesNotContainKey("dialect")));
    }

    @Test
    @DisplayName("expression·join 은 자기 묶음 안에 산다 — expr 은 특정 dialect 로 쓰인 fragment 다")
    void expressionsAndJoinsLiveInsideTheirGroup() {
        Map<String, Object> manifest = manifest(
                model("주문", "T_ORDERS", "Oracle", 1L),
                model("재고", "T_STOCK", "PostgreSQL", 2L));
        // 모델마다 다른 컬럼명을 쓴다 — 공유 컬럼명으로 두 묶음에 다 걸리는 것은 이 prefilter 의
        // 알려진 느슨함이고, 그 정밀 drop 은 ExpressionScopeResolver 가 묶음별로 한다.
        manifest.put("expressions", List.of(
                expression("NVL(주문.주문_금액, 0)"),        // Oracle 문법
                expression("COALESCE(재고.재고_금액, 0)")));  // PostgreSQL 문법

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest, List.of("주문", "재고"));

        assertThat(exprBodies(groups(response).get(0))).containsExactly("NVL(주문.주문_금액, 0)");
        assertThat(exprBodies(groups(response).get(1))).containsExactly("COALESCE(재고.재고_금액, 0)");
    }

    @Test
    @DisplayName("joins 는 요청 model 을 참조하는 것만 — 요청 밖 model 둘을 잇는 다리 join 은 안 실린다")
    void joinsCarryOnlyEdgesTouchingRequestedTables() {
        Map<String, Object> manifest = manifest(
                model("주문", "T_ORDERS", "Oracle", 1L),
                model("반품", "T_RETURNS", "Oracle", 1L),
                model("재고", "T_STOCK", "Oracle", 1L));
        manifest.put("join_graph", Map.of("edges", List.of(
                Map.of("expr", "INNER JOIN T_RETURNS ON T_ORDERS.id = T_RETURNS.order_id"),
                Map.of("expr", "INNER JOIN T_STOCK ON T_STOCK.id = MIS_ETC.id"))));

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest, List.of("주문", "반품"));

        // 다리 join 은 요청 model 을 하나도 언급하지 않는다 — agent 가 재고를 다시 조회하면 그때 얻는다.
        assertThat(joinExprs(response))
                .containsExactly("INNER JOIN T_RETURNS ON T_ORDERS.id = T_RETURNS.order_id");
    }

    @Test
    @DisplayName("소스가 달라 물리 테이블 이름이 같아도 join 은 자기 소스의 묶음에만 실린다")
    void joinStaysInItsSourceGroupWhenPhysicalNamesCollide() {
        Map<String, Object> manifest = manifest(
                model("주문", "T_ORDERS", "Oracle", 1L),
                model("고객", "T_CUST", "Oracle", 1L),
                model("판매주문", "T_ORDERS", "PostgreSQL", 2L));
        manifest.put("join_graph", Map.of("edges", List.of(
                Map.of("expr", "INNER JOIN 고객 ON 고객.id = T_ORDERS.cust_id"))));

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest, List.of("주문", "고객", "판매주문"));

        // 판매주문의 물리 이름도 T_ORDERS 다 — 토큰만 보면 Oracle 로 쓴 조인절이 PostgreSQL 묶음에도 실린다.
        assertThat(joinExprs(groups(response).get(0)))
                .containsExactly("INNER JOIN 고객 ON 고객.id = T_ORDERS.cust_id");
        assertThat(joinExprs(groups(response).get(1))).isEmpty();
        // 다른 소스의 table 만 물어도 같다.
        assertThat(joinExprs(SemanticSchemaBuilder.build(manifest, List.of("판매주문")))).isEmpty();
    }

    @Test
    @DisplayName("묶음은 익명이다 — physical 이름은 table·column 의 physical 로만 오고, 소스 좌표는 실리지 않는다")
    void groupsCarryPhysicalAliasButNeverTheSource() {
        Map<String, Object> manifest = manifest(
                model("주문", "T_ORDERS", "Oracle", 1L),
                model("재고", "T_STOCK", "PostgreSQL", 2L));

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest, List.of("주문", "재고"));

        // 소스가 여럿이면 table 이름만이다 — schema 는 소스마다 뜻이 달라 붙이지 않는다.
        assertThat(groups(response)).flatExtracting(g -> tables(g))
                .extracting(t -> t.get("physical"))
                .containsExactly("T_ORDERS", "T_STOCK");
        assertThat(groups(response)).flatExtracting(g -> tables(g))
                .flatExtracting(t -> columns(t))
                .extracting(c -> c.get("physical"))
                .containsExactly("주문_amt", "재고_amt");
        String json = response.toString();
        assertThat(json).doesNotContain("node_relation");
        assertThat(json).doesNotContain("universe_source");
        assertThat(json).doesNotContain("schema_name");
        assertThat(json).doesNotContain("db_connection");
    }

    @Test
    @DisplayName("소스가 하나면 table 의 physical 은 schema.table 이다")
    void singleSourceTableAliasCarriesSchema() {
        Map<String, Object> orders = model("주문", "T_ORDERS", "Oracle", 1L);
        ((Map<String, Object>) orders.get("node_relation")).put("schema_name", "SALES");

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest(orders), List.of("주문"));

        assertThat(tables(response).get(0).get("physical")).isEqualTo("SALES.T_ORDERS");
    }

    @Test
    @DisplayName("Universe 가 소스를 여럿 묶었으면 보이는 semantic table 이 한 소스에만 있어도 table 의 physical 은 이름만이다")
    void aliasFollowsTheUniverseSourcesNotTheVisibleTables() {
        Map<String, Object> orders = model("주문", "T_ORDERS", "Oracle", 1L);
        ((Map<String, Object>) orders.get("node_relation")).put("schema_name", "SALES");
        Map<String, Object> manifest = manifest(orders);
        manifest.put("universe_source_count", 2);

        assertThat(tables(SemanticSchemaBuilder.build(manifest, List.of("주문"))).get(0).get("physical"))
                .isEqualTo("T_ORDERS");

        manifest.put("universe_source_count", 1);
        assertThat(tables(SemanticSchemaBuilder.build(manifest, List.of("주문"))).get(0).get("physical"))
                .isEqualTo("SALES.T_ORDERS");
    }

    @Test
    @DisplayName("이름이 같으면 physical 은 실리지 않는다 — 대소문자만 다른 것도 같은 이름이다")
    void sameNameCarriesNoAlias() {
        Map<String, Object> orders = model("orders", "ORDERS", "Oracle", 1L);
        ((Map<String, Object>) ((List<Object>) orders.get("columns")).get(0)).put("column", "ORDERS_금액");

        Map<String, Object> response = SemanticSchemaBuilder.build(manifest(orders), List.of("orders"));

        assertThat(tables(response).get(0)).doesNotContainKey("physical");
        assertThat(columns(tables(response).get(0)).get(0)).doesNotContainKey("physical");
    }

    @Test
    @DisplayName("physical 이름으로 물어도 그 table 이 온다")
    void physicalNameRequestFindsTheTable() {
        Map<String, Object> orders = model("주문", "T_ORDERS", "Oracle", 1L);
        ((Map<String, Object>) orders.get("node_relation")).put("schema_name", "SALES");

        assertThat(tables(SemanticSchemaBuilder.build(manifest(orders), List.of("t_orders"))))
                .extracting(t -> t.get("name")).containsExactly("주문");
        assertThat(tables(SemanticSchemaBuilder.build(manifest(orders), List.of("SALES.T_ORDERS"))))
                .extracting(t -> t.get("name")).containsExactly("주문");
    }

    @Test
    @DisplayName("요청 테이블이 없으면 세 칸 모두 빈 응답")
    void emptyRequestYieldsAllThreeKeys() {
        Map<String, Object> response = SemanticSchemaBuilder.build(manifest(), List.of());

        assertThat(response).containsOnlyKeys("tables", "expressions", "joins");
        assertThat(tables(response)).isEmpty();
    }

    // ===== fixtures =====

    /** flat 응답은 묶음 하나를 언랩한 것이라 자기 자신이 그 묶음이다. */
    private static List<Map<String, Object>> groups(Map<String, Object> response) {
        return SemanticSchemaBuilder.groupsOf(response);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> tables(Map<String, Object> group) {
        return (List<Map<String, Object>>) group.get("tables");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> columns(Map<String, Object> table) {
        return (List<Map<String, Object>>) table.get("columns");
    }

    @SuppressWarnings("unchecked")
    private static List<String> joinExprs(Map<String, Object> group) {
        List<Map<String, Object>> joins = (List<Map<String, Object>>) group.get("joins");
        return joins.stream().map(j -> (String) j.get("expr")).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<String> exprBodies(Map<String, Object> group) {
        List<Map<String, Object>> exprs = (List<Map<String, Object>>) group.get("expressions");
        return exprs.stream().map(e -> (String) e.get("expr")).toList();
    }

    @SafeVarargs
    private static Map<String, Object> manifest(Map<String, Object>... models) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", new ArrayList<>(List.of(models)));
        manifest.put("expressions", new ArrayList<Map<String, Object>>());
        return manifest;
    }

    private static Map<String, Object> expression(String expr) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("expr", expr);
        e.put("description", null);
        return e;
    }

    /**
     * 물리 tableName 은 manifest 상 {@code node_relation.alias} 에, 묶음 좌표는
     * {@code universe_source_id} 에 산다 (둘 다 SlVersionSerializer.serializeTable).
     */
    private static Map<String, Object> model(String name, String physicalTable, String dialect,
                                             Long universeSourceId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("dialect", dialect);
        m.put("universe_source_id", universeSourceId);
        Map<String, Object> nodeRelation = new LinkedHashMap<>();
        nodeRelation.put("alias", physicalTable);
        m.put("node_relation", nodeRelation);
        Map<String, Object> col = new LinkedHashMap<>();
        col.put("name", name + "_금액");
        col.put("column", name + "_amt");
        col.put("type", "number");
        m.put("columns", new ArrayList<>(List.of(col)));
        return m;
    }
}
