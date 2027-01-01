package com.daquv.quvi.service.sql;

import com.daquv.quvi.agent.nl2sql.SemanticExposure;
import com.daquv.quvi.service.nl2sql.AnalysisEvidence;
import com.daquv.quvi.service.nl2sql.QuestionShape;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 가 table·column 을 physical 이름으로 쓴 문장과 semantic 이름으로 쓴 같은 문장은 같은
 * 참조(table·column), 같은 절별 분해의 소속 table·column, 같은 질문 묶음 키, 같은 분석 근거(사용한 table·column)를
 * 남긴다. 접은 결과는 semantic 이름 하나다. 한정자 없이 쓴 column 은 문장이 table 을 여럿 읽어도, 그것을 쓴 scope 가
 * 읽는 semantic table 중 그 이름을 가진 하나의 것으로 친다 — 둘 이상이 가졌으면 어느 쪽으로도 치지 않는다. 같은 physical
 * table 이름이 schema 마다 있으면 쓴 schema 의 semantic table 로, schema 를 안 썼으면 소스의 기본 schema 의 것으로 읽는다.
 *
 * Rule: QB-I6, SLR-C22
 */
@DisplayName("1차 분석의 이름 접기 — physical 이름으로 써도 semantic 이름으로 쓴 것과 같다")
class FirstPassNamesTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "orders", "universe_source_id", 1,
                            "node_relation", Map.of("alias", "t_ord", "schema_name", "sales"),
                            "columns", List.of(
                                    Map.of("name", "amount", "column", "ord_amt"),
                                    Map.of("name", "customer_id", "column", "cust_no"),
                                    Map.of("name", "ordered_at", "column", "ord_dt"))),
                    Map.of("name", "customers", "universe_source_id", 1,
                            "node_relation", Map.of("alias", "t_cust", "schema_name", "sales"),
                            "columns", List.of(
                                    Map.of("name", "customer_id", "column", "cust_no"),
                                    Map.of("name", "segment", "column", "seg_cd")))),
            "expressions", List.of());

    private static final String SEMANTIC = "SELECT segment, SUM(amount) AS total FROM orders o "
            + "JOIN customers c ON o.customer_id = c.customer_id WHERE o.ordered_at >= '2026-01-01' "
            + "GROUP BY segment ORDER BY total DESC LIMIT 5";
    private static final String PHYSICAL = "SELECT seg_cd, SUM(ord_amt) AS total FROM sales.t_ord o "
            + "JOIN t_cust c ON o.cust_no = c.cust_no WHERE o.ord_dt >= '2026-01-01' "
            + "GROUP BY seg_cd ORDER BY total DESC LIMIT 5";

    private static final SemanticNames NAMES = SemanticNames.of(MANIFEST);

    private record Folded(SqlReferences.References references, JsonNode breakdown) {}

    private static Folded fold(String sql) {
        return fold(sql, MANIFEST);
    }

    private static Folded fold(String sql, Map<String, Object> manifest) {
        SemanticNames names = SemanticNames.of(manifest);
        SqlAnalysisService analysis = new SqlAnalysisService(new SemanticLayerLoader("u", null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        }, "postgres");
        SqlAnalysisService.AnalyzeSqlResult first = analysis.analyze(sql, false);
        assertThat(first.isValid()).isTrue();
        SqlReferences.References refs = FirstPassNames.references(first.getReferences(), names, 1L);
        JsonNode breakdown = FirstPassNames.breakdown(first.getClauseBreakdownWithSourceSchema(), names, 1L, refs.tables());
        return new Folded(refs, breakdown);
    }

    @Test
    @DisplayName("참조 table·column 이 같다")
    void referencesAgree() {
        Folded semantic = fold(SEMANTIC);
        Folded physical = fold(PHYSICAL);

        assertThat(physical.references().tables()).containsExactly("customers", "orders");
        assertThat(physical.references().tables()).isEqualTo(semantic.references().tables());
        assertThat(physical.references().columnsByTable()).isEqualTo(semantic.references().columnsByTable());
        assertThat(new HashSet<>(physical.references().columns()))
                .isEqualTo(new HashSet<>(semantic.references().columns()));
    }

    @Test
    @DisplayName("분해의 소속 table·column 과 질문 묶음 키가 같다")
    void breakdownAndQuestionGroupAgree() {
        Folded semantic = fold(SEMANTIC);
        Folded physical = fold(PHYSICAL);

        JsonNode filter = physical.breakdown().get("filters").get(0);
        assertThat(filter.get("source_table").asText()).isEqualTo("orders");
        assertThat(filter.get("column").asText()).isEqualTo("ordered_at");
        assertThat(QuestionShape.groupKey(physical.breakdown(), new HashSet<>(physical.references().tables())))
                .isEqualTo(QuestionShape.groupKey(semantic.breakdown(), new HashSet<>(semantic.references().tables())));
    }

    @Test
    @DisplayName("table 이름으로 쓴 한정자도 semantic 이름으로 접히고, 별칭은 쓴 그대로 남는다")
    void tableNameQualifierFolds() {
        Folded physical = fold("SELECT SUBSTR(t_ord.ord_dt, 1, 4), SUM(t_ord.ord_amt) FROM sales.t_ord "
                + "WHERE t_ord.cust_no = 'C1' GROUP BY SUBSTR(t_ord.ord_dt, 1, 4)");

        JsonNode filter = physical.breakdown().get("filters").get(0);
        assertThat(filter.get("table").asText()).isEqualTo("orders");
        assertThat(filter.get("column").asText()).isEqualTo("customer_id");
        JsonNode rawRef = physical.breakdown().get("group_by").get(0).get("columns").get(0);
        assertThat(rawRef.get("table").asText()).isEqualTo("orders");
        assertThat(rawRef.get("column").asText()).isEqualTo("ordered_at");

        JsonNode aliased = fold(PHYSICAL).breakdown().get("filters").get(0);
        assertThat(aliased.get("table").asText()).isEqualTo("o");
    }

    @Test
    @DisplayName("분석 근거의 사용한 table·column 이 같다")
    void evidenceAgrees() {
        Folded semantic = fold(SEMANTIC);
        Folded physical = fold(PHYSICAL);

        JsonNode fromSemantic = evidence(semantic, SEMANTIC).get("tables");
        JsonNode fromPhysical = evidence(physical, PHYSICAL).get("tables");

        assertThat(fromPhysical).isEqualTo(fromSemantic);
        assertThat(fromPhysical.findValuesAsText("name")).containsExactlyInAnyOrder("customers", "orders");
    }

    @Test
    @DisplayName("Semantic Layer 밖의 이름은 쓴 그대로 남는다")
    void unknownNamesStayAsWritten() {
        Folded folded = fold("SELECT x.foo FROM other_tbl x");

        assertThat(folded.references().tables()).containsExactly("other_tbl");
        assertThat(folded.references().columnsByTable()).isEqualTo(Map.of("other_tbl", List.of("foo")));
    }

    @Test
    @DisplayName("조인에서 한정자 없이 쓴 column 은 그 이름을 가진 semantic table 것이다")
    void unqualifiedColumnsOfAJoinBelongToTheTableThatHasThem() {
        Map<String, List<String>> semantic = fold(SEMANTIC).references().columnsByTable();

        assertThat(semantic.get("orders")).contains("amount");
        assertThat(semantic.get("customers")).contains("segment");
        assertThat(fold(PHYSICAL).references().columnsByTable()).isEqualTo(semantic);
    }

    @Test
    @DisplayName("CTE 마다 다른 table 을 읽으면 한정자 없는 column 은 그 CTE 가 읽는 table 것이다")
    void unqualifiedColumnsOfEachCteBelongToTheTableItReads() {
        Folded folded = fold("WITH a AS (SELECT cust_no, SUM(ord_amt) AS total FROM sales.t_ord GROUP BY cust_no), "
                + "b AS (SELECT cust_no, seg_cd FROM t_cust) "
                + "SELECT b.seg_cd, SUM(a.total) FROM a JOIN b ON a.cust_no = b.cust_no GROUP BY b.seg_cd");

        assertThat(folded.references().columnsByTable()).isEqualTo(Map.of(
                "orders", List.of("customer_id", "amount"),
                "customers", List.of("customer_id", "segment")));
    }

    @Test
    @DisplayName("scope 의 semantic table 둘이 같은 이름을 가지면 한정자 없는 column 은 어느 쪽으로도 치지 않는다")
    void anUnqualifiedColumnTwoTablesHaveIsLeftOut() {
        SqlReferences.References written = new SqlReferences.References(
                List.of(new SqlReferences.ColumnRef(null, "cust_no", null)), List.of("t_cust", "t_ord"), List.of(),
                List.of(new SqlReferences.UnqualifiedColumn("cust_no", List.of(
                        new SqlReferences.TableName(null, "t_ord"), new SqlReferences.TableName(null, "t_cust")))));

        SqlReferences.References folded = FirstPassNames.references(written, NAMES, 1L);

        assertThat(folded.columnsByTable()).isEmpty();
    }

    // 한 소스의 두 schema 에 같은 physical table orders 가 있다. s1 쪽 semantic table 의 이름은 시험마다 다르다.
    private static Map<String, Object> twoSchemas(String s1Name) {
        return Map.of("semantic_tables", List.of(
                Map.of("name", s1Name, "universe_source_id", 1, "source_schema", "s2",
                        "node_relation", Map.of("alias", "orders", "schema_name", "s1"),
                        "columns", List.of(Map.of("name", "first_state", "column", "st"))),
                Map.of("name", "ReturnOrders", "universe_source_id", 1, "source_schema", "s2",
                        "node_relation", Map.of("alias", "orders", "schema_name", "s2"),
                        "columns", List.of(Map.of("name", "return_state", "column", "st")))));
    }

    @Test
    @DisplayName("schema 를 붙여 쓴 이름은 다른 schema 의 semantic table 이름과 같아도 그 schema 의 table 이다")
    void aWrittenSchemaWinsOverASemanticNameOfAnotherSchema() {
        for (String s1Name : List.of("orders", "SalesOrders")) {
            Folded folded = fold("SELECT COUNT(*) FROM s2.orders WHERE orders.st = 'R'", twoSchemas(s1Name));

            assertThat(folded.references().columnsByTable()).as(s1Name)
                    .isEqualTo(Map.of("ReturnOrders", List.of("return_state")));
            JsonNode filter = folded.breakdown().get("filters").get(0);
            assertThat(filter.get("source_table").asText()).as(s1Name).isEqualTo("ReturnOrders");
            assertThat(filter.get("table").asText()).as(s1Name).isEqualTo("ReturnOrders");
            assertThat(filter.get("column").asText()).as(s1Name).isEqualTo("return_state");
            assertThat(filter.has("source_schema")).isFalse();
        }
    }

    @Test
    @DisplayName("한 문장이 두 schema 의 같은 이름을 읽으면 조건·참조가 저마다 제 table 것이다")
    void sameNameInTwoSchemasOfOneStatementStaysApart() {
        Folded folded = fold("SELECT COUNT(*) FROM s1.orders a JOIN (SELECT * FROM s2.orders) b ON a.id = b.id "
                + "WHERE a.st = 'A' AND b.st = 'B'", twoSchemas("orders"));

        assertThat(folded.references().tables()).containsExactly("ReturnOrders", "orders");
        assertThat(folded.breakdown().get("filters"))
                .extracting(f -> f.get("source_table").asText() + "." + f.get("column").asText())
                .containsExactly("orders.first_state", "ReturnOrders.return_state");
    }

    @Test
    @DisplayName("schema 없이 쓴 이름이 여러 schema 에 있으면 소스의 기본 schema 의 table 이다")
    void aNameWithoutASchemaReadsAsTheDefaultSchemasTable() {
        Folded folded = fold("SELECT COUNT(*) FROM orders WHERE st = 'R'", twoSchemas("SalesOrders"));

        assertThat(folded.references().columnsByTable()).isEqualTo(Map.of("ReturnOrders", List.of("return_state")));
        assertThat(folded.breakdown().get("filters").get(0).get("source_table").asText()).isEqualTo("ReturnOrders");
    }

    private static JsonNode evidence(Folded folded, String sql) {
        SemanticExposure exposure = new SemanticExposure();
        exposure.recordOfferedTables(List.of("orders", "customers"));
        return AnalysisEvidence.build(exposure, List.of(), folded.references().tables(),
                folded.references().columnsByTable(), Map.of(), sql, "postgres");
    }
}
