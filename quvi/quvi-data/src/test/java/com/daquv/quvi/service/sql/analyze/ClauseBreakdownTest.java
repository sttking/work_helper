package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 최외곽 SELECT 의 절별 분해. 표시용 파생이지만 두 소비자가 있고 둘 다
 * 조용히 틀릴 수 있다: 채팅 표가 이걸로 "지표/조건/…" 을 그리고, 라벨 freeze 게이트가
 * {@code deep} 을 <b>판정 신호</b>로 읽는다.
 *
 * <p>가장 위험한 실패는 <b>의미 변조</b>다 — OR 을 쪼개 AND 처럼 보이게 하거나, QUALIFY 를
 * 빠뜨려 "조건 없음" 으로 읽히게 하는 것. 둘 다 표가 멀쩡해 보인다.
 *
 * Rule: QB-C1, QB-C2, QB-C3, QB-C4, QB-C5, QB-C6, QB-C7, QB-I1, QB-I2, QB-I11
 */
@DisplayName("절 분해")
class ClauseBreakdownTest {

    private static Map<String, Object> breakdown(String sql) {
        return breakdown(sql, "postgres");
    }

    private static Map<String, Object> breakdown(String sql, String dialect) {
        Expression parsed = SqlAst.parseOne(sql, Dialect.of(dialect));
        Map<String, Boolean> features = new LinkedHashMap<>();
        features.put("has_cte", !parsed.findAll(com.daquv.quvi.sqlast.exp.With.class).isEmpty());
        features.put("has_union",
                !parsed.findAll(com.daquv.quvi.sqlast.exp.SetOperation.class).isEmpty());
        features.put("has_subquery",
                !parsed.findAll(com.daquv.quvi.sqlast.exp.Subquery.class).isEmpty());
        return ClauseBreakdown.extract(sql, parsed, Dialect.of(dialect), features);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> coverage(Map<String, Object> breakdown) {
        return (Map<String, Object>) breakdown.get("coverage");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> bucket(Map<String, Object> breakdown, String name) {
        Object value = breakdown.get(name);
        return value == null ? List.of() : (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> deepBucket(Map<String, Object> breakdown, String name) {
        Map<String, Object> deep = (Map<String, Object>) breakdown.get("deep");
        return deep == null ? List.of() : bucket(deep, name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nested(Map<String, Object> breakdown, String name) {
        Object value = breakdown.get(name);
        return value == null ? Map.of() : (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> branches(Map<String, Object> breakdown) {
        Object value = nested(breakdown, "set_operation").get("branches");
        return value == null ? List.of() : (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> combinations(Map<String, Object> breakdown) {
        Object value = nested(breakdown, "set_operation").get("combinations");
        return value == null ? List.of() : (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> columnsOf(Map<String, Object> entry) {
        Object value = entry.get("columns");
        return value == null ? List.of() : (List<Map<String, Object>>) value;
    }

    private static List<String> columnOps(Map<String, Object> breakdown) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> filter : bucket(breakdown, "filters")) {
            out.add(filter.get("column") + ":" + filter.get("op"));
        }
        return out;
    }

    @Nested
    @DisplayName("다섯 버킷")
    class Buckets {

        @Test
        @DisplayName("지표·조건·분류·정렬·개수 제한이 한 번에 나온다")
        void allFiveBuckets() {
            Map<String, Object> result = breakdown("SELECT branch_name, SUM(amount) AS total_amount "
                    + "FROM trades WHERE bank_code = '090' AND trade_date >= '2026-01-01' "
                    + "GROUP BY branch_name ORDER BY total_amount DESC LIMIT 10");

            assertThat(result).isNotNull();
            assertThat(result.get("partial")).isEqualTo(false);

            List<Map<String, Object>> metrics = bucket(result, "metrics");
            assertThat(metrics).extracting(metric -> metric.get("name"))
                    .containsExactly("branch_name", "total_amount");
            assertThat(metrics.get(0).get("aggregated")).isEqualTo(false);
            assertThat(metrics.get(1).get("aggregated")).isEqualTo(true);
            assertThat(metrics.get(1).get("func")).isEqualTo("SUM");
            assertThat(metrics.get(1).get("source_column")).isEqualTo("amount");

            assertThat(columnOps(result)).containsExactly("bank_code:EQ", "trade_date:GTE");
            assertThat(bucket(result, "filters").get(0).get("literals")).isEqualTo(List.of("090"));
            assertThat(bucket(result, "filters").get(1).get("clause")).isEqualTo("where");

            assertThat(bucket(result, "group_by")).containsExactly(
                    entry("column", "branch_name", "table", null, "from_select", true));
            assertThat(bucket(result, "order_by").get(0).get("column")).isEqualTo("total_amount");
            assertThat(bucket(result, "order_by").get(0).get("direction")).isEqualTo("DESC");
            assertThat(result.get("limit")).isEqualTo(10);
        }

        @Test
        @DisplayName("`*` 와 절 없는 질의")
        void starAndNoClauses() {
            Map<String, Object> result = breakdown("SELECT * FROM t");

            assertThat(bucket(result, "metrics")).containsExactly(
                    entry("name", "*", "aggregated", false));
            assertThat(bucket(result, "filters")).isEmpty();
            assertThat(result.get("limit")).isNull();
        }

        @Test
        @DisplayName("HAVING 은 절 이름이 붙고, 컬럼-리터럴이 아니면 원문 조각이 된다")
        void havingIsTagged() {
            Map<String, Object> result =
                    breakdown("SELECT g, COUNT(*) AS cnt FROM t GROUP BY g HAVING COUNT(*) > 5");

            assertThat(bucket(result, "filters")).hasSize(1);
            assertThat(bucket(result, "filters").get(0).get("clause")).isEqualTo("having");
            assertThat(bucket(result, "filters").get(0)).containsKey("raw_sql");
        }

        @Test
        @DisplayName("IN · BETWEEN · IS NULL")
        void inBetweenIsNull() {
            Map<String, Object> result = breakdown("SELECT a FROM t WHERE c1 IN ('x', 'y') "
                    + "AND c2 BETWEEN 1 AND 9 AND c3 IS NULL");

            assertThat(bucket(result, "filters")).extracting(filter -> filter.get("op"))
                    .containsExactly("IN", "BETWEEN", "IS_NULL");
            assertThat(bucket(result, "filters").get(0).get("literals")).isEqualTo(List.of("x", "y"));
            assertThat(bucket(result, "filters").get(1).get("literals")).isEqualTo(List.of("1", "9"));
            assertThat(bucket(result, "filters").get(2).get("literals")).isEqualTo(List.of());
        }
    }

    @Nested
    @DisplayName("의미 보존 — 쪼개면 뜻이 바뀌는 것은 통째로 둔다")
    class MeaningPreservation {

        @Test
        @DisplayName("컬럼이 우변이면 연산자를 뒤집어 방향을 지킨다")
        void reversedInequalityMirrorsTheOperator() {
            Map<String, Object> filter = bucket(breakdown("SELECT a FROM t WHERE 5 < amount"),
                    "filters").get(0);

            assertThat(filter.get("column")).isEqualTo("amount");
            assertThat(filter.get("op")).isEqualTo("GT");
            assertThat(filter.get("literals")).isEqualTo(List.of("5"));
        }

        @Test
        @DisplayName("OR · NOT · 컬럼끼리 비교 · 스칼라 서브쿼리는 원문 조각으로 남는다")
        void unsplittableShapesStayRaw() {
            Map<String, Object> or = breakdown("SELECT a FROM t WHERE c1 = 'x' OR c2 = 'y'");
            assertThat(bucket(or, "filters")).hasSize(1);
            assertThat(String.valueOf(bucket(or, "filters").get(0).get("raw_sql")).toUpperCase())
                    .contains("OR");

            assertThat(bucket(breakdown("SELECT a FROM t WHERE NOT c1 IN ('x')"), "filters").get(0))
                    .containsKey("raw_sql");
            assertThat(bucket(breakdown("SELECT a FROM t WHERE c1 = c2"), "filters").get(0))
                    .containsKey("raw_sql");
            assertThat(bucket(breakdown("SELECT a FROM t WHERE c1 = (SELECT MAX(x) FROM u)"),
                    "filters").get(0)).containsKey("raw_sql");
        }

        @Test
        @DisplayName("ESCAPE 가 붙은 LIKE 는 원문 조각으로 남고 짚은 컬럼을 싣는다 — 패턴만 실으면 와일드카드를 잘못 읽는다")
        void likeWithEscapeStaysRaw() {
            Map<String, Object> filter = bucket(breakdown(
                    "SELECT a FROM t WHERE code LIKE '%10!%' ESCAPE '!'"), "filters").get(0);

            assertThat(filter).doesNotContainKey("op");
            assertThat(filter.get("raw_sql")).isEqualTo("code LIKE '%10!%' ESCAPE '!'");
            assertThat(columnsOf(filter)).extracting(c -> c.get("column")).containsExactly("code");

            assertThat(bucket(breakdown("SELECT a FROM t WHERE code ILIKE 'a!_%' ESCAPE '!'"),
                    "filters").get(0)).containsKey("raw_sql").doesNotContainKey("op");
            assertThat(columnOps(breakdown("SELECT a FROM t WHERE code LIKE 'a%'")))
                    .containsExactly("code:LIKE");
        }

        @Test
        @DisplayName("원문 조각은 고객이 쓴 철자 그대로다 — 우리 표기로 다시 쓰지 않는다")
        void rawFragmentsComeFromTheSource() {
            String sql = "SELECT a FROM t WHERE nvl(c1,'') = c2";

            // 되찍었다면 `NVL` 이 `COALESCE` 로, 소문자가 대문자로 바뀌어 나왔을 자리다.
            assertThat(bucket(breakdown(sql), "filters").get(0).get("raw_sql"))
                    .isEqualTo("nvl(c1,'') = c2");
        }

        @Test
        @DisplayName("여러 줄에 걸쳐 쓴 식도 한 줄로 들어간다 — 표의 한 칸이다")
        void rawFragmentsAreOneLine() {
            String sql = """
                    SELECT a FROM t
                    WHERE  substring(c1,
                                     1,  2) = c2""";

            assertThat(bucket(breakdown(sql), "filters").get(0).get("raw_sql"))
                    .isEqualTo("substring(c1, 1, 2) = c2");
        }
    }

    @Nested
    @DisplayName("집계 시그니처")
    class AggregateSignature {

        @Test
        @DisplayName("함수 이름은 원문 철자다 — node 종류로 되찍으면 밑줄이 사라진다")
        // 대소문자는 시그니처라 접지만, 철자(밑줄)는 고객이 쓴 것이다.
        void functionNamesKeepTheirSpelling() {
            Map<String, Object> breakdown =
                    breakdown("SELECT Stddev_Samp(amt) AS s FROM t");

            assertThat(bucket(breakdown, "metrics").get(0))
                    .containsEntry("func", "STDDEV_SAMP")
                    .containsEntry("aggregated", true);
        }
    }

    @Nested
    @DisplayName("부분 분해 신호")
    class PartialSignal {

        @Test
        @DisplayName("CTE·집합 연산·서브쿼리가 있으면 부분임을 밝힌다")
        void partialIsFlagged() {
            assertThat(breakdown("WITH c AS (SELECT 1 AS x) SELECT x FROM c").get("partial"))
                    .isEqualTo(true);
            assertThat(breakdown("SELECT a FROM t UNION SELECT b FROM u").get("partial"))
                    .isEqualTo(true);
            assertThat(breakdown("SELECT a FROM t WHERE a IN (SELECT b FROM u)").get("partial"))
                    .isEqualTo(true);
        }

        @Test
        @DisplayName("PREWHERE 는 WHERE 처럼 조건 목록에 실리고 회계에 잡힌다")
        void prewhereIsAFilter() {
            Map<String, Object> result = breakdown(
                    "SELECT count() FROM t PREWHERE d = '2024-01-01' WHERE a = 1", "clickhouse");

            assertThat(bucket(result, "filters")).extracting(f -> f.get("column"))
                    .containsExactly("a", "d");
            assertThat(coverage(result)).containsEntry("predicates", 2);
        }

        @Test
        @DisplayName("계층 질의와 표본 추출은 표에 자리가 없어도 부분임을 밝힌다")
        void rowSelectionOutsidePredicatesIsFlagged() {
            assertThat(breakdown("SELECT id FROM t START WITH parent_id IS NULL "
                    + "CONNECT BY PRIOR id = parent_id", "oracle").get("partial")).isEqualTo(true);
            assertThat(breakdown("SELECT count(*) FROM t TABLESAMPLE SYSTEM (10)").get("partial"))
                    .isEqualTo(true);
        }

        @Test
        @DisplayName("PIVOT·UNPIVOT 한 소스는 조건·분류 기준이 비어도 부분임을 밝힌다")
        void pivotedSourceIsFlagged() {
            assertThat(breakdown("SELECT * FROM sales PIVOT (SUM(amt) FOR m IN ('1', '2'))", "oracle"))
                    .containsEntry("partial", true);
            assertThat(breakdown("SELECT * FROM sales UNPIVOT (amt FOR m IN (m1, m2))", "oracle"))
                    .containsEntry("partial", true);
            assertThat(breakdown("SELECT * FROM sales", "oracle")).containsEntry("partial", false);
        }

        @Test
        @DisplayName("평평한 버킷은 첫 갈래다 — 갈래를 모르는 소비자가 읽는 자리")
        void setOperationUsesTheFirstBranch() {
            Map<String, Object> result =
                    breakdown("SELECT a FROM t WHERE a = 'L' UNION SELECT b FROM u WHERE b = 'R'");

            assertThat(bucket(result, "filters").get(0).get("literals")).isEqualTo(List.of("L"));
        }

        @Test
        @DisplayName("SELECT 가 아니면 분해하지 않는다")
        void nonSelectYieldsNothing() {
            assertThat(breakdown("1 + 1")).isNull();
        }
    }

    @Nested
    @DisplayName("상수식 표시 — 값이 아니라 SQL 조각인 자리")
    class ExpressionLiterals {

        @Test
        @DisplayName("평범한 리터럴에는 표시가 없다")
        void plainLiteralsAreNotFlagged() {
            for (Map<String, Object> filter
                    : bucket(breakdown("SELECT a FROM t WHERE b = '090' AND n > 5 AND f = TRUE"),
                    "filters")) {
                assertThat(filter).doesNotContainKey("expr_literals");
            }
        }

        @Test
        @DisplayName("날짜 식은 표시가 붙고 원문이 실린다")
        void dateExpressionIsFlagged() {
            Map<String, Object> filter = bucket(breakdown("SELECT a FROM t WHERE trsc_dt >= "
                    + "TO_CHAR(DATE_TRUNC('MONTH', CURRENT_DATE), 'YYYYMMDD')"), "filters").get(0);

            assertThat(filter.get("op")).isEqualTo("GTE");
            assertThat(filter.get("expr_literals")).isEqualTo(List.of(0));
            assertThat(String.valueOf(((List<?>) filter.get("literals")).get(0)))
                    .contains("CURRENT_DATE");
        }

        @Test
        @DisplayName("EXPRESSION('이름') 은 상수식 표시가 붙지 않는다 — 돈 SQL 이 아니라 고객 DB 로 보내면 안 된다")
        void expressionCallIsNotFlaggedForConstantEvaluation() {
            Map<String, Object> compared = bucket(
                    breakdown("SELECT a FROM t WHERE amt > EXPRESSION('threshold')"), "filters").get(0);
            assertThat(compared).doesNotContainKey("expr_literals");
            assertThat(((List<?>) compared.get("literals")).get(0)).isEqualTo("EXPRESSION('threshold')");

            Map<String, Object> listed = bucket(
                    breakdown("SELECT a FROM t WHERE branch_cd IN (EXPRESSION('closed_branches'))"), "filters").get(0);
            assertThat(listed).doesNotContainKey("expr_literals");
        }

        @Test
        @DisplayName("집계·윈도 호출이 든 값은 상수식이 아니다 — 떼어 평가하면 돈 SQL 과 다른 값이 적힌다")
        void aggregateOrWindowValueIsKeptRaw() {
            List<Map<String, Object>> qualify = bucket(breakdown("SELECT dept, ROW_NUMBER() OVER "
                    + "(ORDER BY amt DESC) AS rn FROM t QUALIFY rn <= COUNT(*) OVER () * 0.1", "bigquery"),
                    "filters").stream().filter(filter -> "qualify".equals(filter.get("clause"))).toList();
            assertThat(qualify).hasSize(1);
            assertThat(qualify.get(0)).containsKey("raw_sql").doesNotContainKey("op");

            Map<String, Object> having = bucket(breakdown("SELECT dept, COUNT(*) AS cnt FROM t "
                    + "GROUP BY dept HAVING cnt > COUNT(*) * 0.1"), "filters").stream()
                    .filter(filter -> "having".equals(filter.get("clause"))).findFirst().orElseThrow();
            assertThat(having).containsKey("raw_sql").doesNotContainKey("expr_literals");
        }

        @Test
        @DisplayName("BETWEEN·IN 은 식인 자리의 위치까지 짚는다")
        void positionsAreExact() {
            Map<String, Object> between = bucket(breakdown("SELECT a FROM t WHERE d BETWEEN "
                    + "'20260101' AND TO_CHAR(CURRENT_DATE, 'YYYYMMDD')"), "filters").get(0);
            assertThat(between.get("op")).isEqualTo("BETWEEN");
            assertThat(((List<?>) between.get("literals")).get(0)).isEqualTo("20260101");
            assertThat(between.get("expr_literals")).isEqualTo(List.of(1));

            Map<String, Object> in = bucket(
                    breakdown("SELECT a FROM t WHERE d IN ('x', UPPER('y'), 'z')"), "filters").get(0);
            assertThat(in.get("op")).isEqualTo("IN");
            // 위치가 어긋나면 호출자가 엉뚱한 값을 치환한다.
            assertThat(in.get("expr_literals")).isEqualTo(List.of(1));
            assertThat(((List<?>) in.get("literals")).get(0)).isEqualTo("x");
            assertThat(((List<?>) in.get("literals")).get(2)).isEqualTo("z");
        }

        // 상수식 텍스트는 그대로 사용자 DB 에서 평가된다 — 방금 돈 SQL 의 부분식이어야 한다.
        @Test
        @DisplayName("여러 줄 상수식도 한 줄로 접는다 — 접어도 같은 SQL 일 때")
        void multiLineExpressionIsFolded() {
            Map<String, Object> filter = bucket(breakdown("""
                    SELECT a FROM t
                    WHERE d >= TO_CHAR(DATE_TRUNC('MONTH',
                                                  CURRENT_DATE), 'YYYYMMDD')"""), "filters").get(0);

            assertThat(filter.get("expr_literals")).isEqualTo(List.of(0));
            assertThat(((List<?>) filter.get("literals")).get(0))
                    .isEqualTo("TO_CHAR(DATE_TRUNC('MONTH', CURRENT_DATE), 'YYYYMMDD')");
        }

        @Test
        @DisplayName("줄 주석이 든 상수식은 접지 않는다 — 접으면 주석이 뒤의 식을 삼킨다")
        void expressionWithLineCommentKeepsItsSource() {
            String expression = "DATE_TRUNC('month', CURRENT_DATE) -- start\n      - INTERVAL '1' MONTH";
            Map<String, Object> filter = bucket(
                    breakdown("SELECT a FROM t WHERE d >= " + expression), "filters").get(0);

            assertThat(filter.get("expr_literals")).isEqualTo(List.of(0));
            assertThat(((List<?>) filter.get("literals")).get(0)).isEqualTo(expression);
        }

        @Test
        @DisplayName("따옴표 안 공백은 접지 않는다 — 접으면 값이 바뀐다")
        void expressionWithSpacesInStringKeepsItsSource() {
            String expression = "TO_CHAR(CURRENT_DATE,\n        'YYYY  MM')";
            Map<String, Object> filter = bucket(
                    breakdown("SELECT a FROM t WHERE d = " + expression), "filters").get(0);

            assertThat(filter.get("expr_literals")).isEqualTo(List.of(0));
            assertThat(((List<?>) filter.get("literals")).get(0)).isEqualTo(expression);
        }
    }

    @Nested
    @DisplayName("SELECT 별칭 정규화 — 같은 식이 표에서 갈리지 않게")
    class AliasNormalization {

        @Test
        @DisplayName("GROUP BY 가 SELECT 항목을 식으로 다시 쓰면 그 별칭으로 보인다")
        void groupByExpressionMatchesSelectAlias() {
            Map<String, Object> result = breakdown("SELECT dept, TO_CHAR(ts, 'HH24:MI') AS hhmm, "
                    + "SUM(amt) AS total FROM t GROUP BY dept, TO_CHAR(ts, 'HH24:MI')");

            assertThat(bucket(result, "group_by").get(0))
                    .isEqualTo(entry("column", "dept", "table", null, "from_select", true));
            assertThat(bucket(result, "group_by").get(1))
                    .containsEntry("column", "hhmm").containsEntry("from_select", true);
        }

        @Test
        @DisplayName("ORDER BY 의 별칭 자기참조와 별칭 없이 투영한 컬럼은 표시되고, SELECT 에 없는 컬럼은 아니다")
        void orderByProjectedColumnsAreMarked() {
            Map<String, Object> result = breakdown(
                    "SELECT a, SUM(b) AS total FROM t GROUP BY a, c ORDER BY total DESC, a ASC, c");

            assertThat(bucket(result, "order_by").get(0).get("column")).isEqualTo("total");
            assertThat(bucket(result, "order_by").get(0).get("from_select")).isEqualTo(true);
            assertThat(bucket(result, "order_by").get(1)).containsEntry("from_select", true);
            assertThat(bucket(result, "order_by").get(2))
                    .doesNotContainKey("from_select").containsEntry("source_table", "t");
        }

        @Test
        @DisplayName("한정자를 붙여 투영한 컬럼은 같은 한정자로든 한정자 없이든 부르면 표시되고, 다른 한정자면 아니다")
        void qualifiedProjectionIsMarkedByItsQualifier() {
            Map<String, Object> result = breakdown("SELECT a.x, SUM(b.y) AS total FROM a JOIN b ON a.id = b.id "
                    + "GROUP BY a.x, b.x ORDER BY x");

            assertThat(bucket(result, "group_by").get(0)).containsEntry("from_select", true);
            assertThat(bucket(result, "group_by").get(1)).doesNotContainKey("from_select");
            assertThat(bucket(result, "order_by").get(0)).containsEntry("from_select", true);
        }

        @Test
        @DisplayName("한정자 없이 투영한 컬럼을 한정자 붙여 불러도 표시되고, 같은 이름의 별칭이 가린 table 컬럼은 아니다")
        void unqualifiedProjectionIsMarkedWhenCalledByQualifier() {
            Map<String, Object> result = breakdown("SELECT region, SUM(y) AS total FROM t GROUP BY t.region");

            assertThat(bucket(result, "group_by").get(0)).containsEntry("from_select", true);

            Map<String, Object> aliased = breakdown("SELECT LEFT(d, 6) AS ym, SUM(y) AS total FROM t GROUP BY t.ym");

            assertThat(bucket(aliased, "group_by").get(0)).doesNotContainKey("from_select");
        }

        @Test
        @DisplayName("한정자가 붙은 동명 컬럼은 자기참조가 아니다")
        void qualifiedColumnIsNotSelfReference() {
            Map<String, Object> result = breakdown("SELECT LEFT(d, 6) AS ym FROM t GROUP BY t.ym");

            assertThat(bucket(result, "group_by").get(0).get("column")).isEqualTo("ym");
            assertThat(bucket(result, "group_by").get(0)).doesNotContainKey("from_select");
        }

        @Test
        @DisplayName("SELECT 에 없는 식은 원문 조각으로 남는다")
        void unmatchedExpressionStaysRaw() {
            Map<String, Object> item = bucket(
                    breakdown("SELECT a FROM t ORDER BY CASE WHEN a IS NULL THEN 1 ELSE 0 END"),
                    "order_by").get(0);

            assertThat(item).containsKey("raw_sql").doesNotContainKey("from_select");
        }
    }

    @Nested
    @DisplayName("QUALIFY — 빠뜨리면 \"조건 없음\" 으로 읽힌다")
    class QualifyClause {

        @Test
        @DisplayName("윈도 비교는 원문 조각으로 동행한다")
        void windowPredicateIsKeptAsRaw() {
            Map<String, Object> result = breakdown("SELECT dept, SUM(amt) AS total FROM t "
                    + "GROUP BY dept QUALIFY ROW_NUMBER() OVER (ORDER BY SUM(amt) DESC) <= 3",
                    "bigquery");

            List<Map<String, Object>> qualify = bucket(result, "filters").stream()
                    .filter(filter -> "qualify".equals(filter.get("clause"))).toList();
            assertThat(qualify).hasSize(1);
            assertThat(String.valueOf(qualify.get(0).get("raw_sql"))).contains("ROW_NUMBER");
        }

        @Test
        @DisplayName("별칭 비교는 분류된 조건으로 동행한다")
        void aliasComparisonIsClassified() {
            Map<String, Object> result = breakdown("SELECT dept, RANK() OVER (ORDER BY amt DESC) "
                    + "AS rnk FROM t QUALIFY rnk <= 3", "bigquery");

            List<Map<String, Object>> qualify = bucket(result, "filters").stream()
                    .filter(filter -> "qualify".equals(filter.get("clause"))).toList();
            assertThat(qualify).hasSize(1);
            assertThat(qualify.get(0).get("column")).isEqualTo("rnk");
            assertThat(qualify.get(0).get("op")).isEqualTo("LTE");
            assertThat(qualify.get(0).get("literals")).isEqualTo(List.of("3"));
        }
    }

    @Nested
    @DisplayName("안쪽 조건 끌어올리기 — 출력 전체에 참인 것만")
    class FilterLifting {

        @Test
        @DisplayName("패스스루 서브쿼리의 WHERE 가 올라온다")
        void passthroughSubqueryWhereIsLifted() {
            Map<String, Object> result = breakdown("SELECT dept, SUM(amt) AS total FROM ("
                    + "  SELECT dept, amt FROM sales"
                    + "  WHERE ymd >= '20260501' AND ymd <= '20260531' AND deal_type = '매입'"
                    + ") AS inner_query GROUP BY dept");

            assertThat(columnOps(result))
                    .containsExactly("ymd:GTE", "ymd:LTE", "deal_type:EQ");
            assertThat(result.get("partial")).as("경고는 보수적으로 유지").isEqualTo(true);
        }

        @Test
        @DisplayName("집계 층의 pre-agg WHERE 도 올라온다 — 출력 전체에 참이라서")
        void aggregatingInnerWhereIsLifted() {
            Map<String, Object> result = breakdown("SELECT x FROM (SELECT a AS x, COUNT(*) AS c "
                    + "FROM t WHERE k = 1 GROUP BY a) AS agg");

            assertThat(bucket(result, "filters")).hasSize(1);
            assertThat(columnOps(result)).containsExactly("k:EQ");
            assertThat(bucket(result, "filters").get(0).get("literals")).isEqualTo(List.of("1"));
        }

        @Test
        @DisplayName("CTE 본문의 WHERE 도 올라온다")
        void cteWhereIsLifted() {
            Map<String, Object> result = breakdown("WITH g AS (SELECT a, SUM(b) AS s FROM t "
                    + "WHERE c = 'x' GROUP BY a) SELECT * FROM g");

            assertThat(columnOps(result)).contains("c:EQ");
        }

        @Test
        @DisplayName("INNER JOIN 양쪽 소스의 WHERE 가 모두 올라온다")
        void bothSidesOfAnInnerJoinAreLifted() {
            Map<String, Object> result = breakdown("SELECT bucket, cnt, grant_sum FROM ("
                    + "  SELECT e.bucket AS bucket, COUNT(*) AS cnt, SUM(p.amt) AS grant_sum FROM ("
                    + "    SELECT amt, emp_id, no FROM prj"
                    + "    WHERE st_dt >= '20250101' AND st_dt <= '20251231'"
                    + "  ) AS p"
                    + "  INNER JOIN (SELECT emp_no AS bucket, emp_no FROM emp WHERE reg IS NULL) AS e"
                    + "  ON p.emp_id = e.emp_no GROUP BY e.bucket"
                    + ") AS agg ORDER BY bucket ASC", "tsql");

            assertThat(columnOps(result))
                    .contains("st_dt:GTE", "st_dt:LTE", "reg:IS_NULL");
        }

        @Test
        @DisplayName("LEFT JOIN 의 nullable 쪽과 안쪽 LIMIT 은 올리지 않는다")
        void nullableSidesAndSamplingAreNotLifted() {
            Map<String, Object> leftJoin = breakdown("SELECT a.x FROM a "
                    + "LEFT JOIN (SELECT y FROM b WHERE q = 'skip') c ON a.x = c.y");
            assertThat(columnOps(leftJoin)).doesNotContain("q:EQ");

            Map<String, Object> limited = breakdown(
                    "SELECT x FROM (SELECT a AS x FROM t WHERE k = 1 LIMIT 5) s");
            assertThat(columnOps(limited)).doesNotContain("k:EQ");
        }

        /**
         * 같은 계층에 LEFT JOIN 이 있어도 <b>필수측</b>의 WHERE 는 출력 전체에 참이다 — nullable
         * 우변 하나 때문에 필수측까지 포기하면 표에 조건이 통째로 비어 보인다.
         */
        @Test
        @DisplayName("옆에 LEFT JOIN 이 있어도 필수측 WHERE 는 올라온다 — 우변 것만 안 올라온다")
        void requiredSideIsLiftedDespiteALeftJoinBeside() {
            Map<String, Object> result = breakdown("SELECT id, cnt FROM ("
                    + "  SELECT p.id AS id, COUNT(c.x) AS cnt FROM ("
                    + "    SELECT id FROM proj WHERE st = '20250101'"
                    + "  ) AS p"
                    + "  LEFT JOIN (SELECT pid AS x FROM acct WHERE kind = 'card') AS c"
                    + "  ON p.id = c.x GROUP BY p.id"
                    + ") AS agg");

            assertThat(columnOps(result)).contains("st:EQ").doesNotContain("kind:EQ");
        }

        /**
         * RIGHT JOIN 은 그때까지 붙은 좌변 전체를 nullable 로 만든다 — 앞에서 INNER 로 붙은 소스의 WHERE 는
         * 우변만 남은 행에는 참이 아니다. 보존 쪽인 우변의 WHERE 는 출력 전체에 참이다.
         */
        @Test
        @DisplayName("RIGHT JOIN 앞의 INNER 소스 조건은 nullable 이고, RIGHT 의 우변 조건은 올라온다")
        void rightJoinMakesEverythingBeforeItNullable() {
            Map<String, Object> result = breakdown("SELECT c.id FROM a "
                    + "JOIN (SELECT id FROM b WHERE flag = 'Y') bb ON a.id = bb.id "
                    + "RIGHT JOIN (SELECT id FROM t WHERE region = 'KR') c ON bb.id = c.id");

            assertThat(columnOps(result)).contains("region:EQ").doesNotContain("flag:EQ");
            assertThat(bucket(result, "scoped_filters"))
                    .anySatisfy(f -> assertThat(f).containsEntry("column", "flag").containsEntry("scope", "nullable"));
        }

        @Test
        @DisplayName("FULL JOIN 은 양쪽 조건을 다 올리지 않는다")
        void fullJoinLiftsNeitherSide() {
            Map<String, Object> result = breakdown("SELECT a.x FROM (SELECT x FROM s WHERE p = 1) a "
                    + "FULL JOIN (SELECT y FROM u WHERE q = 2) c ON a.x = c.y");

            assertThat(columnOps(result)).doesNotContain("p:EQ", "q:EQ");
        }

        /** 쉼표(CROSS) 조인의 양측은 둘 다 필수 소스다 — 한쪽의 WHERE 도 출력 전체에 참이다. */
        @Test
        @DisplayName("쉼표 조인 소스의 WHERE 도 올라온다")
        void crossJoinSourceWhereIsLifted() {
            Map<String, Object> result = breakdown("SELECT g, total FROM ("
                    + "  SELECT d.g AS g, SUM(s.v) AS total FROM ("
                    + "    SELECT v, gid FROM sales WHERE region = 'KR'"
                    + "  ) AS s, dim d GROUP BY d.g"
                    + ") AS agg");

            assertThat(columnOps(result)).contains("region:EQ");
        }

        /** NATURAL JOIN 은 내부 조인이다 — 그 소스의 WHERE 도 출력 전체에 참이고, CTE 도 필수 자리로 쓰인 것이다. */
        @Test
        @DisplayName("NATURAL JOIN 소스의 WHERE 는 nullable 이 아니라 올라온다")
        void naturalJoinSourceWhereIsLifted() {
            Map<String, Object> derived = breakdown("SELECT a.x FROM a "
                    + "NATURAL JOIN (SELECT x FROM b WHERE region = 'KR') c");
            assertThat(columnOps(derived)).contains("region:EQ");
            assertThat(bucket(derived, "scoped_filters")).isEmpty();

            Map<String, Object> cte = breakdown("WITH base AS (SELECT id FROM t WHERE c = 'x') "
                    + "SELECT b1.id FROM base b1 NATURAL JOIN base b2");
            assertThat(columnOps(cte)).containsExactly("c:EQ");
        }

        /**
         * ⚠️ 집합 연산의 한 갈래에만 있는 조건은 <b>출력 전체에 참이 아니다</b> — 올리면 표가
         * "이 조건으로 걸러진 결과" 라고 거짓말한다.
         */
        @Test
        @DisplayName("집합 연산 한 갈래의 WHERE 는 올리지 않는다")
        void unionBranchWhereIsNotLifted() {
            Map<String, Object> result = breakdown("SELECT x FROM ("
                    + "SELECT a AS x FROM t WHERE k = 1 UNION ALL SELECT b AS x FROM u) AS un");

            assertThat(bucket(result, "filters")).isEmpty();
        }

        @Test
        @DisplayName("여러 번 참조된 CTE 라도 전부 필수 자리면 딱 한 번 올라온다")
        void multiUseCteLiftsOnceWhenEveryReferenceIsRequired() {
            Map<String, Object> result = breakdown("WITH base AS (SELECT a, b FROM t WHERE c = 'x') "
                    + "SELECT b1.a FROM base b1 JOIN base b2 ON b1.a = b2.b");

            assertThat(columnOps(result))
                    .as("본문을 공유하므로 참조 수만큼 중복해 올리면 표에 같은 조건이 두 번 뜬다")
                    .containsExactly("c:EQ");
            assertThat(result.get("partial")).isEqualTo(true);
        }

        @Test
        @DisplayName("같은 CTE 가 필수·nullable 로 함께 쓰이면 올라오지 않고 부분 조건으로 따로 선다")
        void multiUseCteIsSetApartAsPartial() {
            Map<String, Object> result = breakdown(
                    "WITH base AS (SELECT id, mgr_id FROM emp WHERE active = 1) "
                            + "SELECT b1.id FROM base b1 LEFT JOIN base b2 ON b1.mgr_id = b2.id");

            assertThat(bucket(result, "filters")).isEmpty();
            assertThat(bucket(result, "scoped_filters")).singleElement()
                    .satisfies(f -> assertThat(f).containsEntry("column", "active").containsEntry("scope", "nullable"));
            assertThat(result.get("partial")).isEqualTo(true);
        }

        @Test
        @DisplayName("CTE 가 nullable 자리로만 쓰이면 참조가 몇 개든 안 올라온다")
        void multiUseCteIsNotLiftedWhenEveryReferenceIsNullable() {
            Map<String, Object> result = breakdown("WITH base AS (SELECT id FROM t WHERE c = 'x') "
                    + "SELECT m.id FROM main m "
                    + "LEFT JOIN base b1 ON m.id = b1.id "
                    + "LEFT JOIN base b2 ON m.x = b2.id");

            assertThat(bucket(result, "filters")).isEmpty();
        }

        @Test
        @DisplayName("서브쿼리 안에서 선언한 CTE 는 같은 이름의 바깥 테이블이 아니다 — 그 조건은 원문 조각에만 선다")
        void cteLocalToASubqueryIsNotTheOuterTableOfTheSameName() {
            Map<String, Object> result = breakdown("SELECT z FROM t WHERE k IN ("
                    + "WITH t AS (SELECT * FROM q WHERE p = 9) SELECT k FROM t)");

            assertThat(bucket(result, "filters")).singleElement()
                    .satisfies(f -> assertThat(String.valueOf(f.get("raw_sql"))).contains("p = 9"));
            assertThat(result).doesNotContainKey("scoped_filters");
        }

        @Test
        @DisplayName("이름이 겹치면 가장 가까운 CTE 를 읽는다 — 바깥 것과 안쪽 것의 조건이 제자리에 선다")
        void nearestCteOfTheNameIsRead() {
            Map<String, Object> result = breakdown("WITH t AS (SELECT k FROM q WHERE p = 1) "
                    + "SELECT a.k FROM t a LEFT JOIN ("
                    + "WITH t AS (SELECT k FROM r WHERE s = 2) SELECT k FROM t) b ON a.k = b.k");

            assertThat(columnOps(result)).containsExactly("p:EQ");
            assertThat(bucket(result, "scoped_filters")).singleElement()
                    .satisfies(f -> assertThat(f).containsEntry("column", "s").containsEntry("scope", "nullable"));
        }

        @Test
        @DisplayName("CTE 본문이 읽는 같은 이름의 테이블은 그 CTE 가 아니다 — nullable 로 읽어도 CTE 의 WHERE 는 올라온다")
        void tableInsideTheCteOfItsNameIsNotThatCte() {
            Map<String, Object> result = breakdown("WITH emp AS ("
                    + "SELECT d.id FROM dept d LEFT JOIN emp ON d.id = emp.dept_id WHERE d.active = 1) "
                    + "SELECT id FROM emp");

            assertThat(columnOps(result)).containsExactly("active:EQ");
            assertThat(result).doesNotContainKey("scoped_filters");
        }
    }

    @Nested
    @DisplayName("deep — 라벨 게이트가 읽는 판정 신호")
    class DeepTrace {

        @Test
        @DisplayName("한정자만 다른 쌍둥이 조건은 둘 다 남는다 — 글자만 같고 다른 조건이다")
        void twinConditionsSurviveByQualifier() {
            Map<String, Object> result = breakdown(
                    "SELECT a FROM t d1, t d2 WHERE d1.yr = 2001 AND d2.yr = 2001");

            assertThat(deepBucket(result, "filters"))
                    .extracting(filter -> filter.get("table"))
                    .containsExactlyInAnyOrder("d1", "d2");
        }

        @Test
        @DisplayName("서브쿼리에 숨은 집계의 시그니처와 식-내부 어휘를 잡는다")
        void wrappedAggregateSignature() {
            Map<String, Object> result = breakdown("SELECT com_nm, total_in, total_bal FROM ("
                    + "  SELECT t.com_nm AS com_nm, "
                    + "         SUM(CASE WHEN t.in_out_dv = '입금' THEN t.trsc_amt ELSE 0 END) AS total_in, "
                    + "         SUM(t.trsc_balance) AS total_bal "
                    + "  FROM trsc t "
                    + "  WHERE t.trsc_dt BETWEEN '2026-06-01' AND '2026-06-30' "
                    + "  GROUP BY t.com_nm"
                    + ") x");

            // 최외곽은 집계를 모른다 — 그래서 deep 이 필요하다.
            assertThat(result.get("partial")).isEqualTo(true);
            assertThat(bucket(result, "metrics"))
                    .allSatisfy(metric -> assertThat(metric.get("aggregated")).isEqualTo(false));

            Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
            for (Map<String, Object> metric : deepBucket(result, "metrics")) {
                byName.put(String.valueOf(metric.get("name")), metric);
            }
            assertThat(byName.keySet()).containsExactlyInAnyOrder("total_in", "total_bal");

            Map<String, Object> caseMetric = byName.get("total_in");
            assertThat(caseMetric.get("func")).isEqualTo("SUM");
            assertThat(caseMetric.get("expr_cols")).isEqualTo(List.of("in_out_dv", "trsc_amt"));
            assertThat(caseMetric.get("expr_lits")).isEqualTo(List.of("입금"));

            Map<String, Object> plainMetric = byName.get("total_bal");
            assertThat(plainMetric.get("func")).isEqualTo("SUM");
            assertThat(plainMetric.get("source_column")).isEqualTo("trsc_balance");

            Map<String, Object> filter = deepBucket(result, "filters").get(0);
            assertThat(filter.get("column")).isEqualTo("trsc_dt");
            assertThat(filter.get("op")).isEqualTo("BETWEEN");
            assertThat(filter.get("literals")).isEqualTo(List.of("2026-06-01", "2026-06-30"));
            assertThat(deepBucket(result, "group_by"))
                    .containsExactly(entry("column", "com_nm", "table", "t", "source_table", "trsc"));
        }

        @Test
        @DisplayName("CTE 에 숨은 집계도 같다")
        void cteWrapped() {
            Map<String, Object> result = breakdown("WITH agg AS (SELECT branch, "
                    + "AVG(intr_rate) AS avg_rate FROM acct WHERE bank_cd = '090' GROUP BY branch) "
                    + "SELECT branch, avg_rate FROM agg");

            Map<String, Object> metric = deepBucket(result, "metrics").get(0);
            assertThat(metric.get("name")).isEqualTo("avg_rate");
            assertThat(metric.get("func")).isEqualTo("AVG");
            assertThat(metric.get("source_column")).isEqualTo("intr_rate");
            assertThat(deepBucket(result, "filters").get(0).get("literals"))
                    .isEqualTo(List.of("090"));
        }

        @Test
        @DisplayName("최외곽 집계의 깊이는 0 이다")
        void topLevelAggregateHasDepthZero() {
            Map<String, Object> metric = deepBucket(
                    breakdown("SELECT g, SUM(amt) AS total FROM t WHERE y = '2026' GROUP BY g"),
                    "metrics").get(0);

            assertThat(metric.get("name")).isEqualTo("total");
            assertThat(metric.get("func")).isEqualTo("SUM");
            assertThat(metric.get("source_column")).isEqualTo("amt");
            assertThat(metric.get("depth")).isEqualTo(0);
        }

        @Test
        @DisplayName("집계 함수가 꼭대기에 없는 집계 식은 column 을 지운 뼈대를 싣는다 — 비율과 차이는 다른 뼈대다")
        void wrappedAggregateCarriesShape() {
            Map<String, Object> rounded = deepBucket(
                    breakdown("SELECT ROUND(SUM(amt), 0) AS total FROM t"), "metrics").get(0);
            Map<String, Object> ratio = deepBucket(
                    breakdown("SELECT SUM(a) / SUM(b) AS r FROM t"), "metrics").get(0);
            Map<String, Object> difference = deepBucket(
                    breakdown("SELECT SUM(a) - SUM(b) AS r FROM t"), "metrics").get(0);

            assertThat(rounded.get("func")).isNull();
            assertThat(rounded.get("shape")).isEqualTo("ROUND(SUM(C),L)");
            assertThat(ratio.get("shape")).isNotNull().isNotEqualTo(difference.get("shape"));
            assertThat(deepBucket(breakdown("SELECT SUM(amt) AS total FROM t"), "metrics").get(0))
                    .doesNotContainKey("shape");
        }

        @Test
        @DisplayName("중간 별칭을 거친 집계도 그 정의의 어휘까지 따라간다")
        void intermediateAliasChain() {
            Map<String, Object> result = breakdown("SELECT SUM(flag) AS in_cnt FROM ("
                    + "  SELECT CASE WHEN dv = '입금' THEN 1 ELSE 0 END AS flag FROM t) s");

            Map<String, Object> metric = deepBucket(result, "metrics").stream()
                    .filter(entry -> "in_cnt".equals(entry.get("name"))).findFirst().orElseThrow();
            assertThat(metric.get("expr_cols").toString()).contains("dv");
            assertThat(metric.get("expr_lits")).isEqualTo(List.of("입금"));
        }
    }

    /**
     * 값이 달라지는데 표는 멀쩡해 보이는 자리들. 여기서 빠지면 사용자는 <b>틀린 것을</b> 읽는다 —
     * 표가 비는 것보다 나쁜 실패다.
     */
    @Nested
    @DisplayName("빠지면 뜻이 달라지는 것 — 갈래 · 프레임 · DISTINCT")
    class LossyOmissions {

        @Test
        @DisplayName("ROLLUP·CUBE·GROUPING SETS 는 분류 기준에 원문으로 실린다 — 소계·총계 행이 표에서 사라지지 않는다")
        void groupingExtensionsAreCarriedAsRaw() {
            assertThat(bucket(breakdown("SELECT a, SUM(v) AS s FROM t GROUP BY ROLLUP(a)"), "group_by"))
                    .singleElement().satisfies(g -> assertThat((String) g.get("raw_sql")).startsWith("ROLLUP"));
            assertThat(bucket(breakdown("SELECT a, c, SUM(v) AS s FROM t GROUP BY GROUPING SETS ((a), (c))"),
                    "group_by")).singleElement()
                    .satisfies(g -> assertThat((String) g.get("raw_sql")).startsWith("GROUPING SETS"));
            assertThat(bucket(breakdown("SELECT a, SUM(v) AS s FROM t GROUP BY a WITH ROLLUP", "mysql"), "group_by"))
                    .hasSize(2)
                    .anySatisfy(g -> assertThat(g).containsEntry("column", "a"))
                    .anySatisfy(g -> assertThat((String) g.get("raw_sql")).contains("ROLLUP"));
        }

        @Test
        @DisplayName("FETCH FIRST·TOP 도 개수 제한이다")
        void fetchAndTopFillTheLimit() {
            Map<String, Object> fetch = breakdown(
                    "SELECT id FROM t ORDER BY amt DESC FETCH FIRST 10 ROWS ONLY", "oracle");
            assertThat(fetch.get("limit")).isEqualTo(10);
            assertThat(fetch.get("partial")).isEqualTo(false);

            assertThat(breakdown("SELECT TOP 10 id FROM t ORDER BY amt DESC", "tsql").get("limit")).isEqualTo(10);
        }

        @Test
        @DisplayName("숫자 하나로 행 수가 정해지지 않는 제한은 부분 표시가 켜진다")
        void unstatedRowCountMarksPartial() {
            Map<String, Object> ties = breakdown(
                    "SELECT id FROM t ORDER BY amt DESC FETCH FIRST 10 ROWS WITH TIES", "oracle");
            assertThat(ties.get("limit")).isNull();
            assertThat(ties.get("limit_unstated")).as("제한은 있다 — 제한 없음과 갈린다").isEqualTo(true);
            assertThat(ties.get("partial")).isEqualTo(true);
            assertThat(breakdown("SELECT id FROM t ORDER BY amt DESC LIMIT 10")).doesNotContainKey("limit_unstated");
        }

        @Test
        @DisplayName("OFFSET 이 있으면 부분 표시가 켜진다 — 11–20위가 상위 10 으로 읽히지 않는다")
        void offsetMarksPartial() {
            assertThat(breakdown("SELECT id FROM t ORDER BY amt DESC LIMIT 10 OFFSET 10").get("partial"))
                    .isEqualTo(true);
            assertThat(breakdown("SELECT id FROM t ORDER BY amt DESC LIMIT 10, 10", "mysql").get("partial"))
                    .isEqualTo(true);
            assertThat(breakdown("SELECT id FROM t ORDER BY amt DESC LIMIT 10").get("partial"))
                    .isEqualTo(false);
        }

        @Test
        @DisplayName("갈래 자기 정렬·개수 제한과 합친 결과의 것이 따로 실린다")
        void branchAndCombinedRowLimitsAreKeptApart() {
            Map<String, Object> result = breakdown(
                    "(SELECT id FROM t WHERE region = 'A' ORDER BY amt DESC LIMIT 5) "
                            + "UNION ALL (SELECT id FROM t WHERE region = 'B' ORDER BY amt DESC LIMIT 5) "
                            + "ORDER BY id LIMIT 8");

            assertThat(branches(result)).allSatisfy(b -> assertThat(b.get("limit")).isEqualTo(5));
            assertThat(nested(result, "set_operation").get("limit")).isEqualTo(8);
            assertThat(result.get("limit")).as("평평한 버킷은 그대로 합친 결과의 것").isEqualTo(8);

            Map<String, Object> plain = breakdown("SELECT a FROM t UNION SELECT b FROM u");
            assertThat(nested(plain, "set_operation")).containsEntry("limit", null).containsKey("order_by");
        }

        @Test
        @DisplayName("괄호로 싼 질의 밖에 붙은 정렬·개수 제한도 실린다 — 괄호를 벗기며 상위 10 개가 사라지지 않는다")
        void rowWindowOutsideParenthesesIsCarried() {
            Map<String, Object> combined = breakdown(
                    "(SELECT a FROM t UNION ALL SELECT a FROM u) ORDER BY a DESC LIMIT 10");
            assertThat(combined.get("limit")).isEqualTo(10);
            assertThat(bucket(combined, "order_by")).singleElement()
                    .satisfies(entry -> assertThat(entry).containsEntry("column", "a").containsEntry("direction", "DESC"));
            assertThat(nested(combined, "set_operation")).containsEntry("limit", 10);

            Map<String, Object> single = breakdown("(SELECT a FROM t WHERE k = 1 ORDER BY a) LIMIT 10");
            assertThat(single.get("limit")).isEqualTo(10);
            assertThat(bucket(single, "order_by")).singleElement()
                    .satisfies(entry -> assertThat(entry).containsEntry("column", "a"));

            Map<String, Object> branch = breakdown("((SELECT a FROM t) LIMIT 5) UNION SELECT a FROM u");
            assertThat(branches(branch).get(0)).containsEntry("limit", 5);
            assertThat(branch.get("limit")).isEqualTo(5);
        }

        @Test
        @DisplayName("괄호 밖에 붙은 안쪽 집합 연산의 정렬·개수 제한은 그때까지 합친 결과에 실린다")
        void innerSetOperationRowWindowOutsideParenthesesStaysOnItsCombination() {
            Map<String, Object> result = breakdown(
                    "((SELECT a FROM t UNION SELECT a FROM u) ORDER BY a LIMIT 5) UNION SELECT a FROM v");

            assertThat(branches(result)).hasSize(3);
            assertThat(combinations(result).get(0)).containsEntry("limit", 5);
            assertThat(bucket(combinations(result).get(0), "order_by")).singleElement()
                    .satisfies(entry -> assertThat(entry).containsEntry("column", "a"));
            assertThat(nested(result, "set_operation")).containsEntry("limit", null);

            assertThat(branches(breakdown(
                    "SELECT a FROM t UNION ALL ((SELECT a FROM u UNION ALL SELECT a FROM v) LIMIT 5)")))
                    .as("오른쪽에 묶인 집합 연산이 괄호 밖에 제한을 가지면 펴지 않는다")
                    .hasSize(2);
        }

        @Test
        @DisplayName("집합 연산의 갈래는 전부 실린다 — \"2025 년치도 함께 본다\" 가 사라지지 않는다")
        void everySetOperationBranchIsCarried() {
            Map<String, Object> result = breakdown(
                    "SELECT b, SUM(a) AS s FROM t WHERE y = '2026' GROUP BY b "
                            + "UNION ALL SELECT b, SUM(a) AS s FROM t WHERE y = '2025' GROUP BY b");

            assertThat(nested(result, "set_operation").get("op")).isEqualTo("UNION");
            assertThat(nested(result, "set_operation").get("all")).isEqualTo(true);
            assertThat(branches(result)).hasSize(2);
            assertThat(bucket(branches(result).get(0), "filters").get(0).get("literals"))
                    .isEqualTo(List.of("2026"));
            assertThat(bucket(branches(result).get(1), "filters").get(0).get("literals"))
                    .as("두 번째 갈래가 화면에서 통째로 사라지던 자리")
                    .isEqualTo(List.of("2025"));
        }

        @Test
        @DisplayName("갈래가 셋이어도, 중첩돼 있어도 전부 잎까지 편다")
        void nestedBranchesAreFlattened() {
            Map<String, Object> result = breakdown("SELECT a FROM t WHERE a = '1' "
                    + "UNION ALL SELECT a FROM t WHERE a = '2' "
                    + "UNION ALL SELECT a FROM t WHERE a = '3'");

            assertThat(branches(result)).hasSize(3);
            assertThat(branches(result))
                    .extracting(branch -> bucket(branch, "filters").get(0).get("literals"))
                    .containsExactly(List.of("1"), List.of("2"), List.of("3"));
        }

        @Test
        @DisplayName("갈래가 많아도 전부 실린다 — 열두 달과 합계를 이은 질의의 분해가 통째로 사라지지 않는다")
        void longSetOperationChainCarriesEveryBranch() {
            List<String> selects = new ArrayList<>();
            List<List<String>> values = new ArrayList<>();
            for (int i = 1; i <= 40; i++) {
                selects.add("SELECT a FROM t WHERE a = '" + i + "'");
                values.add(List.of(String.valueOf(i)));
            }
            String chain = String.join(" UNION ALL ", selects);
            String grouped = selects.get(0) + " UNION ALL (" + String.join(" UNION ALL ", selects.subList(1, 40)) + ")";

            for (String sql : List.of(chain, grouped)) {
                Map<String, Object> result = breakdown(sql);

                assertThat(result).isNotNull().containsEntry("partial", true);
                assertThat(branches(result))
                        .extracting(branch -> bucket(branch, "filters").get(0).get("literals"))
                        .containsExactlyElementsOf(values);
                assertThat(combinations(result)).hasSize(39);
                assertThat(coverage(result)).containsEntry("predicates", 40);
            }
        }

        @Test
        @DisplayName("다른 집합 연산이 이어지면 갈래마다 자기를 잇는 연산이 실린다 — 더한 갈래가 뺀 것으로 읽히지 않는다")
        void mixedSetOperationChainCarriesEachCombination() {
            Map<String, Object> result = breakdown("SELECT a FROM t WHERE k = 1 "
                    + "UNION ALL SELECT a FROM u WHERE k = 2 "
                    + "EXCEPT SELECT a FROM v WHERE k = 3");

            assertThat(branches(result)).hasSize(3);
            assertThat(combinations(result))
                    .extracting(c -> c.get("op") + ":" + c.get("all"))
                    .containsExactly("UNION:true", "EXCEPT:false");

            assertThat(combinations(breakdown("SELECT a FROM t UNION SELECT a FROM u UNION ALL SELECT a FROM v")))
                    .extracting(c -> c.get("op") + ":" + c.get("all"))
                    .as("ALL 도 잇기마다 다르다")
                    .containsExactly("UNION:false", "UNION:true");
        }

        @Test
        @DisplayName("안쪽 집합 연산의 정렬·개수 제한은 그때까지 합친 결과에 실린다 — 사라지지 않는다")
        void innerSetOperationRowWindowStaysOnItsCombination() {
            Map<String, Object> result = breakdown("(SELECT a FROM t UNION SELECT a FROM u ORDER BY a LIMIT 5) "
                    + "UNION SELECT a FROM v");

            assertThat(branches(result)).hasSize(3).allSatisfy(b -> assertThat(b.get("limit")).isNull());
            assertThat(combinations(result).get(0)).containsEntry("limit", 5);
            assertThat(bucket(combinations(result).get(0), "order_by")).singleElement()
                    .satisfies(entry -> assertThat(entry).containsEntry("column", "a"));
            assertThat(combinations(result).get(1)).doesNotContainKey("limit");
            assertThat(nested(result, "set_operation")).containsEntry("limit", null);
        }

        @Test
        @DisplayName("괄호로 먼저 묶인 다른 집합 연산은 펴지 않고 원문 갈래 하나로 실린다")
        void rightGroupedSetOperationIsKeptRaw() {
            Map<String, Object> result = breakdown("SELECT a FROM t "
                    + "EXCEPT (SELECT a FROM u WHERE k = 2 UNION SELECT a FROM v)");

            assertThat(branches(result)).hasSize(2);
            assertThat(branches(result).get(1))
                    .containsEntry("raw_sql", "(SELECT a FROM u WHERE k = 2 UNION SELECT a FROM v)");
            assertThat(combinations(result)).singleElement()
                    .satisfies(c -> assertThat(c).containsEntry("op", "EXCEPT"));
            assertThat(result).as("조각 안의 조건은 글자 그대로 보인다").doesNotContainKey("scoped_filters");
            assertThat(nested(result, "coverage")).containsEntry("predicates", 1);

            assertThat(branches(breakdown("SELECT a FROM t UNION ALL (SELECT a FROM u UNION ALL SELECT a FROM v)")))
                    .as("같은 연산이면 묶여 있어도 뜻이 같아 편다")
                    .hasSize(3);
        }

        @Test
        @DisplayName("윈도 프레임이 남는다 — 빠지면 이동합계가 단순합계로 읽힌다")
        void windowFrameSurvives() {
            Map<String, Object> result = breakdown("SELECT d, SUM(amt) OVER ("
                    + "ORDER BY d ROWS BETWEEN 2 PRECEDING AND CURRENT ROW) AS moving FROM t");

            Map<String, Object> window = nested(bucket(result, "metrics").get(1), "window");
            assertThat(window.get("func")).isEqualTo("SUM");
            assertThat(String.valueOf(window.get("frame")))
                    .contains("ROWS BETWEEN").contains("2 PRECEDING").contains("CURRENT ROW");
        }

        @Test
        @DisplayName("프레임 없는 윈도도 윈도인 것이 보인다 — 집계와 구분된다")
        void windowWithoutFrameIsStillMarked() {
            Map<String, Object> result =
                    breakdown("SELECT d, RANK() OVER (ORDER BY amt DESC) AS rnk FROM t");

            Map<String, Object> window = nested(bucket(result, "metrics").get(1), "window");
            assertThat(window.get("func")).isEqualTo("RANK");
            assertThat(window).doesNotContainKey("frame");
        }

        @Test
        @DisplayName("집계의 DISTINCT — 빠지면 가짓수가 행 수로 둔갑한다")
        void aggregateDistinctSurvives() {
            Map<String, Object> distinct =
                    bucket(breakdown("SELECT COUNT(DISTINCT cust_id) AS c FROM t"), "metrics").get(0);
            assertThat(distinct).containsEntry("func", "COUNT").containsEntry("distinct", true);

            Map<String, Object> plain =
                    bucket(breakdown("SELECT COUNT(cust_id) AS c FROM t"), "metrics").get(0);
            assertThat(plain).containsEntry("func", "COUNT").doesNotContainKey("distinct");
        }

        @Test
        @DisplayName("이름 목록에 없는 방언 집계도 DISTINCT 인자를 받으면 함수 이름과 DISTINCT 가 지표에 남는다")
        void distinctSurvivesForAnUnlistedAggregate() {
            Map<String, Object> countBig = bucket(
                    breakdown("SELECT COUNT_BIG(DISTINCT cust_id) AS c FROM t", "tsql"), "metrics").get(0);
            assertThat(countBig).containsEntry("func", "COUNT_BIG").containsEntry("aggregated", true)
                    .containsEntry("distinct", true);

            Map<String, Object> wrapped = bucket(
                    breakdown("SELECT NVL(wm_concat(DISTINCT x), '-') AS s FROM t", "oracle"), "metrics").get(0);
            assertThat(wrapped).containsEntry("distinct", true);
        }

        @Test
        @DisplayName("집계·윈도를 다른 함수나 산술로 감싸도 그 DISTINCT·프레임이 지표에 남는다")
        void distinctAndFrameSurviveAWrappingFunction() {
            Map<String, Object> rounded = bucket(breakdown("SELECT d, ROUND(AVG(x) OVER (ORDER BY d "
                    + "ROWS BETWEEN 6 PRECEDING AND CURRENT ROW), 1) AS ma7 FROM t"), "metrics").get(1);
            assertThat(String.valueOf(nested(rounded, "window").get("frame"))).contains("6 PRECEDING");

            Map<String, Object> coalesced = bucket(
                    breakdown("SELECT COALESCE(SUM(DISTINCT x), 0) AS s FROM t"), "metrics").get(0);
            assertThat(coalesced).containsEntry("distinct", true);
        }

        @Test
        @DisplayName("호출이 둘 이상인 지표의 DISTINCT·프레임은 어느 쪽 것인지 단정하지 않고 식을 원문으로 남긴다")
        void distinctAndFrameOfSeveralCallsStayAsRawExpression() {
            Map<String, Object> result = breakdown("SELECT COUNT(DISTINCT c) * 100.0 / COUNT(*) AS pct FROM t");
            Map<String, Object> ratio = bucket(result, "metrics").get(0);
            assertThat(ratio).containsEntry("name", "pct")
                    .containsEntry("raw_sql", "COUNT(DISTINCT c) * 100.0 / COUNT(*)")
                    .doesNotContainKey("distinct").doesNotContainKey("window");
            assertThat(coverage(result)).containsEntry("raw", 1).containsEntry("rendered", 0);

            Map<String, Object> moving = bucket(breakdown("SELECT d, SUM(x) OVER (ORDER BY d "
                    + "ROWS BETWEEN 6 PRECEDING AND CURRENT ROW) / SUM(y) OVER () AS r FROM t"), "metrics").get(1);
            assertThat(String.valueOf(moving.get("raw_sql"))).contains("ROWS BETWEEN 6 PRECEDING");

            Map<String, Object> passedThrough = bucket(breakdown("SELECT pct FROM ("
                    + "SELECT COUNT(DISTINCT c) * 100.0 / COUNT(*) AS pct FROM t) s"), "metrics").get(0);
            assertThat(passedThrough).containsEntry("raw_sql", "COUNT(DISTINCT c) * 100.0 / COUNT(*)");

            assertThat(bucket(breakdown("SELECT SUM(a) / SUM(b) AS r FROM t"), "metrics").get(0))
                    .as("이름만으로 잃는 DISTINCT·프레임이 없다").doesNotContainKey("raw_sql");
        }

        @Test
        @DisplayName("원문으로 남긴 지표 안 서브쿼리의 조건은 원문 조각에만 선다 — 두 자리에 실리지 않는다")
        void predicateInsideRawMetricHasOnePosition() {
            Map<String, Object> result = breakdown("SELECT COUNT(DISTINCT c) / COUNT(*) "
                    + "+ (SELECT MAX(z) FROM u WHERE k = 1) AS r FROM t");

            assertThat(String.valueOf(bucket(result, "metrics").get(0).get("raw_sql"))).contains("WHERE k = 1");
            assertThat(result).doesNotContainKey("scoped_filters");
            assertThat(coverage(result)).containsEntry("predicates", 1);
        }

        @Test
        @DisplayName("SELECT DISTINCT — 행이 접힌다는 사실이 표에 남는다")
        void selectDistinctSurvives() {
            assertThat(breakdown("SELECT DISTINCT dept FROM t").get("distinct")).isEqualTo(true);
            assertThat(breakdown("SELECT dept FROM t")).doesNotContainKey("distinct");
        }

        @Test
        @DisplayName("안쪽 층의 DISTINCT 집계를 바깥이 이름으로 집어 읽어도 DISTINCT 가 남는다")
        void innerAggregateDistinctSurvivesPassThrough() {
            Map<String, Object> viaSubquery = bucket(breakdown("SELECT region, total FROM ("
                    + "SELECT region, COUNT(DISTINCT cust) AS total FROM t GROUP BY region) s"), "metrics").get(1);
            assertThat(viaSubquery).containsEntry("distinct", true);

            Map<String, Object> viaCte = bucket(breakdown("WITH s AS ("
                    + "SELECT region, COUNT(DISTINCT cust) AS n FROM t GROUP BY region) "
                    + "SELECT region, n AS total FROM s"), "metrics").get(1);
            assertThat(viaCte).containsEntry("distinct", true);

            Map<String, Object> plain = bucket(breakdown("SELECT region, total FROM ("
                    + "SELECT region, COUNT(cust) AS total FROM t GROUP BY region) s"), "metrics").get(1);
            assertThat(plain).doesNotContainKey("distinct");
        }

        @Test
        @DisplayName("안쪽 층의 윈도 프레임을 바깥이 이름으로 집어 읽어도 프레임이 남는다")
        void innerWindowFrameSurvivesPassThrough() {
            Map<String, Object> result = breakdown("WITH s AS (SELECT d, SUM(amt) OVER ("
                    + "ORDER BY d ROWS BETWEEN 2 PRECEDING AND CURRENT ROW) AS moving FROM t) "
                    + "SELECT d, moving FROM (SELECT * FROM s) x");

            Map<String, Object> window = nested(bucket(result, "metrics").get(1), "window");
            assertThat(window.get("func")).isEqualTo("SUM");
            assertThat(String.valueOf(window.get("frame"))).contains("ROWS BETWEEN").contains("2 PRECEDING");
        }

        @Test
        @DisplayName("바깥이 읽는 안쪽 층이 SELECT DISTINCT 면 행이 접힌다는 사실이 남는다")
        void innerSelectDistinctSurvives() {
            assertThat(breakdown("SELECT COUNT(*) AS n FROM (SELECT DISTINCT dept FROM t) s").get("distinct"))
                    .isEqualTo(true);
            assertThat(breakdown("WITH s AS (SELECT DISTINCT dept FROM t) SELECT dept FROM s").get("distinct"))
                    .isEqualTo(true);
            assertThat(breakdown("SELECT COUNT(*) AS n FROM (SELECT dept FROM t) s"))
                    .doesNotContainKey("distinct");
        }

        @Test
        @DisplayName("원문 조각이 된 술어도 짚은 컬럼을 들고 간다 — 라벨을 잃지 않는다")
        void rawPredicateKeepsItsColumns() {
            Map<String, Object> filter = bucket(
                    breakdown("SELECT a FROM t WHERE dt <= TO_DATE(other, 'YYYYMMDD')"),
                    "filters").get(0);

            assertThat(filter).containsKey("raw_sql");
            assertThat(columnsOf(filter)).extracting(ref -> ref.get("column"))
                    .containsExactlyInAnyOrder("dt", "other");
        }
    }

    /**
     * 끌어올리면 뜻이 변하는 조건은 조건 목록에 못 올린다. 그렇다고 <b>버리면</b> 사용자가
     * 확인하려던 조건이 partial 딱지 하나만 남기고 사라진다 — 자리 이름을 달아 따로 싣는다.
     */
    @Nested
    @DisplayName("부분 조건 — 못 올린 것과 버린 것은 다르다")
    class ScopedFilters {

        @Test
        @DisplayName("표본 층(LIMIT)의 조건은 부분 조건이 된다")
        void samplingLayerBecomesScoped() {
            Map<String, Object> result =
                    breakdown("SELECT x FROM (SELECT a AS x FROM t WHERE k = 1 LIMIT 5) s");

            assertThat(columnOps(result)).as("조건 목록에 올리면 거짓말이다").isEmpty();
            assertThat(bucket(result, "scoped_filters")).hasSize(1);
            assertThat(bucket(result, "scoped_filters").get(0))
                    .containsEntry("column", "k").containsEntry("scope", "sampled");
        }

        @Test
        @DisplayName("FETCH FIRST·TOP 으로 뽑는 층도 LIMIT 층과 같이 부분 조건이 된다")
        void fetchAndTopSamplingLayersBecomeScopedLikeLimit() {
            for (Map<String, Object> result : List.of(
                    breakdown("SELECT x FROM (SELECT a AS x FROM t WHERE k = 1 FETCH FIRST 5 ROWS ONLY) s", "oracle"),
                    breakdown("SELECT x FROM (SELECT TOP 5 a AS x FROM t WHERE k = 1) s", "tsql"))) {
                assertThat(columnOps(result)).isEmpty();
                assertThat(bucket(result, "scoped_filters")).hasSize(1);
                assertThat(bucket(result, "scoped_filters").get(0))
                        .containsEntry("column", "k").containsEntry("scope", "sampled");
            }
        }

        @Test
        @DisplayName("outer join 의 nullable 측 조건도 남는다")
        void nullableSideBecomesScoped() {
            Map<String, Object> result = breakdown("SELECT a.x FROM a "
                    + "LEFT JOIN (SELECT y FROM b WHERE q = 'skip') c ON a.x = c.y");

            assertThat(columnOps(result)).doesNotContain("q:EQ");
            assertThat(bucket(result, "scoped_filters").get(0))
                    .containsEntry("column", "q").containsEntry("scope", "nullable");
        }

        @Test
        @DisplayName("안쪽 집합 연산 갈래의 조건도 남는다")
        void innerSetBranchBecomesScoped() {
            Map<String, Object> result = breakdown("SELECT x FROM ("
                    + "SELECT a AS x FROM t WHERE k = 1 UNION ALL SELECT b AS x FROM u) AS un");

            assertThat(bucket(result, "filters")).isEmpty();
            assertThat(bucket(result, "scoped_filters").get(0))
                    .containsEntry("column", "k").containsEntry("scope", "set_branch");
        }

        @Test
        @DisplayName("끌어올린 조건은 부분 조건이 아니다 — 두 자리가 겹치지 않는다")
        void liftedFiltersAreNotDuplicatedAsScoped() {
            Map<String, Object> result = breakdown("SELECT dept, SUM(amt) AS total FROM ("
                    + "  SELECT dept, amt FROM sales WHERE ymd >= '20260501'"
                    + ") AS inner_query GROUP BY dept");

            assertThat(columnOps(result)).containsExactly("ymd:GTE");
            assertThat(result).doesNotContainKey("scoped_filters");
        }

        @Test
        @DisplayName("부분 조건이 있으면 partial 이다 — 표가 전체를 대표하지 않는다")
        void scopedFiltersImplyPartial() {
            Map<String, Object> result =
                    breakdown("SELECT x FROM (SELECT a AS x FROM t WHERE k = 1 LIMIT 5) s");

            assertThat(result.get("partial")).isEqualTo(true);
        }
    }

    /**
     * 다섯 개를 고치는 것과 <b>형태를 막는 것</b>은 다르다. 분해 어휘로 표현 못하는 술어를 만나면
     * 출력에서 없애 온 것이 그 다섯 가지의 공통 형태였고, 아래는 형태가 남아 있던 나머지 자리다.
     * 코퍼스 전수 property 가 같은 성질을 121 건에 건다.
     */
    @Nested
    @DisplayName("회계 — 어느 술어도 자리를 잃지 않는다")
    class Accounting {

        @Test
        @DisplayName("안쪽 HAVING 은 부분 조건으로 남는다 — 조건 목록에 못 올려도 지우지는 않는다")
        void innerHavingIsKept() {
            Map<String, Object> result = breakdown("SELECT x FROM ("
                    + "SELECT a AS x, SUM(b) AS s FROM t GROUP BY a HAVING SUM(b) > 10) AS agg");

            assertThat(bucket(result, "scoped_filters")).hasSize(1);
            assertThat(bucket(result, "scoped_filters").get(0))
                    .containsEntry("clause", "having").containsEntry("scope", "inner");
        }

        @Test
        @DisplayName("집합 연산에서 스윕이 주운 조건은 화면이 그리는 갈래에 실린다")
        void sweptPredicatesLandOnTheBranchTheyBelongTo() {
            Map<String, Object> result = breakdown(
                    "SELECT a FROM t UNION ALL "
                            + "SELECT a, (SELECT MAX(v) FROM u WHERE u.k = 'x') AS peak FROM t");

            assertThat(bucket(result, "scoped_filters")).as("첫 갈래에는 없다").isEmpty();
            assertThat(bucket(branches(result).get(0), "scoped_filters")).isEmpty();
            assertThat(bucket(branches(result).get(1), "scoped_filters")).singleElement()
                    .satisfies(entry -> assertThat(entry)
                            .containsEntry("column", "k").containsEntry("scope", "inner"));
            assertThat(nested(result, "coverage")).containsEntry("scoped", 1);
        }

        @Test
        @DisplayName("첫 갈래에 든 조건은 평평한 버킷과 첫 갈래에 같이 실리고 한 번만 센다")
        void sweptPredicateOfFirstBranchKeepsFlatBucketsEqual() {
            Map<String, Object> result = breakdown(
                    "SELECT a, (SELECT MAX(v) FROM u WHERE u.k = 'x') AS peak FROM t "
                            + "UNION ALL SELECT a, 1 FROM t");

            assertThat(bucket(result, "scoped_filters")).hasSize(1);
            assertThat(bucket(branches(result).get(0), "scoped_filters"))
                    .isEqualTo(bucket(result, "scoped_filters"));
            assertThat(bucket(branches(result).get(1), "scoped_filters")).isEmpty();
            assertThat(nested(result, "coverage")).containsEntry("scoped", 1);
        }

        @Test
        @DisplayName("분석 함수 호출은 입력의 조건까지 원문 조각 하나로 남고 부분 표시가 선다")
        void fitCallIsOneRawEntry() {
            String call = "LOGISTIC_FIT((SELECT * FROM loaded WHERE ym < '2026-04' AND k = 1), y := 'churn', x := ['a', 'b'])";
            Map<String, Object> result = breakdown("SELECT term, estimate FROM " + call + " WHERE term <> 'a'", "duckdb");

            assertThat(columnOps(result)).containsExactly("term:NEQ");
            assertThat(bucket(result, "scoped_filters")).singleElement().satisfies(entry -> {
                assertThat(entry).containsEntry("raw_sql", call).containsEntry("scope", "inner");
                assertThat(columnsOf(entry)).extracting(ref -> ref.get("column")).containsExactly("ym", "k");
            });
            assertThat(result.get("partial")).isEqualTo(true);
            assertThat(coverage(result)).containsEntry("predicates", 3);
        }

        @Test
        @DisplayName("보관 표를 바로 읽는 분석 함수 호출도 부분 표시가 서고, 합친 쿼리에서는 자기 갈래에 실린다")
        void fitCallOverATableNameAndInASetBranch() {
            Map<String, Object> named = breakdown("SELECT * FROM KMEANS_FIT(loaded, x := ['a'], k := 3)", "duckdb");
            assertThat(bucket(named, "scoped_filters")).extracting(entry -> entry.get("raw_sql"))
                    .containsExactly("KMEANS_FIT(loaded, x := ['a'], k := 3)");
            assertThat(named.get("partial")).isEqualTo(true);

            Map<String, Object> combined = breakdown("SELECT term FROM t UNION ALL "
                    + "SELECT term FROM LINEAR_FIT(loaded, y := 'y', x := ['a'])", "duckdb");
            assertThat(bucket(branches(combined).get(0), "scoped_filters")).isEmpty();
            assertThat(bucket(branches(combined).get(1), "scoped_filters")).hasSize(1);
        }

        @Test
        @DisplayName("원문 조각이 된 조건 안의 분석 함수 호출은 두 번 실리지 않는다")
        void fitCallInsideARawPredicateIsNotRepeated() {
            Map<String, Object> result = breakdown("SELECT (SELECT MAX(v) FROM u WHERE v > (SELECT MAX(estimate) "
                    + "FROM LINEAR_FIT((SELECT * FROM loaded WHERE k = 1), y := 'y', x := ['a']))) AS m FROM t", "duckdb");

            assertThat(bucket(result, "scoped_filters")).singleElement()
                    .satisfies(entry -> assertThat((String) entry.get("raw_sql")).startsWith("v > (SELECT"));
        }

        @Test
        @DisplayName("값 계산 안쪽 서브쿼리의 조건도 남는다 — FROM·JOIN 을 타고는 닿지 않는 자리")
        void projectionSubqueryFilterIsKept() {
            Map<String, Object> result = breakdown(
                    "SELECT a, (SELECT MAX(v) FROM u WHERE u.k = 'x') AS peak FROM t");

            assertThat(bucket(result, "scoped_filters")).hasSize(1);
            assertThat(bucket(result, "scoped_filters").get(0))
                    .containsEntry("column", "k").containsEntry("scope", "inner");
        }

        @Test
        @DisplayName("몸통을 고르지 못한 CTE 의 조건도 남는다")
        void unresolvedCteFilterIsKept() {
            Map<String, Object> result = breakdown("WITH c AS ("
                    + "SELECT a FROM t WHERE k = 1 UNION ALL SELECT b AS a FROM u WHERE k = 2) "
                    + "SELECT a FROM c");

            assertThat(bucket(result, "scoped_filters"))
                    .extracting(filter -> filter.get("literals"))
                    .containsExactlyInAnyOrder(List.of("1"), List.of("2"));
        }

        @Test
        @DisplayName("원문 조각 안에 든 조건은 두 번 싣지 않는다 — 조각에 글자 그대로 보인다")
        void predicatesInsideARawFragmentAreNotRepeated() {
            Map<String, Object> result =
                    breakdown("SELECT a FROM t WHERE a IN (SELECT b FROM u WHERE c = 1)");

            assertThat(bucket(result, "filters")).hasSize(1);
            assertThat(String.valueOf(bucket(result, "filters").get(0).get("raw_sql"))).contains("c = 1");
            assertThat(result).doesNotContainKey("scoped_filters");
        }

        @Test
        @DisplayName("정렬·분류 기준의 원문 조각 안에 든 조건도 두 번 싣지 않는다")
        void predicatesInsideARawGroupingOrOrderingKeyAreNotRepeated() {
            Map<String, Object> ordered = breakdown("SELECT k FROM t "
                    + "ORDER BY (SELECT MAX(d) FROM t2 WHERE t2.k = t.k) DESC");

            assertThat(bucket(ordered, "order_by")).singleElement()
                    .satisfies(entry -> assertThat(String.valueOf(entry.get("raw_sql")))
                            .contains("t2.k = t.k"));
            assertThat(ordered).doesNotContainKey("scoped_filters");
            assertThat(nested(ordered, "coverage")).containsEntry("predicates", 1);

            Map<String, Object> grouped = breakdown("SELECT COUNT(*) FROM t "
                    + "GROUP BY (SELECT MAX(d) FROM t2 WHERE t2.k = t.k)");

            assertThat(bucket(grouped, "group_by")).singleElement()
                    .satisfies(entry -> assertThat(String.valueOf(entry.get("raw_sql")))
                            .contains("t2.k = t.k"));
            assertThat(grouped).doesNotContainKey("scoped_filters");
            assertThat(nested(grouped, "coverage")).containsEntry("predicates", 1);
        }

        @Test
        @DisplayName("회계가 산출과 함께 실린다 — 부분 조건이 0 인 질의가 온전한 질의다")
        void coverageIsCarried() {
            Map<String, Object> coverage =
                    nested(breakdown("SELECT a FROM t WHERE k = 1"), "coverage");

            assertThat(coverage.get("rendered")).as("지표 a + 조건 k").isEqualTo(2);
            assertThat(coverage.get("raw")).isEqualTo(0);
            assertThat(coverage.get("scoped")).isEqualTo(0);
            assertThat(coverage.get("predicates")).isEqualTo(1);
        }

        @Test
        @DisplayName("합친 결과의 정렬이 평평한 정렬을 덮으면 첫 갈래 자기 정렬은 갈래에서 센다")
        void firstBranchOwnOrderingIsCountedWhenCombinedOrderingReplacesIt() {
            Map<String, Object> combined = breakdown(
                    "(SELECT id FROM t WHERE region = 'A' ORDER BY amt DESC LIMIT 5) "
                            + "UNION ALL (SELECT id FROM t WHERE region = 'B' ORDER BY amt DESC LIMIT 5) "
                            + "ORDER BY id LIMIT 8");
            Map<String, Object> coverage = nested(combined, "coverage");

            assertThat((int) coverage.get("rendered") + (int) coverage.get("raw"))
                    .as("평평한 id·region·합친 정렬 id + 첫 갈래 정렬 amt + 둘째 갈래 id·region·amt")
                    .isEqualTo(7);

            Map<String, Object> plain = nested(breakdown(
                    "(SELECT id FROM t WHERE region = 'A' ORDER BY amt DESC LIMIT 5) "
                            + "UNION ALL SELECT id FROM t WHERE region = 'B'"), "coverage");
            assertThat((int) plain.get("rendered") + (int) plain.get("raw"))
                    .as("합친 정렬이 없으면 첫 갈래는 평평한 버킷 그대로라 다시 세지 않는다")
                    .isEqualTo(5);
        }
    }

    @Nested
    @DisplayName("소속 테이블 — 한정자(별칭)가 아니라 실제로 읽는 테이블")
    class SourceTable {

        @Test
        @DisplayName("컬럼을 그대로 내보낸 지표는 소속을 싣고, 별칭을 붙였거나 집계한 지표는 싣지 않는다")
        void metricCarriesSourceOnlyWhenPassedThroughUnchanged() {
            Map<String, Object> result = breakdown(
                    "SELECT t1.acno, t1.dt AS day, SUM(t1.amt) AS total FROM acct t1 GROUP BY t1.acno, t1.dt");

            List<Map<String, Object>> metrics = bucket(result, "metrics");
            assertThat(metrics.get(0)).containsEntry("source_table", "acct");
            assertThat(metrics.get(1)).doesNotContainKey("source_table");
            assertThat(metrics.get(2)).doesNotContainKey("source_table");
        }

        @Test
        @DisplayName("파생 테이블이 이름을 바꿔 내보낸 컬럼을 그대로 투영한 지표는 원본 컬럼과 함께 소속을 싣는다")
        void metricThroughRenamingDerivedTableCarriesOriginColumn() {
            Map<String, Object> result = breakdown(
                    "SELECT d.num FROM (SELECT acno AS num FROM acct) d");

            assertThat(bucket(result, "metrics").get(0))
                    .containsEntry("source_table", "acct").containsEntry("source_column", "acno");
        }

        @Test
        @DisplayName("JOIN 별칭을 실테이블로 푼다 — 같은 컬럼명도 테이블마다 따로")
        void joinAliasesResolveToTables() {
            Map<String, Object> result = breakdown("SELECT t1.acno FROM acct t1 "
                    + "JOIN vacct t2 ON t1.cust_id = t2.cust_id "
                    + "WHERE t1.acno = '1' AND NVL(t2.acno, '-') <> '-' ORDER BY t2.acno");

            List<Map<String, Object>> filters = bucket(result, "filters");
            assertThat(filters.get(0)).containsEntry("table", "t1").containsEntry("source_table", "acct");
            assertThat(columnsOf(filters.get(1)).get(0)).containsEntry("source_table", "vacct");
            assertThat(bucket(result, "order_by").get(0)).containsEntry("source_table", "vacct");
        }

        @Test
        @DisplayName("소스가 여럿인데 한정자가 없으면 단정하지 않는다")
        void unqualifiedColumnOverManySourcesStaysUnresolved() {
            Map<String, Object> result = breakdown("SELECT a.x FROM a JOIN b ON a.id = b.id WHERE acno = '1'");

            assertThat(bucket(result, "filters").get(0)).doesNotContainKey("source_table");
        }

        @Test
        @DisplayName("파생 테이블이 이름을 바꿨으면 원본 컬럼까지 따라간다")
        void derivedRenameCarriesSourceColumn() {
            Map<String, Object> result = breakdown("SELECT s.x FROM (SELECT acno AS x FROM acct) s WHERE s.x = '1'");

            assertThat(bucket(result, "filters").get(0))
                    .containsEntry("source_table", "acct").containsEntry("source_column", "acno");
        }

        @Test
        @DisplayName("SELECT 별칭을 부르는 정렬은 결과 컬럼이라 소속을 싣지 않는다")
        void selectAliasOrderHasNoSource() {
            Map<String, Object> result = breakdown("SELECT SUM(amt) AS total FROM t ORDER BY total DESC");

            assertThat(bucket(result, "order_by").get(0))
                    .containsEntry("from_select", true).doesNotContainKey("source_table");
        }
    }

    private static Map<String, Object> entry(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            map.put(String.valueOf(pairs[index]), pairs[index + 1]);
        }
        return map;
    }
}
