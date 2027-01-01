package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 가로로 편 투영의 인식은 피벗식이 어느 블록에 있느냐에 좌우되지 않는다. 바깥이
 *          조건·조인·집계·중복제거 없이 컬럼만 고르면 벗기고 안쪽 투영을 읽으며, 결과 열의 자리 대응은
 *          바깥이 고른 순서를 따른다. 벗길 수 없는 바깥은 벗기지 않는다(그때는 인식하지 않는다).
 *          (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: SE-I76
 */
class PivotShapeTest {

    private static final Dialect PG = Dialect.of("postgres");

    /** 계정과목 + 1~3월 피벗 — 투영 4개, 피벗 자리 1·2·3. */
    private static final String PIVOT = "SELECT 계정과목, "
            + "SUM(CASE WHEN 월 = '1' THEN 금액 END) AS \"1월\", "
            + "SUM(CASE WHEN 월 = '2' THEN 금액 END) AS \"2월\", "
            + "SUM(CASE WHEN 월 = '3' THEN 금액 END) AS \"3월\" "
            + "FROM 전표 GROUP BY 계정과목";

    private static PivotShape.Shape detect(String sql) {
        Optional<PivotShape.Shape> shape = PivotShape.detect(sql, PG);
        assertThat(shape).as("인식되어야 한다: %s", sql).isPresent();
        return shape.get();
    }

    private static void assertSameAsPlain(String sql) {
        PivotShape.Shape shape = detect(sql);
        assertThat(shape.dimColumn()).isEqualTo("월");
        assertThat(shape.projectionCount()).isEqualTo(4);
        assertThat(shape.pivotColumnIndexes()).containsExactly(1, 2, 3);
        assertThat(shape.groups()).hasSize(1);
        assertThat(shape.groups().get(0).dimValues()).containsExactly("1", "2", "3");
    }

    @Test
    void plainPivot_isDetected() {
        assertSameAsPlain(PIVOT);
    }

    @Test
    void cteAsSource_pivotStaysOutside_isDetected() {
        assertSameAsPlain("WITH t AS (SELECT * FROM 전표) " + PIVOT.replace("FROM 전표", "FROM t"));
    }

    @Test
    void derivedTableAsSource_pivotStaysOutside_isDetected() {
        assertSameAsPlain(PIVOT.replace("FROM 전표", "FROM (SELECT * FROM 전표 WHERE 연도 = 2024) t"));
    }

    @Test
    void pivotInsideCte_outerStar_isReadThrough() {
        assertSameAsPlain("WITH p AS (" + PIVOT + ") SELECT * FROM p");
    }

    @Test
    void pivotInsideCte_outerNamesColumns_isReadThrough() {
        assertSameAsPlain("WITH p AS (" + PIVOT + ") SELECT 계정과목, \"1월\", \"2월\", \"3월\" FROM p");
    }

    @Test
    void pivotInsideSubquery_isReadThrough() {
        assertSameAsPlain("SELECT * FROM (" + PIVOT + ") p");
    }

    @Test
    void pivotInsideCte_outerOrdersAndDropsColumns_indexesFollowOuterOrder() {
        PivotShape.Shape shape = detect(
                "WITH p AS (" + PIVOT + ") SELECT \"3월\", \"1월\", 계정과목 FROM p ORDER BY 계정과목");
        assertThat(shape.projectionCount()).isEqualTo(3);
        assertThat(shape.pivotColumnIndexes()).containsExactly(0, 1);
        assertThat(shape.groups().get(0).dimValues()).containsExactly("3", "1");
    }

    @Test
    void pivotInsideNestedCtes_isReadThrough() {
        assertSameAsPlain("WITH p AS (" + PIVOT + "), q AS (SELECT * FROM p) SELECT * FROM q");
    }

    @Test
    void outerAliasesInnerColumns_isReadThrough() {
        PivotShape.Shape shape = detect(
                "WITH p AS (" + PIVOT + ") SELECT 계정과목 AS 과목, \"1월\" AS m1, \"2월\" AS m2 FROM p");
        assertThat(shape.projectionCount()).isEqualTo(3);
        assertThat(shape.pivotColumnIndexes()).containsExactly(1, 2);
    }

    @Test
    void outerFilters_isNotReadThrough() {
        assertThat(PivotShape.detect("WITH p AS (" + PIVOT + ") SELECT * FROM p WHERE 계정과목 = '매출'", PG))
                .isEmpty();
    }

    @Test
    void outerReaggregates_isNotReadThrough() {
        assertThat(PivotShape.detect(
                "WITH p AS (" + PIVOT + ") SELECT 계정과목, SUM(\"1월\") FROM p GROUP BY 계정과목", PG))
                .isEmpty();
    }

    @Test
    void outerJoinsTwoBlocks_isNotReadThrough() {
        assertThat(PivotShape.detect("WITH p AS (" + PIVOT + ") "
                + "SELECT p.* FROM p JOIN 계정 c ON c.계정과목 = p.계정과목", PG)).isEmpty();
    }

    @Test
    void outerDeduplicates_isNotReadThrough() {
        assertThat(PivotShape.detect("WITH p AS (" + PIVOT + ") SELECT DISTINCT * FROM p", PG)).isEmpty();
    }

    @Test
    void outerReadsAnUnknownName_isNotReadThrough() {
        assertThat(PivotShape.detect("WITH p AS (" + PIVOT + ") SELECT 계정과목, \"4월\" FROM p", PG)).isEmpty();
    }

    @Test
    void longForm_isNotAPivot() {
        assertThat(PivotShape.detect("WITH t AS (SELECT * FROM 전표) "
                + "SELECT 계정과목, 월, SUM(금액) FROM t GROUP BY 계정과목, 월", PG)).isEmpty();
    }

    @Test
    void recursiveCte_isNotReadThrough() {
        assertThat(PivotShape.detect("WITH RECURSIVE p AS (" + PIVOT + ") SELECT * FROM p", PG)).isEmpty();
    }

    @Test
    void unparseableSql_isEmpty() {
        assertThat(PivotShape.detect("NOT SQL AT ALL ((", PG)).isEmpty();
        assertThat(PivotShape.detect("", PG)).isEmpty();
    }

    @Test
    void measureGroupsKeepSameDimValuesThroughCte() {
        String twoMeasures = "SELECT 계정과목, "
                + "SUM(CASE WHEN 월 = '1' THEN 금액 END) AS s1, "
                + "SUM(CASE WHEN 월 = '2' THEN 금액 END) AS s2, "
                + "COUNT(CASE WHEN 월 = '1' THEN 금액 END) AS c1, "
                + "COUNT(CASE WHEN 월 = '2' THEN 금액 END) AS c2 "
                + "FROM 전표 GROUP BY 계정과목";
        PivotShape.Shape shape = detect("WITH p AS (" + twoMeasures + ") SELECT * FROM p");
        assertThat(shape.groups()).hasSize(2);
        for (PivotShape.MeasureGroup g : shape.groups()) {
            assertThat(g.dimValues()).isEqualTo(List.of("1", "2"));
        }
        assertThat(shape.pivotColumnIndexes()).containsExactly(1, 2, 3, 4);
    }

    /** CASE 형과 같은 모양을 FILTER 절로 쓴 것. */
    private static final String FILTERED = "SELECT 계정과목, "
            + "SUM(금액) FILTER (WHERE 월 = '1') AS \"1월\", "
            + "SUM(금액) FILTER (WHERE 월 = '2') AS \"2월\", "
            + "SUM(금액) FILTER (WHERE 월 = '3') AS \"3월\" "
            + "FROM 전표 GROUP BY 계정과목";

    @Test
    void filterSyntax_isTheSameShapeAsCase() {
        assertSameAsPlain(FILTERED);
        assertThat(PivotShape.detect(FILTERED, PG).orElseThrow().groups().get(0).measureKey())
                .isEqualTo(PivotShape.detect(PIVOT, PG).orElseThrow().groups().get(0).measureKey());
    }

    @Test
    void filterSyntaxInsideCte_isReadThrough() {
        assertSameAsPlain("WITH p AS (" + FILTERED + ") SELECT * FROM p");
    }

    @Test
    void filterAndCaseMixed_formOneGroup() {
        PivotShape.Shape shape = detect("SELECT 계정과목, "
                + "SUM(CASE WHEN 월 = '1' THEN 금액 END) AS \"1월\", "
                + "SUM(금액) FILTER (WHERE 월 = '2') AS \"2월\" "
                + "FROM 전표 GROUP BY 계정과목");
        assertThat(shape.groups()).hasSize(1);
        assertThat(shape.groups().get(0).dimValues()).containsExactly("1", "2");
    }

    @Test
    void filterOnCountStar_isAPivot() {
        PivotShape.Shape shape = detect("SELECT 계정과목, "
                + "COUNT(*) FILTER (WHERE 월 = '1') AS c1, "
                + "COUNT(*) FILTER (WHERE 월 = '2') AS c2 "
                + "FROM 전표 GROUP BY 계정과목");
        assertThat(shape.groups()).hasSize(1);
        assertThat(shape.groups().get(0).aggKind()).isEqualTo("COUNT");
        assertThat(shape.pivotColumnIndexes()).containsExactly(1, 2);
    }

    @Test
    void filterConditionIsNotColumnEqualsLiteral_isNotAPivot() {
        assertThat(PivotShape.detect("SELECT 계정과목, "
                + "SUM(금액) FILTER (WHERE 월 >= '1') AS a, "
                + "SUM(금액) FILTER (WHERE 월 >= '2') AS b "
                + "FROM 전표 GROUP BY 계정과목", PG)).isEmpty();
    }

    @Test
    void filterOnTwoDifferentDimensions_isNotAPivot() {
        assertThat(PivotShape.detect("SELECT 계정과목, "
                + "SUM(금액) FILTER (WHERE 월 = '1') AS a, "
                + "SUM(금액) FILTER (WHERE 분기 = '1') AS b "
                + "FROM 전표 GROUP BY 계정과목", PG)).isEmpty();
    }

    /**
     * 걸러낸 자리의 값이 집계에 참여하면 펴는 것이 무손실이 아니다. `ELSE NULL` 은 어느 집계에서도
     * 빠지지만 `ELSE 0` 은 합에서만 빠진다 — COUNT 는 0 을 세고, MIN·MAX 는 후보에 넣고, AVG 는
     * 분모에 넣는다. (VLDB 2004 §3.3 의 F(S) = F(S ∪ {x}) 조건.)
     */
    @Test
    void elseZeroIsReadAsAPivotOnlyForSum() {
        for (String agg : List.of("SUM", "AVG", "COUNT", "MIN", "MAX")) {
            String sql = "SELECT 계정과목, "
                    + agg + "(CASE WHEN 월 = '1' THEN 금액 ELSE 0 END) AS a, "
                    + agg + "(CASE WHEN 월 = '2' THEN 금액 ELSE 0 END) AS b "
                    + "FROM 전표 GROUP BY 계정과목";

            assertThat(PivotShape.detect(sql, PG))
                    .as("%s(... ELSE 0)", agg)
                    .matches(s -> s.isPresent() == agg.equals("SUM"));
        }
    }

    /** ELSE 가 없거나 NULL 이면 다섯 집계 전부 읽는다 — 좁힌 것은 0 뿐이다. */
    @Test
    void elseNullIsReadAsAPivotForEveryAggregate() {
        for (String agg : List.of("SUM", "AVG", "COUNT", "MIN", "MAX")) {
            for (String tail : List.of("", " ELSE NULL")) {
                String sql = "SELECT 계정과목, "
                        + agg + "(CASE WHEN 월 = '1' THEN 금액" + tail + " END) AS a, "
                        + agg + "(CASE WHEN 월 = '2' THEN 금액" + tail + " END) AS b "
                        + "FROM 전표 GROUP BY 계정과목";

                assertThat(PivotShape.detect(sql, PG)).as("%s(...%s)", agg, tail).isPresent();
            }
        }
    }

    /**
     * 현장에서 흔한 관용구 — 쓰는 사람은 "조건 맞는 행 세기" 를 의도하지만 실제로는 전체를 센다.
     * 피벗으로 읽으면 그 오해를 정규화가 사실로 만들어 준다.
     */
    @Test
    void countOfCaseWithElseZero_isNotAPivot() {
        String sql = "SELECT 계정과목, "
                + "COUNT(CASE WHEN 월 = '1' THEN 1 ELSE 0 END) AS a, "
                + "COUNT(CASE WHEN 월 = '2' THEN 1 ELSE 0 END) AS b "
                + "FROM 전표 GROUP BY 계정과목";

        assertThat(PivotShape.detect(sql, PG)).isEmpty();
    }

    /**
     * 방언이 직접 주는 `PIVOT` 절. 세 값이 절에 그대로 적혀 있어 `CASE WHEN` 을 역공학할 것이 없는데,
     * 가장 명시적인 이 표기만 못 읽던 자리다. 편 컬럼은 결과 끝에 붙으므로 자리는 실제 폭에서 정한다.
     */
    @Test
    void theNativePivotClauseIsReadAsTheSamePivot() {
        String sql = "SELECT * FROM 전표 PIVOT (SUM(금액) FOR 월 IN ('1', '2'))";

        PivotShape.Shape shape = PivotShape.detect(sql, PG).orElseThrow();

        assertThat(shape.dimColumn()).isEqualTo("월");
        assertThat(shape.groups()).singleElement()
                .satisfies(g -> {
                    assertThat(g.aggKind()).isEqualTo("SUM");
                    assertThat(g.dimValues()).containsExactly("1", "2");
                });
        // 폭 3(계정과목 + 편 컬럼 둘)이면 편 컬럼은 1·2 번 자리다.
        assertThat(shape.boundTo(3).pivotColumnIndexes()).containsExactly(1, 2);
    }

    /** 파생 테이블·CTE 위의 `PIVOT` 절도 같은 피벗이다 — 그 블록을 그대로 읽는 자리로 벗기면 선언이 사라진다. */
    @Test
    void theNativePivotClauseOverADerivedTableOrCte_isReadToo() {
        for (String sql : List.of(
                "SELECT * FROM (SELECT 계정과목, 월, 금액 FROM 전표) PIVOT (SUM(금액) FOR 월 IN ('1', '2'))",
                "WITH t AS (SELECT 계정과목, 월, 금액 FROM 전표) SELECT * FROM t PIVOT (SUM(금액) FOR 월 IN ('1', '2'))")) {
            PivotShape.Shape shape = PivotShape.detect(sql, PG).orElseThrow(() -> new AssertionError(sql));

            assertThat(shape.dimColumn()).isEqualTo("월");
            assertThat(shape.groups().get(0).dimValues()).containsExactly("1", "2");
        }
    }

    /** 출력 컬럼 이름을 정하는 별칭 형태가 실무형이다 — 값은 그대로 차원 값으로 읽는다. */
    @Test
    void theNativePivotClauseWithColumnAliases() {
        String sql = "SELECT * FROM 전표 PIVOT (SUM(금액) FOR 월 IN ('1' AS 일월, '2' AS 이월))";

        PivotShape.Shape shape = PivotShape.detect(sql, PG).orElseThrow();

        assertThat(shape.groups().get(0).dimValues()).containsExactly("1", "2");
    }

    /** UNPIVOT 은 이미 긴 형태다 — 펼 것이 없다. */
    @Test
    void theUnpivotClauseIsNotAPivotToUndo() {
        assertThat(PivotShape.detect("SELECT * FROM 월별 UNPIVOT (금액 FOR 월 IN (m1, m2))", PG))
                .isEmpty();
    }

    /** 바깥이 컬럼을 골라 오면 편 컬럼이 어디로 갔는지 SQL 만 보고는 모른다. */
    @Test
    void aPivotClauseUnderAProjectingOuterSelect_isNotRead() {
        assertThat(PivotShape.detect(
                "SELECT 계정과목 FROM 전표 PIVOT (SUM(금액) FOR 월 IN ('1', '2'))", PG)).isEmpty();
    }

    /** 편 컬럼만 남으면 행을 가를 식별 컬럼이 없다 — 자리를 못 정한다. */
    @Test
    void aWidthWithNoIdentifyingColumns_cannotBeBound() {
        PivotShape.Shape shape = PivotShape.detect(
                "SELECT * FROM 전표 PIVOT (SUM(금액) FOR 월 IN ('1', '2'))", PG).orElseThrow();

        assertThat(shape.boundTo(2)).isNull();
    }

    /** COUNT(DISTINCT CASE WHEN dim = 'v' THEN x END) — 조건 안의 서로 다른 x 를 세는 것이라 같은 피벗이다. */
    @Test
    void distinctInsideTheAggregate_isReadAsThePivotToo() {
        PivotShape.Shape shape = detect("SELECT 계정과목, "
                + "COUNT(DISTINCT CASE WHEN 월 = '1' THEN 고객 END) AS \"1월\", "
                + "COUNT(DISTINCT CASE WHEN 월 = '2' THEN 고객 END) AS \"2월\" "
                + "FROM 전표 GROUP BY 계정과목");
        assertThat(shape.dimColumn()).isEqualTo("월");
        assertThat(shape.pivotColumnIndexes()).containsExactly(1, 2);
        assertThat(shape.groups().get(0).aggKind()).isEqualTo("COUNT");
        // ELSE 0 은 COUNT 에서 걸러낸 자리와 같지 않다 — DISTINCT 가 있어도 마찬가지다.
        assertThat(PivotShape.detect("SELECT 계정과목, "
                + "COUNT(DISTINCT CASE WHEN 월 = '1' THEN 고객 ELSE 0 END), "
                + "COUNT(DISTINCT CASE WHEN 월 = '2' THEN 고객 ELSE 0 END) FROM 전표 GROUP BY 계정과목", PG)).isEmpty();
    }

    /** 건수와 고유 건수는 다른 측정값이다 — 두 표기 어느 쪽으로 써도 묶음이 둘이다. */
    @Test
    void countAndCountDistinctOfOneColumn_areTwoMeasures() {
        for (String sql : List.of(
                "SELECT 계정과목, "
                        + "COUNT(CASE WHEN 월 = '1' THEN 고객 END), COUNT(CASE WHEN 월 = '2' THEN 고객 END), "
                        + "COUNT(DISTINCT CASE WHEN 월 = '1' THEN 고객 END), "
                        + "COUNT(DISTINCT CASE WHEN 월 = '2' THEN 고객 END) FROM 전표 GROUP BY 계정과목",
                "SELECT 계정과목, "
                        + "COUNT(고객) FILTER (WHERE 월 = '1'), COUNT(고객) FILTER (WHERE 월 = '2'), "
                        + "COUNT(DISTINCT 고객) FILTER (WHERE 월 = '1'), "
                        + "COUNT(DISTINCT 고객) FILTER (WHERE 월 = '2') FROM 전표 GROUP BY 계정과목")) {
            PivotShape.Shape shape = detect(sql);
            assertThat(shape.groups()).extracting(PivotShape.MeasureGroup::columnIndexes)
                    .containsExactly(List.of(1, 2), List.of(3, 4));
            assertThat(shape.groups()).extracting(PivotShape.MeasureGroup::measureLabel).doesNotHaveDuplicates();
        }
    }

    @Test
    void distinctInFilterAndCaseMixed_formOneGroup() {
        PivotShape.Shape shape = detect("SELECT 계정과목, "
                + "COUNT(DISTINCT CASE WHEN 월 = '1' THEN 고객 END) AS \"1월\", "
                + "COUNT(DISTINCT 고객) FILTER (WHERE 월 = '2') AS \"2월\" "
                + "FROM 전표 GROUP BY 계정과목");
        assertThat(shape.groups()).singleElement()
                .satisfies(g -> assertThat(g.dimValues()).containsExactly("1", "2"));
    }
}
