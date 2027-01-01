package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.service.eval.ResultComparison;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 비교 전 정규화는 결과의 값 집합을 바꾸지 않고(무손실) 두 결과를 더 다르게 만들지 않는다. 가로로 편 결과를 긴 형태로
 *          펴도 측정값의 multiset 과 키 값의 집합은 그대로이고, 합계행은 SQL 이 선언한 쪽에서만 빠진다.
 *          코드값 표기는 Notation 이 선언되지 않았으면 정규화하지 않는다 — 표기가 다르면 값이 다른 것이다.
 *          (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: SE-I76
 */
class ResultCanonicalizerTest {

    private static final Dialect PG = Dialect.of("postgres");

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }

    @Test
    void unpivot_preservesValueMultisetAndAlignsRowCount() {
        String goldSql = "SELECT dept, "
                + "SUM(CASE WHEN ym = '202501' THEN amt END) AS \"1월\", "
                + "SUM(CASE WHEN ym = '202502' THEN amt END) AS \"2월\" "
                + "FROM sales GROUP BY dept";
        String predSql = "SELECT dept, ym, SUM(amt) FROM sales GROUP BY dept, ym";
        SqlResult gold = result(List.of("dept", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", new BigDecimal("10"), new BigDecimal("20")},
                new Object[]{"B", new BigDecimal("5"), null});
        SqlResult pred = result(List.of("dept", "ym", "sum"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", "202501", new BigDecimal("10")},
                new Object[]{"A", "202502", new BigDecimal("20")},
                new Object[]{"B", "202501", new BigDecimal("5")});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, predSql, PG, gold, pred);

        assertThat(c.notes()).anyMatch(n -> n.contains("unpivoted"));
        assertThat(c.gold().rowCount()).isEqualTo(3);
        assertThat(c.gold().columnCount()).isEqualTo(3);
        // 무손실: 측정값 multiset 과 (dept, ym) 키 집합이 가로 형태가 선언한 것과 같다.
        TreeMap<String, BigDecimal> wide = new TreeMap<>();
        wide.put("A|202501", new BigDecimal("10"));
        wide.put("A|202502", new BigDecimal("20"));
        wide.put("B|202501", new BigDecimal("5"));
        TreeMap<String, BigDecimal> unpivoted = new TreeMap<>();
        for (Object[] row : c.gold().rows()) unpivoted.put(row[0] + "|" + row[1], (BigDecimal) row[2]);
        assertThat(unpivoted).isEqualTo(wide);
        assertThat(c.pred()).isSameAs(pred);
    }

    @Test
    void codeNotation_isNotNormalized_soDistinctCodesStayDistinct() {
        // 구분자를 자리 없이 지우면 이 둘이 한 값("101001")으로 접힌다 — 다른 계정을 집계한 결과가 통과한다.
        SqlResult gold = result(List.of("code", "n"), List.of(ColumnType.VARCHAR, ColumnType.INTEGER),
                new Object[]{"1010-01", 1});
        SqlResult pred = result(List.of("code", "n"), List.of(ColumnType.VARCHAR, ColumnType.INTEGER),
                new Object[]{"10-1001", 1});
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(
                "SELECT code, n FROM t", "SELECT code, n FROM t", PG, gold, pred);
        assertThat(c.gold().rows().get(0)[0]).isEqualTo("1010-01");
        assertThat(c.pred().rows().get(0)[0]).isEqualTo("10-1001");
        assertThat(c.notes()).isEmpty();
    }

    @Test
    void codeNotation_hyphenVsNone_isNotAbsorbedEither() {
        SqlResult gold = result(List.of("code", "n"), List.of(ColumnType.VARCHAR, ColumnType.INTEGER),
                new Object[]{"A-001", 1});
        SqlResult pred = result(List.of("code", "n"), List.of(ColumnType.VARCHAR, ColumnType.INTEGER),
                new Object[]{"A001", 1});
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(
                "SELECT code, n FROM t", "SELECT code, n FROM t", PG, gold, pred);
        assertThat(c.gold().rows().get(0)[0]).isEqualTo("A-001");
        assertThat(c.pred().rows().get(0)[0]).isEqualTo("A001");
        assertThat(c.notes()).isEmpty();
    }

    @Test
    void summaryRows_areDroppedOnlyFromTheSideThatDeclaresThem() {
        String goldSql = "SELECT dept, SUM(amt) FROM t GROUP BY ROLLUP(dept)";
        String predSql = "SELECT dept, SUM(amt) FROM t GROUP BY dept";
        SqlResult gold = result(List.of("dept", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", new BigDecimal("10")},
                new Object[]{null, new BigDecimal("10")});
        SqlResult pred = result(List.of("dept", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", new BigDecimal("10")});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, predSql, PG, gold, pred);

        assertThat(c.gold().rowCount()).isEqualTo(1);
        assertThat(c.pred()).isSameAs(pred);
        assertThat(c.notes()).anyMatch(n -> n.startsWith("gold summary rows dropped"));
        assertThat(c.notes()).noneMatch(n -> n.startsWith("pred summary rows dropped"));
    }

    /** 합계행 표식의 자리는 SQL 투영의 자리다 — 펴서 컬럼이 재배치되어도 뒤쪽 깃발이 다른 컬럼을 가리키지 않는다. */
    @Test
    void summaryFlagAfterPivotColumns_isReadBeforeTheSideIsTurnedLong() {
        String goldSql = "SELECT region, SUM(CASE WHEN q = 'Q1' THEN amt END) AS q1,"
                + " SUM(CASE WHEN q = 'Q2' THEN amt END) AS q2, GROUPING(region) AS g"
                + " FROM t GROUP BY ROLLUP(region)";
        String predSql = "SELECT region, q, SUM(amt) FROM t GROUP BY region, q";
        SqlResult gold = result(List.of("region", "q1", "q2", "g"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL, ColumnType.INTEGER),
                new Object[]{"KR", new BigDecimal("10"), new BigDecimal("20"), 0},
                new Object[]{"JP", new BigDecimal("1"), new BigDecimal("2"), 0},
                new Object[]{null, new BigDecimal("11"), new BigDecimal("22"), 1});
        SqlResult pred = result(List.of("region", "q", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"KR", "Q1", new BigDecimal("10")},
                new Object[]{"KR", "Q2", new BigDecimal("20")},
                new Object[]{"JP", "Q1", new BigDecimal("1")},
                new Object[]{"JP", "Q2", new BigDecimal("2")});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, predSql, PG, gold, pred);

        assertThat(c.notes()).anyMatch(n -> n.startsWith("gold summary rows dropped") && n.endsWith("(1 rows)"));
        assertThat(c.gold().rowCount()).isEqualTo(4);
    }

    @Test
    void rowsThatOnlyLookLikeTotals_areKept() {
        // 지역코드 'ALL' 과 매출 0 인 부서는 정당한 데이터다 — SQL 이 합계행을 선언하지 않았다.
        String sql = "SELECT region, SUM(amt) FROM t GROUP BY region";
        SqlResult gold = result(List.of("region", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"KR", new BigDecimal("10")},
                new Object[]{"ALL", new BigDecimal("7")},
                new Object[]{"JP", new BigDecimal("0")});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(sql, sql, PG, gold, gold);

        assertThat(c.gold()).isSameAs(gold);
        assertThat(c.notes()).isEmpty();
    }

    @Test
    void aResultThatIsOnlyTheTotal_isNotEmptied() {
        String sql = "SELECT dept, SUM(amt) FROM t GROUP BY ROLLUP(dept)";
        SqlResult onlyTotal = result(List.of("dept", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{null, new BigDecimal("10")});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(sql, sql, PG, onlyTotal, onlyTotal);

        assertThat(c.gold()).isSameAs(onlyTotal);
        assertThat(c.notes()).isEmpty();
    }

    @Test
    void unreadableSql_leavesResultsUntouched() {
        SqlResult gold = result(List.of("a"), List.of(ColumnType.INTEGER), new Object[]{1});
        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(
                "SELEC nonsense ((", "also broken", PG, gold, gold);
        assertThat(c.gold()).isSameAs(gold);
        assertThat(c.notes()).isEmpty();
    }

    @Test
    void unpivot_worksWhenThePivotIsBuriedInACte() {
        String goldSql = "WITH p AS (SELECT dept, "
                + "SUM(CASE WHEN ym = '202501' THEN amt END) AS \"1월\", "
                + "SUM(CASE WHEN ym = '202502' THEN amt END) AS \"2월\" "
                + "FROM sales GROUP BY dept) SELECT * FROM p";
        String predSql = "SELECT dept, ym, SUM(amt) FROM sales GROUP BY dept, ym";
        SqlResult gold = result(List.of("dept", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", new BigDecimal("10"), new BigDecimal("20")});
        SqlResult pred = result(List.of("dept", "ym", "sum"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", "202501", new BigDecimal("10")},
                new Object[]{"A", "202502", new BigDecimal("20")});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, predSql, PG, gold, pred);

        assertThat(c.gold().rows()).hasSize(2);
        assertThat(c.gold().columnCount()).isEqualTo(3);
        assertThat(c.notes()).anyMatch(n -> n.startsWith("gold unpivoted by ym"));
    }

    /** 방언이 직접 준 `PIVOT` 절도 `CASE WHEN` 피벗과 같은 긴 형태로 펴진다 — 끝에서 두 컬럼이다. */
    @Test
    void nativePivotClause_isUnpivotedLikeTheCaseForm() {
        String goldSql = "SELECT * FROM 전표 PIVOT (SUM(금액) FOR 월 IN ('1' AS \"1월\", '2' AS \"2월\"))";
        String predSql = "SELECT 계정과목, 월, SUM(금액) AS 금액 FROM 전표 GROUP BY 계정과목, 월";
        SqlResult gold = result(List.of("계정과목", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"매출", new BigDecimal("100"), new BigDecimal("120")});
        SqlResult pred = result(List.of("계정과목", "월", "금액"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"매출", "1", new BigDecimal("100")},
                new Object[]{"매출", "2", new BigDecimal("120")});

        SqlEvalResult ev = ResultComparison.compare(goldSql, predSql, "oracle", gold, pred,
                EvalOptions.builder().build(), (t, c) -> java.util.Optional.empty());

        assertThat(ev.isPass()).isTrue();
        assertThat(ev.getNormalizations()).anyMatch(n -> n.contains("unpivoted"));
    }

    /**
     * incident 2026-09-23 (PoC 케이스 6·7): gold 가 피벗 조건을 리터럴 대신 CTE 상수에서 끌어와
     * 피벗으로 읽히지 않고, 리터럴로 쓴 pred 만 펴져 50행 vs 50행이 50 vs 150 이 되어 Undecidable.
     * 펴서 행 수 차이가 커지면 되돌리고, 두 가로 결과를 그대로 비교해 PASS 다.
     */
    @Test
    void oneSidedUnpivot_isRevertedWhenItWidensTheRowGap() {
        String goldSql = "WITH prm AS (SELECT '202501' AS ym_from, '202502' AS ym_to) "
                + "SELECT s.dept, "
                + "SUM(CASE WHEN s.ym = p.ym_from THEN s.amt ELSE 0 END) AS \"1월\", "
                + "SUM(CASE WHEN s.ym = p.ym_to THEN s.amt ELSE 0 END) AS \"2월\" "
                + "FROM sales s CROSS JOIN prm p GROUP BY s.dept";
        String predSql = "SELECT dept, "
                + "SUM(CASE WHEN ym = '202501' THEN amt ELSE 0 END) AS \"1월\", "
                + "SUM(CASE WHEN ym = '202502' THEN amt ELSE 0 END) AS \"2월\" "
                + "FROM sales GROUP BY dept";
        // 전제: gold 는 피벗으로 읽히지 않는다 — 읽히게 되면 이 테스트는 다른 경로(양쪽 가로)를 지난다.
        assertThat(PivotShape.detect(goldSql, PG)).isEmpty();
        assertThat(PivotShape.detect(predSql, PG)).isPresent();

        SqlResult gold = result(List.of("dept", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", new BigDecimal("10"), new BigDecimal("20")},
                new Object[]{"B", new BigDecimal("5"), new BigDecimal("7")});
        SqlResult pred = result(List.of("dept", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", new BigDecimal("10"), new BigDecimal("20")},
                new Object[]{"B", new BigDecimal("5"), new BigDecimal("7")});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, predSql, PG, gold, pred);

        assertThat(c.pred()).isSameAs(pred);
        assertThat(c.gold()).isSameAs(gold);
        assertThat(c.keyedRows()).isFalse();
        assertThat(c.notes()).anyMatch(n -> n.startsWith("pred unpivoted by ym") && n.contains("reverted"));

        SqlEvalResult ev = ResultComparison.compare(goldSql, predSql, "postgres", gold, pred,
                EvalOptions.builder().build(), (t, col) -> java.util.Optional.empty());
        assertThat(ev.isPass()).isTrue();
    }

    /** 되돌림은 맞는 세로 답을 건드리지 않는다 — 한쪽만 진짜 가로면 펴서 행 수가 맞아진다. */
    @Test
    void genuineOneSidedPivot_isStillUnpivoted() {
        String goldSql = "SELECT dept, "
                + "SUM(CASE WHEN ym = '202501' THEN amt END) AS \"1월\", "
                + "SUM(CASE WHEN ym = '202502' THEN amt END) AS \"2월\" "
                + "FROM sales GROUP BY dept";
        String predSql = "SELECT dept, ym, SUM(amt) FROM sales GROUP BY dept, ym";
        SqlResult gold = result(List.of("dept", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", new BigDecimal("10"), new BigDecimal("20")},
                new Object[]{"B", new BigDecimal("5"), new BigDecimal("7")});
        SqlResult pred = result(List.of("dept", "ym", "sum"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", "202501", new BigDecimal("10")},
                new Object[]{"A", "202502", new BigDecimal("20")},
                new Object[]{"B", "202501", new BigDecimal("5")},
                new Object[]{"B", "202502", new BigDecimal("7")});

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, predSql, PG, gold, pred);

        assertThat(c.gold().rowCount()).isEqualTo(4);
        assertThat(c.keyedRows()).isTrue();
        assertThat(c.notes()).noneMatch(n -> n.contains("reverted"));
    }
}
