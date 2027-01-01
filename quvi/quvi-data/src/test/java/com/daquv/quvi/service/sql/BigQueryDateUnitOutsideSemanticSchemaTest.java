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
 * Purpose: invariant — BigQuery 의 날짜 단위 낱말({@code MONTH}·{@code DAY}·{@code WEEK(MONDAY)} …)은 컬럼이 아니므로 semantic
 * schema 밖이라고 거부되지 않고, 단위 자리 밖의 날짜 컬럼 인자는 다른 컬럼과 똑같이 판정된다.
 *
 * Rule: SL-I69
 */
@DisplayName("BigQuery 날짜 단위 인자 — 컬럼으로 읽지 않고, 컬럼 인자는 판정한다")
class BigQueryDateUnitOutsideSemanticSchemaTest {

    private static final Dialect BIGQUERY = Dialect.of("bigquery");

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(Map.of(
                    "name", "orders",
                    "node_relation", Map.of("alias", "orders"),
                    "columns", List.of(
                            Map.of("name", "order_date", "column", "order_date"),
                            Map.of("name", "amount", "column", "amount")))),
            "expressions", List.of());

    private static SemanticSchemaGuard.Verdict judge(String sql) {
        return SemanticSchemaGuard.judge(sql, BIGQUERY, MANIFEST, null, RequestAttributes.empty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT DATE_TRUNC(order_date, MONTH) AS m, SUM(amount) FROM orders GROUP BY m",
            "SELECT DATETIME_TRUNC(order_date, DAY) AS d FROM orders",
            "SELECT TIMESTAMP_TRUNC(order_date, WEEK) AS d FROM orders",
            "SELECT TIMESTAMP_TRUNC(order_date, DAY, 'Asia/Seoul') AS d FROM orders",
            "SELECT DATE_TRUNC(order_date, WEEK(MONDAY)) AS d FROM orders",
            "SELECT DATE_TRUNC(order_date, QUARTER) AS d FROM orders",
            "SELECT DATE_DIFF(order_date, order_date, DAY) AS d FROM orders",
            "SELECT TIMESTAMP_DIFF(order_date, order_date, HOUR) AS d FROM orders",
            "SELECT LAST_DAY(order_date, MONTH) AS d FROM orders",
            "SELECT date_trunc(order_date, month) AS m FROM orders"})
    @DisplayName("단위 자리의 낱말은 거부되지 않는다")
    void unitWordPasses(String sql) {
        assertThat(judge(sql).passed()).as(sql).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT DATE_TRUNC(no_such_col, MONTH) AS m FROM orders",
            "SELECT DATETIME_TRUNC(no_such_col, DAY) AS d FROM orders",
            "SELECT DATE_DIFF(order_date, no_such_col, DAY) AS d FROM orders",
            "SELECT DATE_DIFF(no_such_col, order_date, DAY) AS d FROM orders",
            "SELECT TIMESTAMP_TRUNC(no_such_col, DAY, 'Asia/Seoul') AS d FROM orders"})
    @DisplayName("단위 자리 밖의 미등록 컬럼은 그 이름으로 거부된다")
    void unregisteredColumnArgumentIsNamed(String sql) {
        SemanticSchemaGuard.Verdict verdict = judge(sql);
        assertThat(verdict.passed()).as(sql).isFalse();
        assertThat(verdict.refusal().names()).as(sql).containsExactly("no_such_col");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT DATE_TRUNC(order_date, no_such_col) AS m FROM orders",
            "SELECT DATE_TRUNC(order_date, WEEK(no_such_col)) AS m FROM orders"})
    @DisplayName("단위 자리라도 단위 낱말이 아닌 이름은 컬럼으로 판정되어 거부된다")
    void nonUnitInUnitPositionIsStillAColumn(String sql) {
        SemanticSchemaGuard.Verdict verdict = judge(sql);
        assertThat(verdict.passed()).as(sql).isFalse();
        assertThat(verdict.refusal().names()).as(sql).containsExactly("no_such_col");
    }
}
