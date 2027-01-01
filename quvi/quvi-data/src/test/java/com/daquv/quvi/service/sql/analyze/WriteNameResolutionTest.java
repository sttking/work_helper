package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a statement that is not read-only resolves names like a query does: a semantic table or
 * column name becomes its physical name, a physical table name is qualified with its database and schema, and a name
 * the Semantic Layer does not have (a table it creates) stays as written. A SET target and an INSERT column list
 * belong to the table being written, never to a same-named column of a table it reads. A write that calls
 * EXPRESSION() is refused. A schema-less table name that matches two tables of one source is written in the one in
 * the source's default schema, and refused when no single one is there.
 * incident — 2026-12-06, an approved UPDATE written with the table's name ran on the connection account's schema and
 * failed with "Unknown class" on a CUBRID DB Source (#9408).
 *
 * Rule: SX-C6, SX-I2, SL-I2, QB-C12, DB-C7
 */
@DisplayName("쓰기 문장의 이름 해소")
class WriteNameResolutionTest {

    private static Map<String, Object> table(String name, String physical, Map<String, String> relation,
                                             Map<String, String> columns) {
        Map<String, Object> nodeRelation = new HashMap<>(relation);
        nodeRelation.put("alias", physical);
        return Map.of("name", name, "universe_source_id", 1, "node_relation", nodeRelation,
                "columns", columns.entrySet().stream()
                        .map(e -> Map.<String, Object>of("name", e.getKey(), "column", e.getValue())).toList());
    }

    private static SqlAnalysisService analysis(String dialect, Map<String, String> relation) {
        Map<String, Object> manifest = Map.of("semantic_tables", List.of(
                        table("Item", "statistic_item", relation, Map.of("unit", "unit_name", "id", "item_id")),
                        table("Stage", "stage_t", relation, Map.of("unit", "u_nm", "sid", "s_id"))),
                "expressions", List.of(Map.of("name", "doubled", "expr", "unit || unit")));
        return new SqlAnalysisService(new SemanticLayerLoader("u", null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        }, dialect);
    }

    private static final SqlAnalysisService CUBRID = analysis("cubrid", Map.of("schema_name", "demo_etl"));

    private static String cubrid(String sql) {
        SemanticRewrite.Result result = CUBRID.resolveWriteNames(sql);
        assertThat(result.rejection()).as(sql).isNull();
        return result.sql();
    }

    @Test
    @DisplayName("물리 이름으로 쓴 UPDATE 의 대상에 schema 가 붙는다")
    void physicalTableIsQualified() {
        assertThat(cubrid("UPDATE statistic_item SET unit_name = unit_name WHERE 1 = 0"))
                .isEqualTo("UPDATE demo_etl.statistic_item SET unit_name = unit_name WHERE 1 = 0");
    }

    @Test
    @DisplayName("semantic 이름으로 쓴 UPDATE·DELETE — 대상·SET·조건·하위 질의가 물리 이름으로 풀린다")
    void semanticNamesAreResolved() {
        assertThat(cubrid("UPDATE Item SET unit = 'a' WHERE id = 3"))
                .isEqualTo("UPDATE demo_etl.statistic_item SET unit_name = 'a' WHERE item_id = 3");
        assertThat(cubrid("DELETE FROM Item WHERE id IN (SELECT sid FROM Stage WHERE unit = 'x')"))
                .isEqualTo("DELETE FROM demo_etl.statistic_item WHERE item_id IN "
                        + "(SELECT s_id FROM demo_etl.stage_t WHERE u_nm = 'x')");
    }

    @Test
    @DisplayName("SET 의 왼쪽은 쓰는 테이블의 컬럼이다 — FROM·USING 이 읽는 같은 이름 컬럼과 겨루지 않는다")
    void assignmentBelongsToTheWrittenTable() {
        assertThat(cubrid("UPDATE Item SET unit = s.unit FROM Stage s WHERE Item.id = s.sid"))
                .isEqualTo("UPDATE demo_etl.statistic_item SET unit_name = s.u_nm FROM demo_etl.stage_t s "
                        + "WHERE statistic_item.item_id = s.s_id");
        assertThat(cubrid("MERGE INTO Item t USING Stage s ON (t.id = s.sid) WHEN MATCHED THEN UPDATE SET unit = s.unit "
                + "WHEN NOT MATCHED THEN INSERT (id, unit) VALUES (s.sid, s.unit)"))
                .isEqualTo("MERGE INTO demo_etl.statistic_item t USING demo_etl.stage_t s ON (t.item_id = s.s_id) "
                        + "WHEN MATCHED THEN UPDATE SET unit_name = s.u_nm "
                        + "WHEN NOT MATCHED THEN INSERT (item_id, unit_name) VALUES (s.s_id, s.u_nm)");
        // 쓰는 테이블이 Semantic Layer 에 없어도 SET 의 왼쪽은 읽는 테이블의 컬럼으로 가지 않는다.
        assertThat(cubrid("UPDATE new_t SET unit = s.unit FROM Stage s"))
                .isEqualTo("UPDATE new_t SET unit = s.u_nm FROM demo_etl.stage_t s");
    }

    @Test
    @DisplayName("INSERT 의 열 목록은 쓰는 테이블의 것이고, Semantic Layer 에 없는 새 테이블은 적힌 그대로다")
    void insertColumnsAndNewTables() {
        assertThat(cubrid("INSERT INTO Item (id, unit) VALUES (1, 'a')"))
                .isEqualTo("INSERT INTO demo_etl.statistic_item (item_id, unit_name) VALUES (1, 'a')");
        assertThat(cubrid("INSERT INTO new_t (a, unit) SELECT id, unit FROM Item"))
                .startsWith("INSERT INTO new_t (a, unit) SELECT item_id")
                .contains("FROM demo_etl.statistic_item");
        assertThat(cubrid("CREATE TABLE new_t (id INT, unit VARCHAR(10))"))
                .isEqualTo("CREATE TABLE new_t (id INT, unit VARCHAR(10))");
    }

    @Test
    @DisplayName("방언마다 그 한정으로 — Oracle 은 schema, MSSQL 은 database.schema")
    void qualificationFollowsTheDialect() {
        SqlAnalysisService oracle = analysis("oracle", Map.of("schema_name", "DEMO_ETL"));
        assertThat(oracle.resolveWriteNames("UPDATE Item SET unit = 'a'").sql())
                .isEqualTo("UPDATE DEMO_ETL.statistic_item SET unit_name = 'a'");
        SqlAnalysisService mssql = analysis("tsql", Map.of("schema_name", "dbo", "database", "demo"));
        assertThat(mssql.resolveWriteNames("DELETE FROM Item WHERE id = 1").sql())
                .isEqualTo("DELETE FROM demo.dbo.statistic_item WHERE item_id = 1");
    }

    @Test
    @DisplayName("여러 문장은 문장마다 풀고 사이 글은 그대로다")
    void severalStatements() {
        assertThat(cubrid("DELETE FROM Item;\nDELETE FROM Stage WHERE unit = 'a'"))
                .isEqualTo("DELETE FROM demo_etl.statistic_item;\nDELETE FROM demo_etl.stage_t WHERE u_nm = 'a'");
    }

    @Test
    @DisplayName("schema 없는 물리 이름이 한 소스의 두 테이블에 맞으면 기본 schema 쪽에 쓴다")
    void sameNameInTwoSchemasWritesTheDefaultSchema() {
        Map<String, Object> staging = new HashMap<>(table("orders", "orders", Map.of("schema_name", "demo_etl"),
                Map.of("id", "id")));
        staging.put("source_schema", "demo_etl");
        Map<String, Object> archive = new HashMap<>(table("ArchivedOrders", "orders", Map.of("schema_name", "hist"),
                Map.of("id", "id")));
        archive.put("source_schema", "demo_etl");
        Map<String, Object> manifest = Map.of("semantic_tables", List.of(staging, archive), "expressions", List.of());
        SqlAnalysisService twoSchemas = new SqlAnalysisService(new SemanticLayerLoader("u", null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        }, "cubrid");

        assertThat(twoSchemas.resolveWriteNames("DELETE FROM orders WHERE id = 1").sql())
                .isEqualTo("DELETE FROM demo_etl.orders WHERE id = 1");
    }

    @Test
    @DisplayName("EXPRESSION() 을 부르는 쓰기, schema 없이 두 테이블에 맞는 이름은 거절한다")
    void refusals() {
        SemanticRewrite.Result expression = CUBRID.resolveWriteNames("UPDATE Item SET unit = EXPRESSION('doubled')");
        assertThat(expression.rejection()).isNotNull();
        assertThat(expression.rejection().message()).contains("EXPRESSION()");
        assertThat(expression.sql()).isEqualTo("UPDATE Item SET unit = EXPRESSION('doubled')");

        Map<String, Object> clash = Map.of("semantic_tables", List.of(
                        table("orders", "t_a", Map.of("schema_name", "s1"), Map.of("x", "x")),
                        table("Other", "orders", Map.of("schema_name", "s2"), Map.of("x", "x"))),
                "expressions", List.of());
        SqlAnalysisService ambiguous = new SqlAnalysisService(new SemanticLayerLoader("u", null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return clash;
            }
        }, "cubrid");
        assertThat(ambiguous.resolveWriteNames("DELETE FROM orders").rejection()).isNotNull();
    }

    @Test
    @DisplayName("쓰기 대상이 FROM 의 별칭을 부르면 그대로 두고, 같은 이름의 CTE 가 있어도 대상은 테이블이다")
    void writtenNameIsAnAliasOnlyWhenItsOwnSourcesDefineIt() {
        SqlAnalysisService tsql = analysis("tsql", Map.of("schema_name", "dbo"));
        assertThat(tsql.resolveWriteNames("UPDATE statistic_item SET unit_name = 'a' "
                + "FROM statistic_item statistic_item").sql())
                .isEqualTo("UPDATE statistic_item SET unit_name = 'a' FROM dbo.statistic_item statistic_item");

        SqlAnalysisService postgres = analysis("postgres", Map.of("schema_name", "dbo"));
        assertThat(postgres.resolveWriteNames("WITH statistic_item AS (SELECT s_id FROM dbo.stage_t) "
                + "INSERT INTO statistic_item (item_id) SELECT s_id FROM statistic_item").sql())
                .isEqualTo("WITH statistic_item AS (SELECT s_id FROM dbo.stage_t) "
                        + "INSERT INTO dbo.statistic_item (item_id) SELECT s_id FROM statistic_item");
    }
}
