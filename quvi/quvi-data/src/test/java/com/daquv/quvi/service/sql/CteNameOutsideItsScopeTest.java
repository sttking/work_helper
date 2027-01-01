package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — CTE 와 이름이 같은 테이블 참조는 그 CTE 가 보이는 자리에서만 CTE 다. 보이지 않는 자리(재귀 아닌 자기 본문,
 * 앞선 정의, 정의한 질의의 바깥)와 DB 가 다른 이름으로 읽는 표기에서는 DB 가 읽는 물리 테이블로 판정되고, 그 {@code *} 는
 * semantic 컬럼으로 펴진다.
 *
 * Rule: SL-I69
 */
@DisplayName("CTE 와 이름이 같은 물리 테이블 — semantic schema 판정을 비켜 가지 못한다")
class CteNameOutsideItsScopeTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "Orders",
                            "node_relation", Map.of("alias", "t_order", "schema_name", "sales"),
                            "columns", List.of(
                                    Map.of("name", "amount", "column", "amt"),
                                    Map.of("name", "customer", "column", "cust_id")),
                            "inactive_columns", List.of(
                                    Map.of("name", "note", "column", "note", "visibility", "EXCLUDED")))),
            "expressions", List.of());

    private static SemanticSchemaGuard.Verdict judge(String dialectAndSql) {
        String[] parts = dialectAndSql.split("\\|", 2);
        return SemanticSchemaGuard.judge(parts[1], Dialect.of(parts[0]), MANIFEST, null, RequestAttributes.empty());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "postgres|WITH secret AS (SELECT * FROM secret) SELECT * FROM secret",
            "mysql|WITH secret AS (SELECT * FROM secret) SELECT * FROM secret",
            "oracle|WITH secret AS (SELECT * FROM secret) SELECT * FROM secret",
            "postgres|WITH secret AS (SELECT 1 AS x UNION ALL SELECT x FROM secret) SELECT x FROM secret",
            "postgres|WITH RECURSIVE secret AS (SELECT x FROM secret UNION ALL SELECT 1) SELECT x FROM secret",
            "postgres|WITH a AS (SELECT * FROM secret), secret AS (SELECT 1 AS x) SELECT * FROM a",
            "postgres|SELECT * FROM (WITH secret AS (SELECT 1 AS x) SELECT x FROM secret) d CROSS JOIN secret",
            "postgres|SELECT amt FROM t_order WHERE amt IN (WITH secret AS (SELECT 1 AS x) SELECT x FROM secret)"
                    + " AND EXISTS (SELECT 1 FROM secret)"})
    @DisplayName("CTE 가 보이지 않는 자리의 같은 이름은 semantic schema 밖의 테이블로 거부된다")
    void nameOutsideTheCtesScopeIsAPhysicalTable(String dialectAndSql) {
        SemanticSchemaGuard.Verdict verdict = judge(dialectAndSql);

        assertThat(verdict.refusal()).as(dialectAndSql).isNotNull();
        assertThat(verdict.refusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_TABLE);
        assertThat(verdict.refusal().names()).containsExactly("secret");
    }

    @Test
    @DisplayName("semantic 이름과 같은 CTE 안의 그 이름은 물리 테이블이다 — semantic table 로 받아 주지 않는다")
    void semanticNameLeftAsWrittenIsAPhysicalTable() {
        assertThat(judge("postgres|WITH orders AS (SELECT * FROM orders) SELECT * FROM orders").refusal().names())
                .containsExactly("orders");
    }

    @Test
    @DisplayName("import 한 테이블이면 숨긴 컬럼은 거부되고 * 는 semantic 컬럼으로 펴진다")
    void importedTableUnderItsOwnNameIsJudgedByItsColumns() {
        assertThat(judge("postgres|WITH t_order AS (SELECT note FROM t_order) SELECT * FROM t_order").refusal().names())
                .containsExactly("note");
        assertThat(judge("postgres|WITH t_order AS (SELECT * FROM t_order) SELECT * FROM t_order").sql())
                .isEqualTo("WITH t_order AS (SELECT amt, cust_id FROM t_order) SELECT * FROM t_order");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "postgres|WITH a AS (SELECT amt FROM t_order), b AS (SELECT amt FROM a) SELECT * FROM b JOIN a ON true",
            "postgres|WITH a AS (SELECT 1 AS x) SELECT x FROM A WHERE EXISTS (SELECT 1 FROM a)",
            "postgres|WITH a AS (SELECT 1 AS x) SELECT x FROM a UNION ALL SELECT x FROM a",
            "postgres|WITH a AS (SELECT 1 AS x) SELECT * FROM (WITH b AS (SELECT x FROM a) SELECT x FROM b) d",
            "postgres|WITH RECURSIVE t(n) AS (VALUES (1) UNION ALL SELECT n + 1 FROM t WHERE n < 5) SELECT n FROM t",
            "postgres|WITH RECURSIVE t AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM (SELECT n FROM t) s) SELECT n FROM t",
            "oracle|WITH t(n) AS (SELECT 1 FROM dual UNION ALL SELECT n + 1 FROM t WHERE n < 5) SELECT n FROM t",
            "tsql|WITH t AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM t WHERE n < 5) SELECT n FROM t",
            "db2|WITH t(n) AS (SELECT 1 FROM t_order UNION ALL SELECT n + 1 FROM t) SELECT n FROM t",
            "snowflake|WITH t AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM t) SELECT n FROM t",
            "sqlite|WITH t(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM t) SELECT n FROM t"})
    @DisplayName("CTE 가 보이는 자리와 재귀 항의 자기 참조는 문장이 정의한 이름이다")
    void nameInsideTheCtesScopePasses(String dialectAndSql) {
        assertThat(judge(dialectAndSql).passed()).as(dialectAndSql).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "postgres|WITH \"SECRET\" AS (SELECT 1 AS x) SELECT * FROM secret",
            "postgres|WITH \"SECRET\" AS (SELECT 1 AS x) SELECT * FROM SECRET",
            "postgres|WITH secret AS (SELECT 1 AS x) SELECT * FROM \"SECRET\"",
            "oracle|WITH \"secret\" AS (SELECT 1 AS x FROM dual) SELECT * FROM secret",
            "db2|WITH \"secret\" AS (SELECT amt FROM t_order) SELECT * FROM secret",
            "snowflake|WITH \"secret\" AS (SELECT 1 AS x) SELECT * FROM secret",
            "clickhouse|WITH SECRET AS (SELECT 1 AS x) SELECT * FROM secret"})
    @DisplayName("DB 가 다른 이름으로 읽는 CTE 는 대소문자만 다른 물리 테이블을 가리지 못한다")
    void nameTheDbTellsApartIsAPhysicalTable(String dialectAndSql) {
        SemanticSchemaGuard.Verdict verdict = judge(dialectAndSql);

        assertThat(verdict.refusal()).as(dialectAndSql).isNotNull();
        assertThat(verdict.refusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_TABLE);
        assertThat(verdict.refusal().names()).hasSize(1);
    }

    @Test
    @DisplayName("대소문자만 다른 CTE 뒤의 import 한 테이블은 숨긴 컬럼이 거부된다")
    void importedTableBehindACteOfAnotherCaseIsJudgedByItsColumns() {
        assertThat(judge("postgres|WITH \"T_ORDER\" AS (SELECT 1 AS note) SELECT note FROM t_order").refusal().names())
                .containsExactly("note");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "postgres|WITH \"secret\" AS (SELECT 1 AS x) SELECT x FROM SECRET",
            "postgres|WITH \"Secret\" AS (SELECT 1 AS x) SELECT x FROM \"Secret\"",
            "oracle|WITH secret AS (SELECT 1 AS x FROM dual) SELECT x FROM \"SECRET\"",
            "db2|WITH Secret AS (SELECT amt FROM t_order) SELECT amt FROM secret",
            "snowflake|WITH \"SECRET\" AS (SELECT 1 AS x) SELECT x FROM secret",
            "clickhouse|WITH secret AS (SELECT 1 AS x) SELECT x FROM `secret`",
            "duckdb|WITH \"SECRET\" AS (SELECT 1 AS x) SELECT x FROM secret",
            "sap_iq|WITH \"SECRET\" AS (SELECT 1 AS x) SELECT x FROM secret",
            "cubrid|WITH \"SECRET\" AS (SELECT 1 AS x) SELECT x FROM secret",
            "tsql|WITH Secret AS (SELECT 1 AS x) SELECT x FROM [secret]"})
    @DisplayName("DB 가 같은 이름으로 읽으면 인용이나 대소문자가 달라도 그 CTE 다")
    void nameTheDbReadsAsTheCtePasses(String dialectAndSql) {
        assertThat(judge(dialectAndSql).passed()).as(dialectAndSql).isTrue();
    }
}
