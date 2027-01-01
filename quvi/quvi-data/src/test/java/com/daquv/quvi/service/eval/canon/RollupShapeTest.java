package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 합계행은 데이터를 보고 찾는 것이 아니라 SQL 이 선언한 것을 읽는다. 묶음절의
 *          ROLLUP·CUBE·GROUPING SETS, GROUPING() 깃발, 키 자리를 덮은 리터럴, 같은 행을 읽는 묶음 없는
 *          UNION 가지의 상수가 그 선언이고, 선언이 없으면 아무 행도 합계행이 아니다 — 라벨처럼 생긴 값이나 0 인 값을
 *          합계행으로 보면 정당한 행이 비교에서 통째로 빠져 거짓 통과가 난다.
 *          (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: SE-I76
 */
class RollupShapeTest {

    private static final Dialect PG = Dialect.of("postgres");

    private static final Object[] DETAIL = {"영업", new BigDecimal("100")};
    private static final Object[] NULL_KEY = {null, new BigDecimal("150")};
    private static final Object[] LABELLED = {"합계", new BigDecimal("150")};

    private static RollupShape.Shape shape(String sql) {
        Optional<RollupShape.Shape> s = RollupShape.detect(sql, PG);
        assertThat(s).as("선언을 읽어야 한다: %s", sql).isPresent();
        return s.get();
    }

    private static void assertNoDeclaration(String sql) {
        assertThat(RollupShape.detect(sql, PG)).as("선언이 없다: %s", sql).isEmpty();
    }

    @Test
    void rollup_marksTheNullKeyRow() {
        RollupShape.Shape s = shape("SELECT 부서, SUM(금액) FROM 전표 GROUP BY ROLLUP(부서)");
        assertThat(s.declaration()).contains("ROLLUP");
        assertThat(s.isSummary(NULL_KEY)).isTrue();
        assertThat(s.isSummary(DETAIL)).isFalse();
    }

    @Test
    void cube_marksEveryRolledAxis() {
        RollupShape.Shape s = shape("SELECT a, b, SUM(x) FROM t GROUP BY CUBE(a, b)");
        assertThat(s.isSummary(new Object[]{"p", null, new BigDecimal("1")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, "q", new BigDecimal("1")})).isTrue();
        assertThat(s.isSummary(new Object[]{"p", "q", new BigDecimal("1")})).isFalse();
    }

    @Test
    void groupingSets_readsKeysOutOfEachSet() {
        RollupShape.Shape s = shape("SELECT a, b, SUM(x) FROM t GROUP BY GROUPING SETS ((a, b), (a), ())");
        assertThat(s.isSummary(new Object[]{null, null, new BigDecimal("9")})).isTrue();
        assertThat(s.isSummary(new Object[]{"p", "q", new BigDecimal("1")})).isFalse();
    }

    // -- 합계행은 선언이 내는 묶음 단계의 NULL 모양만이다 ---------------------------

    @Test
    void rollup_keepsADataRowWhoseNullKeyPatternNoLevelProduces() {
        // ROLLUP 은 오른쪽 키부터 걷는다 — 팀을 두고 부서만 걷은 행은 선언이 만들 수 없다.
        RollupShape.Shape s = shape("SELECT 부서, 팀, SUM(금액) FROM 전표 GROUP BY ROLLUP(부서, 팀)");
        assertThat(s.isSummary(new Object[]{"영업", null, new BigDecimal("100")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, null, new BigDecimal("190")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, "1팀", new BigDecimal("40")})).isFalse();
    }

    @Test
    void groupingSets_keepsANullOnAKeyNoSetOmits() {
        RollupShape.Shape s = shape("SELECT a, b, SUM(x) FROM t GROUP BY GROUPING SETS ((a, b), (a))");
        assertThat(s.isSummary(new Object[]{"p", null, new BigDecimal("3")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, "q", new BigDecimal("1")})).isFalse();
    }

    @Test
    void plainKeyBesideRollup_isNeverRolledUp() {
        RollupShape.Shape s = shape("SELECT a, b, SUM(x) FROM t GROUP BY a, ROLLUP(b)");
        assertThat(s.isSummary(new Object[]{"p", null, new BigDecimal("3")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, "q", new BigDecimal("1")})).isFalse();
    }

    @Test
    void withRollupSuffix_rollsUpFromTheRight() {
        RollupShape.Shape s = shape("SELECT a, b, SUM(x) FROM t GROUP BY a, b WITH ROLLUP");
        assertThat(s.isSummary(new Object[]{"p", null, new BigDecimal("3")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, null, new BigDecimal("9")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, "q", new BigDecimal("1")})).isFalse();
    }

    @Test
    void groupingFlag_isReadFromTheProjection() {
        RollupShape.Shape s = shape(
                "SELECT 부서, GROUPING(부서) AS g, SUM(금액) FROM 전표 GROUP BY ROLLUP(부서)");
        assertThat(s.declaration()).contains("GROUPING()");
        assertThat(s.isSummary(new Object[]{null, 1, new BigDecimal("150")})).isTrue();
        assertThat(s.isSummary(new Object[]{"영업", 0, new BigDecimal("100")})).isFalse();
    }

    @Test
    void groupingFlag_keepsANullKeyRowThatIsInTheData() {
        RollupShape.Shape s = shape(
                "SELECT 부서, GROUPING(부서) AS g, SUM(금액) FROM 전표 GROUP BY ROLLUP(부서)");
        assertThat(s.isSummary(new Object[]{null, 0, new BigDecimal("40")})).isFalse();
        assertThat(s.isSummary(new Object[]{null, 1, new BigDecimal("190")})).isTrue();
    }

    @Test
    void groupingFlag_onOneKey_stillDropsSubtotalRowsFoldedOnTheUnflaggedKey() {
        RollupShape.Shape s = shape(
                "SELECT 부서, 팀, GROUPING(부서) AS g, SUM(금액) FROM 전표 GROUP BY ROLLUP(부서, 팀)");
        assertThat(s.isSummary(new Object[]{"영업", null, 0, new BigDecimal("100")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, null, 1, new BigDecimal("190")})).isTrue();
        assertThat(s.isSummary(new Object[]{null, "1팀", 0, new BigDecimal("40")})).isFalse();
        assertThat(s.isSummary(new Object[]{"영업", "1팀", 0, new BigDecimal("60")})).isFalse();
    }

    @Test
    void coalesceLabel_isReadAsTheMarker() {
        RollupShape.Shape s = shape(
                "SELECT COALESCE(부서, '합계') AS 부서, SUM(금액) FROM 전표 GROUP BY ROLLUP(부서)");
        assertThat(s.isSummary(LABELLED)).isTrue();
        assertThat(s.isSummary(DETAIL)).isFalse();
    }

    @Test
    void caseOnGroupingLabel_isReadAsTheMarker() {
        RollupShape.Shape s = shape("SELECT CASE WHEN GROUPING(부서) = 1 THEN '총계' ELSE 부서 END AS 부서, "
                + "SUM(금액) FROM 전표 GROUP BY ROLLUP(부서)");
        assertThat(s.isSummary(new Object[]{"총계", new BigDecimal("150")})).isTrue();
        assertThat(s.isSummary(DETAIL)).isFalse();
    }

    @Test
    void unionBranchWithConstantKey_isReadAsTheMarker() {
        RollupShape.Shape s = shape("SELECT 부서, SUM(금액) FROM 전표 GROUP BY 부서 "
                + "UNION ALL SELECT '합계', SUM(금액) FROM 전표");
        assertThat(s.declaration()).contains("UNION");
        assertThat(s.isSummary(LABELLED)).isTrue();
        assertThat(s.isSummary(DETAIL)).isFalse();
    }

    @Test
    void unionBranchWithSeveralConstantKeys_marksOnlyTheRowMatchingAllOfThem() {
        RollupShape.Shape s = shape("SELECT 지역, 부서, SUM(금액) FROM 전표 GROUP BY 지역, 부서 "
                + "UNION ALL SELECT '서울', '소계', SUM(금액) FROM 전표 WHERE 지역 = '서울'");
        assertThat(s.isSummary(new Object[]{"서울", "소계", new BigDecimal("150")})).isTrue();
        assertThat(s.isSummary(new Object[]{"서울", "영업", new BigDecimal("100")})).isFalse();
        assertThat(s.isSummary(new Object[]{"부산", "소계", new BigDecimal("30")})).isFalse();
    }

    @Test
    void unionBranchWithNullOrNumberBesideTheLabel_keepsTheDetailRowsOfThatLabel() {
        for (String blank : new String[]{"NULL", "CAST(NULL AS VARCHAR(10))"}) {
            RollupShape.Shape s = shape("SELECT 지역, 부서, SUM(금액) FROM 전표 GROUP BY 지역, 부서 "
                    + "UNION ALL SELECT '서울', " + blank + ", SUM(금액) FROM 전표 WHERE 지역 = '서울'");
            assertThat(s.isSummary(new Object[]{"서울", null, new BigDecimal("150")})).isTrue();
            assertThat(s.isSummary(new Object[]{"서울", "영업", new BigDecimal("100")})).isFalse();
        }
        RollupShape.Shape s = shape("SELECT 지역, 순번, SUM(금액) FROM 전표 GROUP BY 지역, 순번 "
                + "UNION ALL SELECT '서울', 99, SUM(금액) FROM 전표 WHERE 지역 = '서울'");
        assertThat(s.isSummary(new Object[]{"서울", new BigDecimal("99.0"), new BigDecimal("150")})).isTrue();
        assertThat(s.isSummary(new Object[]{"서울", 1, new BigDecimal("100")})).isFalse();
    }

    @Test
    void unionBranchWithEmptyStringKey_isNullInOracle() {
        RollupShape.Shape s = RollupShape.detect("SELECT 지역, 부서, SUM(금액) FROM 전표 GROUP BY 지역, 부서 "
                + "UNION ALL SELECT '합계', '', SUM(금액) FROM 전표", Dialect.of("oracle")).orElseThrow();
        assertThat(s.isSummary(new Object[]{"합계", null, new BigDecimal("150")})).isTrue();
        assertThat(s.isSummary(new Object[]{"서울", null, new BigDecimal("100")})).isFalse();
    }

    @Test
    void unionConstantSharedByBothBranches_isNotAMarker() {
        RollupShape.Shape s = shape("SELECT '2024-01' AS 월, 부서, SUM(금액) FROM 전표 GROUP BY 부서 "
                + "UNION ALL SELECT '2024-01', '합계', SUM(금액) FROM 전표");
        assertThat(s.isSummary(new Object[]{"2024-01", "합계", new BigDecimal("150")})).isTrue();
        assertThat(s.isSummary(new Object[]{"2024-01", "영업", new BigDecimal("100")})).isFalse();

        assertNoDeclaration("SELECT '2024-01' AS 월, SUM(금액) FROM 전표 GROUP BY 부서 "
                + "UNION ALL SELECT '2024-01', SUM(금액) FROM 전표");
    }

    @Test
    void unionBranchReadingOtherRows_isNotATotal() {
        String grouped = "SELECT 지역, SUM(금액) FROM 국내 WHERE 연도 = 2025 GROUP BY 지역 UNION ALL ";
        for (String branch : new String[]{
                "SELECT '해외', SUM(금액) FROM 해외 WHERE 연도 = 2025",
                "SELECT '해외', SUM(금액) FROM 타사.국내 WHERE 연도 = 2025",
                "SELECT '합계', SUM(금액) FROM 국내",
                "SELECT '합계', SUM(금액) FROM 국내 WHERE 연도 = 2024",
                "SELECT '온라인', SUM(금액) FROM 국내 WHERE 연도 = 2025 AND 채널 = '온라인'",
                "SELECT '합계', SUM(금액) FROM 국내 JOIN 채널 ON 국내.채널 = 채널.코드 WHERE 연도 = 2025",
                "SELECT '합계', 150"}) {
            assertNoDeclaration(grouped + branch);
        }
        assertNoDeclaration("SELECT '해외', SUM(금액) FROM 해외 UNION ALL SELECT 지역, SUM(금액) FROM 국내 GROUP BY 지역");
    }

    @Test
    void unionBranchReadingTheSameRowsInAnotherSpelling_isStillATotal() {
        Object[] total = {"합계", new BigDecimal("150")};
        assertThat(shape("SELECT a.부서, SUM(a.금액) FROM 전표 a JOIN 부서 b ON a.부서 = b.코드 "
                + "WHERE a.연도 = 2025 AND b.사용 = 'Y' GROUP BY a.부서 "
                + "UNION ALL SELECT '합계', SUM(x.금액) FROM 전표 x JOIN 부서 y ON x.부서 = y.코드 "
                + "WHERE (y.사용 = 'Y') AND x.연도 = 2025").isSummary(total)).isTrue();
        assertThat(shape("SELECT 부서, SUM(금액) FROM (SELECT * FROM 전표 t) a GROUP BY 부서 "
                + "UNION ALL SELECT '합계', SUM(금액) FROM (SELECT * FROM 전표) b").isSummary(total)).isTrue();
        assertThat(shape("WITH b AS (SELECT * FROM 전표) SELECT 부서, SUM(금액) FROM b GROUP BY 부서 "
                + "UNION ALL SELECT '합계', SUM(금액) FROM b").isSummary(total)).isTrue();
    }

    @Test
    void declarationInsideACte_isReadThrough() {
        RollupShape.Shape s = shape("WITH r AS (SELECT 부서, SUM(금액) AS 금액 FROM 전표 "
                + "GROUP BY ROLLUP(부서)) SELECT * FROM r");
        assertThat(s.isSummary(NULL_KEY)).isTrue();
        assertThat(s.isSummary(DETAIL)).isFalse();
    }

    // -- 선언이 없으면 아무것도 읽지 않는다 ------------------------------------

    @Test
    void plainGroupBy_declaresNothing() {
        assertNoDeclaration("SELECT 부서, SUM(금액) FROM 전표 GROUP BY 부서");
    }

    @Test
    void aLabelLookingValueIsNotADeclaration() {
        // 지역코드 'ALL' 이나 부서명 '계' 는 정당한 데이터다 — 옛 라벨 목록이 이걸 합계행으로 찍었다.
        assertNoDeclaration("SELECT 지역, SUM(금액) FROM 전표 GROUP BY 지역");
    }

    @Test
    void aZeroRowIsNotADeclaration() {
        assertNoDeclaration("SELECT 부서, SUM(금액) FROM 전표 WHERE 연도 = 2025 GROUP BY 부서");
    }

    @Test
    void unionOfTwoGroupedBranches_declaresNothing() {
        assertNoDeclaration("SELECT 부서, SUM(금액) FROM 전표 GROUP BY 부서 "
                + "UNION ALL SELECT 부서, SUM(금액) FROM 전표_과거 GROUP BY 부서");
    }

    @Test
    void unparseableOrEmptySql_declaresNothing() {
        assertNoDeclaration("NOT SQL AT ALL ((");
        assertNoDeclaration("");
    }

    @Test
    void coalesceOnANonRolledColumn_declaresNothing() {
        // 걷히는 축이 아닌 컬럼의 NULL 대체는 합계행과 무관하다.
        assertNoDeclaration("SELECT COALESCE(비고, '없음') AS 비고, SUM(금액) FROM 전표 GROUP BY 비고");
    }

    /**
     * MySQL·MariaDB·구 T-SQL 표기. 걷히는 축이 `Rollup` node 안이 아니라 `GROUP BY` 쪽에 남으므로,
     * node 안만 읽으면 걷히는 키가 0 개가 되어 합계행을 못 뺀다.
     */
    @Test
    void withRollupSuffix_declaresTheGroupKeysAsRolledUp() {
        String sql = "SELECT 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서 WITH ROLLUP";

        RollupShape.Shape shape = RollupShape.detect(sql, PG).orElseThrow();

        assertThat(shape.isSummary(new Object[]{null, new BigDecimal("150")})).isTrue();
        assertThat(shape.isSummary(new Object[]{"영업", new BigDecimal("100")})).isFalse();
    }

    /** 표준형과 같은 것을 선언한다 — 표기만 다르다. */
    @Test
    void withRollupSuffixAndStandardRollup_agree() {
        Object[] total = {null, new BigDecimal("150")};

        assertThat(RollupShape.detect(
                "SELECT 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서 WITH ROLLUP", PG)
                .orElseThrow().isSummary(total)).isTrue();
        assertThat(RollupShape.detect(
                "SELECT 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY ROLLUP(부서)", PG)
                .orElseThrow().isSummary(total)).isTrue();
    }
}
