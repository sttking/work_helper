package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 컬럼 안의 field 를 점으로 읽는 것({@code o.note.memo}·{@code note.memo}·{@code note.*})은 그 컬럼을 읽는
 * 것이다: 그 컬럼이 INCLUDED semantic 컬럼이 아니면 거부되고, 맞으면 통과한다. 점 앞의 이름이 schema·PIVOT 이나 ARRAY JOIN 의
 * 별칭·람다 인자·시퀀스면 컬럼이 아니다.
 *
 * Rule: SL-I69
 */
@DisplayName("컬럼 안의 field — 그 컬럼이 semantic schema 밖이면 거부")
class NestedFieldOutsideSemanticSchemaTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "orders",
                            "node_relation", Map.of("alias", "orders", "schema_name", "sales"),
                            "columns", List.of(
                                    Map.of("name", "amount", "column", "amount"),
                                    Map.of("name", "address", "column", "address"),
                                    Map.of("name", "items", "column", "items"),
                                    Map.of("name", "tags.name", "column", "tags.name")),
                            "inactive_columns", List.of(
                                    Map.of("name", "note", "column", "note", "visibility", "EXCLUDED"))),
                    Map.of("name", "customers",
                            "node_relation", Map.of("alias", "customers", "schema_name", "sales"),
                            "columns", List.of(Map.of("name", "id", "column", "id")))),
            "expressions", List.of());

    private static SemanticSchemaGuard.Verdict judge(String dialectAndSql) {
        String[] parts = dialectAndSql.split("\\|", 2);
        return SemanticSchemaGuard.judge(parts[1], Dialect.of(parts[0]), MANIFEST, null, RequestAttributes.empty());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "bigquery|SELECT o.note.memo FROM orders o",
            "bigquery|SELECT note.memo FROM orders",
            "bigquery|SELECT note.memo.amount FROM orders",
            "bigquery|SELECT o.note.memo.text FROM orders o",
            "bigquery|SELECT sales.orders.note.memo FROM sales.orders",
            "bigquery|SELECT o.note.* FROM orders o",
            "bigquery|SELECT note.* FROM orders",
            "bigquery|SELECT amount FROM orders WHERE note.memo = 'x' ORDER BY note.memo",
            "bigquery|SELECT o.amount FROM orders o JOIN customers c ON o.note.id = c.id",
            "bigquery|SELECT v FROM orders o, UNNEST(o.note.memos) AS v",
            "bigquery|SELECT note.id FROM orders CROSS JOIN customers AS id",
            "bigquery|SELECT o.note.memo FROM orders o CROSS JOIN (SELECT 1 AS memo) note",
            "databricks|SELECT o.note.memo FROM orders o",
            "duckdb|SELECT note.memo FROM orders",
            "oracle|SELECT o.note.memo FROM orders o"})
    @DisplayName("숨긴 컬럼 안의 field 는 어디에 써도 그 컬럼 이름으로 거부된다")
    void fieldOfAHiddenColumnIsRefused(String dialectAndSql) {
        SemanticSchemaGuard.Verdict verdict = judge(dialectAndSql);

        assertThat(verdict.refusal()).as(dialectAndSql).isNotNull();
        assertThat(verdict.refusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
        assertThat(verdict.refusal().names()).containsExactly("note");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "bigquery|SELECT o.address.city, address.city, address.geo.lat FROM orders o",
            "bigquery|SELECT o.address.* FROM orders o",
            "bigquery|SELECT i.price FROM orders o, UNNEST(o.items) AS i",
            "bigquery|SELECT d.a.city FROM (SELECT address AS a FROM orders) d",
            "bigquery|SELECT a.city FROM (SELECT address AS a FROM orders)",
            "bigquery|SELECT address AS a FROM orders ORDER BY a.city",
            "bigquery|SELECT amount FROM orders o WHERE EXISTS (SELECT 1 FROM customers c WHERE c.id = o.address.id)",
            "databricks|SELECT transform(items, x -> x.price) FROM orders",
            "databricks|SELECT it.price FROM orders o LATERAL VIEW explode(o.items) e AS it",
            "clickhouse|SELECT it.price FROM orders ARRAY JOIN items AS it",
            "clickhouse|SELECT tags.name, o.tags.name FROM orders o",
            "postgres|SELECT sales.orders.amount FROM sales.orders",
            "postgres|SELECT sales.orders.amount FROM sales.orders JOIN sales.customers sales ON true",
            "postgres|SELECT j.amount FROM (orders o JOIN customers c ON true) AS j",
            "tsql|SELECT p.amount FROM orders PIVOT (SUM(amount) FOR address IN ([a], [b])) AS p",
            "oracle|SELECT order_seq.CURRVAL FROM dual"})
    @DisplayName("semantic 컬럼 안의 field 와, 점 앞이 컬럼이 아닌 이름은 통과한다")
    void fieldOfASemanticColumnPasses(String dialectAndSql) {
        assertThat(judge(dialectAndSql).passed()).as(dialectAndSql).isTrue();
    }
}
