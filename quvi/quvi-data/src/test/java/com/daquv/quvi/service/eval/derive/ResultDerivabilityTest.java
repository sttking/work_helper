package com.daquv.quvi.service.eval.derive;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.UndecidableReason;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.service.eval.ResultComparison;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 행 수가 다르다는 것만으로 FAIL 로 끝내지 않는다. roll-up 해서 값이 맞아도 통과가 아니라
 *          Grain이고, roll-up 이 성립하지 않는 결과는 실패가 아니라 Undecidable다. roll-up 가능성은
 *          화이트리스트라 열거되지 않은 형태는 전부 Undecidable로 간다.
 *          incident (2026-09 PoC 관측): 조인으로 부풀려진 결과·집계 후 필터가 걸린 결과를 roll-up 해 통과시키면
 *          거짓 통과가 난다 — 그 두 형태는 roll-up 대상이 아니다.
 *          invariant — roll-up 의 전제인 "같은 기반 행 집합" 은 구조로 확인한다: CTE·파생 테이블은 이름이 아니라
 *          본문이 같아야 하고, 집계가 CTE 안에 있고 바깥이 읽기만 하면 안쪽을 읽으며, 가산성은 CTE 를 되짚어
 *          물리 컬럼으로 조회한다. 양쪽 투영을 맞추는 키는 식의 모양이라 별칭 한정자가 한글이든 인용됐든
 *          똑같이 접히고, 문자열 리터럴 안의 공백·대소문자는 접히지 않는다.
 *          property: 같은 입력을 여러 번 평가하면 같은 판정이 나온다(결정론).
 *          (CLAUDE.md `Testing > Test purpose` — invariant · incident · property)
 *
 * Rule: SE-I77, SE-I78
 */
class ResultDerivabilityTest {

    private static final String FINE_SQL =
            "SELECT acct_code, acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_code, acct_no";
    private static final String COARSE_SQL =
            "SELECT acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_no";

    private static final ResultDerivability.AdditivityLookup ADDITIVE = (t, c) -> Optional.of(ColumnAdditivity.ADDITIVE);
    private static final ResultDerivability.AdditivityLookup UNDECLARED = (t, c) -> Optional.empty();

    private static SqlResult fine() {
        return result(List.of("acct_code", "acct_no", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{"A", 1, new BigDecimal("10")},
                new Object[]{"B", 1, new BigDecimal("5")},
                new Object[]{"A", 2, new BigDecimal("7")});
    }

    private static SqlResult coarse(String amt1) {
        return result(List.of("acct_no", "amt"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal(amt1)},
                new Object[]{2, new BigDecimal("7")});
    }

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }

    private static SqlEvalResult compare(String goldSql, String predSql, SqlResult gold, SqlResult pred,
                                         ResultDerivability.AdditivityLookup lookup) {
        return ResultComparison.compare(goldSql, predSql, "postgres", gold, pred,
                EvalOptions.builder().build(), lookup);
    }

    @Test
    void regroupedMatch_isGrainMismatchNotPass() {
        SqlEvalResult ev = compare(FINE_SQL, COARSE_SQL, fine(), coarse("15"), ADDITIVE);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(ev.isPass()).isFalse();
        assertThat(ev.getVerdictDetail()).isEqualTo(Verdict.GrainDirection.PRED_COARSER.name());

        // 반대 방향도 같은 판정, 방향만 다르다.
        SqlEvalResult flipped = compare(COARSE_SQL, FINE_SQL, coarse("15"), fine(), ADDITIVE);
        assertThat(flipped.getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(flipped.getVerdictDetail()).isEqualTo(Verdict.GrainDirection.PRED_FINER.name());
    }

    @Test
    void regroupedMismatch_isFail() {
        SqlEvalResult ev = compare(FINE_SQL, COARSE_SQL, fine(), coarse("16"), ADDITIVE);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(ev.getReason()).contains("roll-up 후에도 불일치");
    }

    @Test
    void undeclaredAdditivity_isUndecidableNotFail() {
        SqlEvalResult ev = compare(FINE_SQL, COARSE_SQL, fine(), coarse("15"), UNDECLARED);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(ev.isPass()).isFalse();
        assertThat(ev.getVerdictDetail()).contains("가산성 미선언: ledger.amount");
        // 조회기가 아예 없어도(단위 테스트·미배선) 같은 결론이다.
        assertThat(compare(FINE_SQL, COARSE_SQL, fine(), coarse("15"), null).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    @Test
    void nonAdditiveAndSemiAdditiveOverTime_areUndecidable() {
        ResultDerivability.AdditivityLookup non = (t, c) -> Optional.of(ColumnAdditivity.NON_ADDITIVE);
        assertThat(compare(FINE_SQL, COARSE_SQL, fine(), coarse("15"), non).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);

        // 반가산 값(잔액)은 시간 축을 빼고 roll-up 하면 Undecidable, 시간이 아닌 축을 빼면 roll-up 한다.
        ResultDerivability.AdditivityLookup semi = (t, c) -> Optional.of(ColumnAdditivity.SEMI_ADDITIVE);
        String byMonth = "SELECT acct_no, ym, SUM(balance) AS bal FROM acct GROUP BY acct_no, ym";
        String byAcct = "SELECT acct_no, SUM(balance) AS bal FROM acct GROUP BY acct_no";
        SqlResult f = result(List.of("acct_no", "ym", "bal"),
                List.of(ColumnType.INTEGER, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{1, "202501", new BigDecimal("10")}, new Object[]{1, "202502", new BigDecimal("5")});
        SqlResult c = result(List.of("acct_no", "bal"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("15")});
        assertThat(compare(byMonth, byAcct, f, c, semi).getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(compare(FINE_SQL, COARSE_SQL, fine(), coarse("15"), semi).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);
    }

    @Test
    void unknownAggregateShape_isUndecidable() {
        String fineSql = "SELECT acct_code, acct_no, STDDEV(amount) AS s FROM ledger GROUP BY acct_code, acct_no";
        String coarseSql = "SELECT acct_no, STDDEV(amount) AS s FROM ledger GROUP BY acct_no";
        SqlEvalResult ev = compare(fineSql, coarseSql, fine(), coarse("15"), ADDITIVE);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(ev.getVerdictDetail()).contains("화이트리스트 밖");

        String distinctSql = "SELECT acct_no, COUNT(DISTINCT acct_code) AS n FROM ledger GROUP BY acct_no";
        String distinctFine = "SELECT acct_code, acct_no, COUNT(DISTINCT acct_code) AS n FROM ledger GROUP BY acct_code, acct_no";
        assertThat(compare(distinctFine, distinctSql, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    @Test
    void joinFanOutAndPostAggregateFilter_areNotRegrouped() {
        // 세밀한 쪽에만 조인이 있다 — 부풀려진 행을 다시 합하면 중복 계산이 통과할 수 있다.
        String joined = "SELECT l.acct_code, l.acct_no, SUM(l.amount) AS amt FROM ledger l "
                + "JOIN acct a ON a.acct_no = l.acct_no WHERE l.yr = 2025 GROUP BY l.acct_code, l.acct_no";
        SqlEvalResult ev = compare(joined, COARSE_SQL, fine(), coarse("15"), ADDITIVE);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(ev.isPass()).isFalse();

        String having = FINE_SQL + " HAVING SUM(amount) > 0";
        assertThat(compare(having, COARSE_SQL, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);

        // 필터가 다르면 같은 기반 행 집합을 분할한 것이 아니다.
        String otherWhere = "SELECT acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2024 GROUP BY acct_no";
        assertThat(compare(FINE_SQL, otherWhere, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    @Test
    void rowLimitAfterAggregation_isUndecidableOnEitherSide() {
        SqlResult topOne = result(List.of("acct_no", "amt"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("15")});
        String cteAgg = "WITH agg AS (" + COARSE_SQL + ") SELECT acct_no, amt FROM agg ORDER BY amt DESC LIMIT 1";
        String innerLimit = "SELECT * FROM (" + COARSE_SQL + " ORDER BY amt DESC LIMIT 1) t";
        for (String limited : List.of(COARSE_SQL + " ORDER BY amt DESC LIMIT 1",
                COARSE_SQL + " ORDER BY amt DESC FETCH FIRST 1 ROWS ONLY",
                COARSE_SQL + " ORDER BY amt OFFSET 1",
                "(" + COARSE_SQL + ") ORDER BY amt DESC LIMIT 1", cteAgg, innerLimit)) {
            SqlEvalResult ev = compare(limited, FINE_SQL, topOne, fine(), ADDITIVE);
            assertThat(ev.getVerdict()).as(limited).isEqualTo(Verdict.UNDECIDABLE);
            assertThat(ev.getVerdictDetail()).as(limited).isEqualTo("[SHAPE] gold 에 행 수 제한이 있음(결과 행이 잘림)");
        }

        String top = COARSE_SQL.replace("SELECT ", "SELECT TOP 1 ") + " ORDER BY amt DESC";
        assertThat(ResultComparison.compare(top, FINE_SQL, "tsql", topOne, fine(), EvalOptions.builder().build(), ADDITIVE)
                .getVerdictDetail()).isEqualTo("[SHAPE] gold 에 행 수 제한이 있음(결과 행이 잘림)");
        String qualify = COARSE_SQL + " QUALIFY ROW_NUMBER() OVER (ORDER BY SUM(amount) DESC) = 1";
        assertThat(ResultComparison.compare(qualify, FINE_SQL, "snowflake", topOne, fine(), EvalOptions.builder().build(), ADDITIVE)
                .getVerdictDetail()).isEqualTo("[SHAPE] gold 에 행 수 제한이 있음(결과 행이 잘림)");

        // 세밀한 쪽이 잘렸으면 일부 행만 합하게 된다 — 집계든 원래 행이든 같다.
        assertThat(compare(COARSE_SQL, FINE_SQL + " LIMIT 3", coarse("15"), fine(), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
        assertThat(compare(COARSE_SQL, "SELECT acct_code, acct_no, amount FROM ledger WHERE yr = 2025 LIMIT 3",
                coarse("15"), fine(), ADDITIVE).getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
    }

    @Test
    void rowLimitWithoutAggregationOnEitherSide_staysFail() {
        SqlResult one = result(List.of("acct_no", "amt"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("10")});
        assertThat(compare("SELECT acct_no, amount FROM ledger LIMIT 1",
                "SELECT acct_code, acct_no, amount FROM ledger LIMIT 3", one, fine(), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.FAIL);
    }

    @Test
    void joinsDifferingInUsingNaturalOrCross_areNotTheSameBaseRowSet() {
        // incident: JOIN 식별에 ON 만 실려 USING·NATURAL·CROSS 가 다 같은 JOIN 으로 읽히던 때 — 다른 행 집합이 Grain 으로 통과했다.
        String fineBase = "SELECT l.acct_code, l.acct_no, SUM(l.amount) AS amt FROM ledger l %s WHERE l.yr = 2025 "
                + "GROUP BY l.acct_code, l.acct_no";
        String coarseBase = "SELECT l.acct_no, SUM(l.amount) AS amt FROM ledger l %s WHERE l.yr = 2025 GROUP BY l.acct_no";

        // 같은 JOIN 은 철자(INNER·USING 열 순서·대소문자)가 달라도 같은 행 집합이다.
        assertThat(compare(fineBase.formatted("JOIN acct a USING (acct_no, yr)"),
                coarseBase.formatted("INNER JOIN acct a USING (yr, acct_no)"), fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(compare(fineBase.formatted("JOIN acct a ON a.acct_no = l.acct_no"),
                coarseBase.formatted("INNER JOIN acct a ON a.acct_no = l.acct_no"), fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        String[] others = {"JOIN acct a USING (yr)", "NATURAL JOIN acct a", "CROSS JOIN acct a", "LEFT JOIN acct a USING (acct_no)"};
        for (String other : others) {
            SqlEvalResult ev = compare(fineBase.formatted("JOIN acct a USING (acct_no)"), coarseBase.formatted(other),
                    fine(), coarse("15"), ADDITIVE);
            assertThat(ev.getVerdict()).as(other).isEqualTo(Verdict.UNDECIDABLE);
            assertThat(ev.getVerdictDetail()).as(other).contains("JOIN 이 다름");
        }
    }

    @Test
    void rowCountDifferenceWithSameKeys_staysFail() {
        // 키가 같은데 행 수가 다르면 묶음 단위의 문제가 아니다 — roll-up 이 끼어들지 않는다.
        SqlResult fewer = result(List.of("acct_code", "acct_no", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{"A", 1, new BigDecimal("10")});
        SqlEvalResult ev = compare(FINE_SQL, FINE_SQL, fine(), fewer, ADDITIVE);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(ev.getCategory()).isEqualTo(SqlEvalResult.Category.ROW_COUNT);

        // 같은 키에 집계 후 필터·중복 제거가 붙어도 roll-up 이 막힌 것이 아니라 답이 다른 것이다 — 어느 쪽에 붙든.
        String having = FINE_SQL + " HAVING SUM(amount) > 9";
        assertThat(compare(FINE_SQL, having, fine(), fewer, ADDITIVE).getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(compare(having, FINE_SQL, fewer, fine(), ADDITIVE).getVerdict()).isEqualTo(Verdict.FAIL);

        String limited = FINE_SQL + " ORDER BY amt DESC LIMIT 1";
        assertThat(compare(FINE_SQL, limited, fine(), fewer, ADDITIVE).getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(compare(limited, FINE_SQL, fewer, fine(), ADDITIVE).getVerdict()).isEqualTo(Verdict.FAIL);

        String rows = "SELECT acct_code, acct_no FROM ledger WHERE yr = 2025";
        String distinct = "SELECT DISTINCT acct_code, acct_no FROM ledger WHERE yr = 2025";
        SqlResult keyRows = result(List.of("acct_code", "acct_no"), List.of(ColumnType.VARCHAR, ColumnType.INTEGER),
                new Object[]{"A", 1}, new Object[]{"A", 1}, new Object[]{"B", 1});
        SqlResult distinctRows = result(List.of("acct_code", "acct_no"), List.of(ColumnType.VARCHAR, ColumnType.INTEGER),
                new Object[]{"A", 1}, new Object[]{"B", 1});
        assertThat(compare(distinct, rows, distinctRows, keyRows, ADDITIVE).getVerdict()).isEqualTo(Verdict.FAIL);
    }

    @Test
    void ratioOfSums_isRecomputedOnlyWhenNumeratorAndDenominatorAreCarried() {
        String fineSql = "SELECT acct_code, acct_no, SUM(a) AS sa, SUM(b) AS sb FROM t GROUP BY acct_code, acct_no";
        String coarseSql = "SELECT acct_no, SUM(a) / SUM(b) AS r FROM t GROUP BY acct_no";
        SqlResult f = result(List.of("acct_code", "acct_no", "sa", "sb"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", 1, new BigDecimal("1"), new BigDecimal("4")},
                new Object[]{"B", 1, new BigDecimal("1"), new BigDecimal("4")});
        SqlResult c = result(List.of("acct_no", "r"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("0.25")});
        assertThat(compare(fineSql, coarseSql, f, c, ADDITIVE).getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);

        String withoutDenominator = "SELECT acct_code, acct_no, SUM(a) AS sa FROM t GROUP BY acct_code, acct_no";
        SqlResult f2 = result(List.of("acct_code", "acct_no", "sa"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{"A", 1, new BigDecimal("1")}, new Object[]{"B", 1, new BigDecimal("1")});
        assertThat(compare(withoutDenominator, coarseSql, f2, c, ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    /** 정수 나눗셈은 비율이 아니다 — 비율로 다시 계산하면 버려진 소수가 살아나 맞는 값이 불일치로 갈린다. */
    @Test
    void integerDivisionOfSums_isNotRecomputedAsARatio() {
        String fineSql = "SELECT acct_code, acct_no, SUM(a) AS sa, SUM(b) AS sb FROM t GROUP BY acct_code, acct_no";
        String coarseSql = "SELECT acct_no, SUM(a) DIV SUM(b) AS r FROM t GROUP BY acct_no";
        SqlResult f = result(List.of("acct_code", "acct_no", "sa", "sb"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", 1, new BigDecimal("3"), new BigDecimal("2")},
                new Object[]{"B", 1, new BigDecimal("4"), new BigDecimal("2")});
        SqlResult c = result(List.of("acct_no", "r"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("1")});

        assertThat(ResultComparison.compare(fineSql, coarseSql, "mysql", f, c, EvalOptions.builder().build(), ADDITIVE)
                .getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
    }

    /** 리터럴 배수는 어디에 쓰든 떼어 낸다 — 왼쪽부터 묶여 분자에 붙은 `SUM(a) * 100 / SUM(b)` 도 비율 전체에 붙은 것과 같다. */
    @Test
    void ratioOfSums_literalMultiplierIsStrippedWhereverItIsWritten() {
        String fineSql = "SELECT acct_code, acct_no, SUM(a) AS sa, SUM(b) AS sb FROM t GROUP BY acct_code, acct_no";
        SqlResult f = result(List.of("acct_code", "acct_no", "sa", "sb"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", 1, new BigDecimal("1"), new BigDecimal("4")},
                new Object[]{"B", 1, new BigDecimal("1"), new BigDecimal("4")});
        SqlResult c = result(List.of("acct_no", "r"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("25")});
        SqlResult wrong = result(List.of("acct_no", "r"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("30")});
        for (String ratio : List.of("SUM(a) / SUM(b) * 100", "100 * (SUM(a) / SUM(b))",
                "SUM(a) * 100 / SUM(b)", "100 * SUM(a) / SUM(b)")) {
            String coarseSql = "SELECT acct_no, " + ratio + " AS r FROM t GROUP BY acct_no";
            assertThat(compare(fineSql, coarseSql, f, c, ADDITIVE).getVerdict()).as(ratio)
                    .isEqualTo(Verdict.GRAIN_MISMATCH);
            assertThat(compare(fineSql, coarseSql, f, wrong, ADDITIVE).getVerdict()).as(ratio)
                    .isEqualTo(Verdict.FAIL);
        }
    }

    // -- CTE·서브쿼리 — 같은 기반 행 집합인지를 본문의 구조로 확인한다 -------------------------

    /** 물리 (ledger, amount) 에만 가산성이 선언돼 있다 — CTE 이름으로 조회하면 미선언으로 떨어진다. */
    private static final ResultDerivability.AdditivityLookup LEDGER_AMOUNT_ONLY = (t, c) ->
            "ledger".equalsIgnoreCase(t) && "amount".equalsIgnoreCase(c)
                    ? Optional.of(ColumnAdditivity.ADDITIVE) : Optional.empty();

    private static final String BASE_CTE = "WITH base AS (SELECT acct_code, acct_no, amount FROM ledger WHERE yr = 2025) ";

    @Test
    void sameCteBody_outerGrainDiffers_isRegroupedThroughCte() {
        String fineSql = BASE_CTE + "SELECT acct_code, acct_no, SUM(amount) AS amt FROM base GROUP BY acct_code, acct_no";
        String coarseSql = BASE_CTE + "SELECT acct_no, SUM(amount) AS amt FROM base GROUP BY acct_no";
        SqlEvalResult ev = compare(fineSql, coarseSql, fine(), coarse("15"), LEDGER_AMOUNT_ONLY);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(ev.getVerdictDetail()).isEqualTo(Verdict.GrainDirection.PRED_COARSER.name());

        // CTE 이름이 달라도 본문이 같으면 같은 기반 행 집합이다.
        String renamed = "WITH b AS (SELECT acct_code, acct_no, amount FROM ledger WHERE yr = 2025) "
                + "SELECT acct_no, SUM(amount) AS amt FROM b GROUP BY acct_no";
        assertThat(compare(fineSql, renamed, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        // 가산성은 CTE 를 되짚어 물리 컬럼으로 조회한다 — 미선언이면 그 물리 좌표로 이유가 남는다.
        SqlEvalResult undeclared = compare(fineSql, coarseSql, fine(), coarse("15"), UNDECLARED);
        assertThat(undeclared.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(undeclared.getVerdictDetail()).contains("가산성 미선언: ledger.amount");
    }

    /** 끝 CTE 의 글이 같아도 그것이 읽는 앞선 CTE 의 본문이 다르면 다른 기반 행 집합이다 — 이름만 같은 CTE 는 같지 않다. */
    @Test
    void chainedCte_earlierBodyDiffers_isAnotherBaseRowSet() {
        String tail = "step AS (SELECT acct_code, acct_no, amount FROM base) ";
        String fineSql = BASE_CTE + ", " + tail
                + "SELECT acct_code, acct_no, SUM(amount) AS amt FROM step GROUP BY acct_code, acct_no";
        String otherYear = "WITH base AS (SELECT acct_code, acct_no, amount FROM ledger WHERE yr = 2024), " + tail
                + "SELECT acct_no, SUM(amount) AS amt FROM step GROUP BY acct_no";
        assertThat(compare(fineSql, otherYear, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);

        // 앞선 CTE 의 이름이 달라도 본문이 같으면 같은 집합이다.
        String renamedEarlier = "WITH b AS (SELECT acct_code, acct_no, amount FROM ledger WHERE yr = 2025), "
                + "step AS (SELECT acct_code, acct_no, amount FROM b) "
                + "SELECT acct_no, SUM(amount) AS amt FROM step GROUP BY acct_no";
        assertThat(compare(fineSql, renamedEarlier, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);
    }

    /** 같은 이름이라도 다른 schema 의 테이블이거나 대소문자만 다른 인용 이름이면 다른 기반 행 집합이다 — 묶어 올리지 않는다. */
    @Test
    void sameNameInAnotherSchemaOrQuotedCase_isAnotherBaseRowSet() {
        String otherSchema = "SELECT acct_no, SUM(amount) AS amt FROM archive.ledger WHERE yr = 2025 GROUP BY acct_no";
        String fineInMain = "SELECT acct_code, acct_no, SUM(amount) AS amt FROM main.ledger WHERE yr = 2025 "
                + "GROUP BY acct_code, acct_no";
        assertThat(compare(fineInMain, otherSchema, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);

        String quotedUpper = "SELECT acct_no, SUM(amount) AS amt FROM \"LEDGER\" WHERE yr = 2025 GROUP BY acct_no";
        assertThat(compare(FINE_SQL, quotedUpper, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);

        // 인용하지 않은 이름은 방언의 방향으로 접혀 같다 — 대소문자만 다른 맨 이름은 같은 테이블이다.
        String unquotedUpper = "SELECT acct_no, SUM(amount) AS amt FROM LEDGER WHERE yr = 2025 GROUP BY acct_no";
        assertThat(compare(FINE_SQL, unquotedUpper, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);
    }

    /** name resolution 이 Semantic Layer 이름으로 쓴 pred 에만 접두를 끼운다 — 한정자는 양쪽이 모두 적은 자리만 견준다. */
    @Test
    void qualifierWrittenOnOneSideOnly_isSameTable() {
        String resolvedPred = "SELECT acct_no, SUM(amount) AS amt FROM mydb.main.ledger WHERE yr = 2025 GROUP BY acct_no";
        assertThat(compare(FINE_SQL, resolvedPred, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        String schemaOnly = "SELECT acct_code, acct_no, SUM(amount) AS amt FROM main.ledger WHERE yr = 2025 "
                + "GROUP BY acct_code, acct_no";
        assertThat(compare(schemaOnly, resolvedPred, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        String otherSchema = "SELECT acct_code, acct_no, SUM(amount) AS amt FROM archive.ledger WHERE yr = 2025 "
                + "GROUP BY acct_code, acct_no";
        assertThat(compare(otherSchema, resolvedPred, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    /**
     * CTE·파생 테이블 본문도 바깥 테이블·WHERE 와 같은 "같은 모양" 으로 견준다 — 컬럼 한정자·별칭·인용하지 않은 대소문자,
     * 한쪽에만 적힌 테이블 한정자는 접고, 문자열 리터럴·인용 이름·양쪽이 모두 적은 다른 schema 는 접지 않는다.
     */
    @Test
    void cteBody_isComparedByShapeNotText() {
        String fineSql = "WITH base AS (SELECT acct_code, acct_no, amount FROM ledger WHERE gbn = 'A') "
                + "SELECT acct_code, acct_no, SUM(amount) AS amt FROM base GROUP BY acct_code, acct_no";
        String resolvedPred = "WITH b AS (SELECT L.ACCT_CODE, l.acct_no, l.amount FROM mydb.main.LEDGER l "
                + "WHERE l.gbn = 'A') SELECT acct_no, SUM(amount) AS amt FROM b GROUP BY acct_no";
        assertThat(compare(fineSql, resolvedPred, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        String derived = "SELECT acct_no, SUM(amount) AS amt FROM (SELECT x.acct_code, x.acct_no, x.amount "
                + "FROM main.ledger x WHERE x.GBN = 'A') d GROUP BY acct_no";
        assertThat(compare(fineSql, derived, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        String literalCase = "WITH base AS (SELECT acct_code, acct_no, amount FROM ledger WHERE gbn = 'a') "
                + "SELECT acct_no, SUM(amount) AS amt FROM base GROUP BY acct_no";
        assertThat(compare(fineSql, literalCase, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);

        String quotedUpper = "WITH base AS (SELECT acct_code, acct_no, amount FROM \"LEDGER\" WHERE gbn = 'A') "
                + "SELECT acct_no, SUM(amount) AS amt FROM base GROUP BY acct_no";
        assertThat(compare(fineSql, quotedUpper, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);

        String fineInMain = fineSql.replace("FROM ledger", "FROM main.ledger");
        String otherSchema = "WITH base AS (SELECT acct_code, acct_no, amount FROM archive.ledger WHERE gbn = 'A') "
                + "SELECT acct_no, SUM(amount) AS amt FROM base GROUP BY acct_no";
        assertThat(compare(fineInMain, otherSchema, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    @Test
    void differentCteBody_isUndecidable() {
        String fineSql = BASE_CTE + "SELECT acct_code, acct_no, SUM(amount) AS amt FROM base GROUP BY acct_code, acct_no";
        String otherYear = "WITH base AS (SELECT acct_code, acct_no, amount FROM ledger WHERE yr = 2024) "
                + "SELECT acct_no, SUM(amount) AS amt FROM base GROUP BY acct_no";
        SqlEvalResult ev = compare(fineSql, otherYear, fine(), coarse("15"), ADDITIVE);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(ev.getVerdictDetail()).contains("기반 행 집합");
    }

    @Test
    void aggregationInsideCte_outerPassThrough_isReadThrough() {
        // LLM 이 즐겨 내는 모양 — 집계는 CTE 안에, 바깥은 읽어서 정렬만 한다.
        String cteAgg = "WITH agg AS (SELECT acct_code, acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025 "
                + "GROUP BY 1, 2) SELECT acct_code, acct_no, amt FROM agg ORDER BY amt DESC";
        SqlEvalResult ev = compare(COARSE_SQL, cteAgg, coarse("15"), fine(), LEDGER_AMOUNT_ONLY);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(ev.getVerdictDetail()).isEqualTo(Verdict.GrainDirection.PRED_FINER.name());

        // SELECT * 도 바깥이 그대로 읽는 것이다.
        String star = "WITH agg AS (SELECT acct_code, acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025 "
                + "GROUP BY acct_code, acct_no) SELECT * FROM agg";
        assertThat(compare(COARSE_SQL, star, coarse("15"), fine(), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        // 바깥이 컬럼 순서를 바꿔 읽으면 결과 열도 그 순서다 — roll-up 은 결과 열 기준으로 잇는다.
        String reordered = "WITH agg AS (SELECT acct_code, acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025 "
                + "GROUP BY acct_code, acct_no) SELECT amt, acct_no, acct_code FROM agg";
        SqlResult reorderedRows = result(List.of("amt", "acct_no", "acct_code"),
                List.of(ColumnType.DECIMAL, ColumnType.INTEGER, ColumnType.VARCHAR),
                new Object[]{new BigDecimal("10"), 1, "A"},
                new Object[]{new BigDecimal("5"), 1, "B"},
                new Object[]{new BigDecimal("7"), 2, "A"});
        assertThat(compare(COARSE_SQL, reordered, coarse("15"), reorderedRows, LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        // 집계 결과를 바깥에서 거르면 집계 후 필터다 — HAVING 과 같은 이유로 roll-up 하지 않는다.
        String filtered = "WITH agg AS (SELECT acct_code, acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025 "
                + "GROUP BY acct_code, acct_no) SELECT acct_code, acct_no, amt FROM agg WHERE amt > 0";
        assertThat(compare(COARSE_SQL, filtered, coarse("15"), fine(), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    @Test
    void chainedCtes_resolveAdditivityToPhysicalColumn() {
        String chain = "WITH raw AS (SELECT acct_code, acct_no, amount AS amt0 FROM ledger WHERE yr = 2025), "
                + "base AS (SELECT acct_code, acct_no, amt0 FROM raw) ";
        String fineSql = chain + "SELECT acct_code, acct_no, SUM(amt0) AS amt FROM base GROUP BY acct_code, acct_no";
        String coarseSql = chain + "SELECT acct_no, SUM(amt0) AS amt FROM base GROUP BY acct_no";
        assertThat(compare(fineSql, coarseSql, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(compare(fineSql, coarseSql, fine(), coarse("15"), UNDECLARED).getVerdictDetail())
                .contains("가산성 미선언: ledger.amount");
    }

    @Test
    void derivedTableInFrom_isTreatedLikeCte() {
        String derived = "(SELECT acct_code, acct_no, amount FROM ledger WHERE yr = 2025) d";
        String fineSql = "SELECT acct_code, acct_no, SUM(amount) AS amt FROM " + derived + " GROUP BY acct_code, acct_no";
        String coarseSql = "SELECT acct_no, SUM(amount) AS amt FROM " + derived + " GROUP BY acct_no";
        assertThat(compare(fineSql, coarseSql, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        String otherDerived = "SELECT acct_no, SUM(amount) AS amt FROM "
                + "(SELECT acct_code, acct_no, amount FROM ledger WHERE yr = 2024) d GROUP BY acct_no";
        assertThat(compare(fineSql, otherDerived, fine(), coarse("15"), LEDGER_AMOUNT_ONLY).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    @Test
    void subqueryInWhere_isPartOfTheFilter() {
        String in = " AND acct_no IN (SELECT acct_no FROM acct WHERE active = 1)";
        String fineSql = "SELECT acct_code, acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025" + in
                + " GROUP BY acct_code, acct_no";
        String coarseSql = "SELECT acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025" + in + " GROUP BY acct_no";
        assertThat(compare(fineSql, coarseSql, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        // 서브쿼리가 다르면 필터가 다른 것이다.
        String otherIn = "SELECT acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025"
                + " AND acct_no IN (SELECT acct_no FROM acct WHERE active = 0) GROUP BY acct_no";
        assertThat(compare(fineSql, otherIn, fine(), coarse("15"), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.UNDECIDABLE);
    }

    @Test
    void scalarSubqueryInProjection_isUndecidable() {
        String scalar = "SELECT acct_no, (SELECT MAX(amount) FROM ledger) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_no";
        SqlEvalResult ev = compare(FINE_SQL, scalar, fine(), coarse("15"), ADDITIVE);
        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(ev.getVerdictDetail()).contains("서브쿼리");
    }

    @Test
    void sameInput_sameVerdict() {
        Verdict first = compare(FINE_SQL, COARSE_SQL, fine(), coarse("15"), ADDITIVE).getVerdict();
        for (int i = 0; i < 20; i++) {
            assertThat(compare(FINE_SQL, COARSE_SQL, fine(), coarse("15"), ADDITIVE).getVerdict()).isEqualTo(first);
            assertThat(compare(FINE_SQL, COARSE_SQL, fine(), coarse("15"), UNDECLARED).getVerdict())
                    .isEqualTo(Verdict.UNDECIDABLE);
        }
    }

    @Test
    void nonAsciiQualifiersDoNotBlockRegrouping() {
        String fineSql = "SELECT 전.acct_code, 전.acct_no, SUM(전.amount) AS amt "
                + "FROM ledger 전 WHERE 전.yr = 2025 GROUP BY 전.acct_code, 전.acct_no";
        String coarseSql = "SELECT l.acct_no, SUM(l.amount) AS amt "
                + "FROM ledger l WHERE l.yr = 2025 GROUP BY l.acct_no";

        SqlEvalResult ev = compare(fineSql, coarseSql, fine(), coarse("15"), ADDITIVE);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);
    }

    @Test
    void filtersDifferingOnlyByLiteralWhitespaceAreNotTheSameRowSet() {
        String fineSql = "SELECT acct_code, acct_no, SUM(amount) AS amt FROM ledger "
                + "WHERE dept = '영업 1팀' GROUP BY acct_code, acct_no";
        String coarseSql = "SELECT acct_no, SUM(amount) AS amt FROM ledger "
                + "WHERE dept = '영업1팀' GROUP BY acct_no";

        SqlEvalResult ev = compare(fineSql, coarseSql, fine(), coarse("15"), ADDITIVE);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(ev.getVerdictDetail()).contains("WHERE");
    }

    /**
     * 세밀한 쪽이 이미 집계일 때 AVG 를 다시 계산하려면 같은 컬럼의 SUM·COUNT 가 그쪽 결과에 실려
     * 있어야 하고, 실려 있으면 찾아낸다 — 별칭이 무엇이든, 한정자가 붙어 있든.
     */
    @Test
    void avgIsRecomputedFromSumAndCountCarriedByTheFineSide() {
        String fineSql = "SELECT dept, ym, SUM(l.amount) AS 합계, COUNT(l.amount) AS 건수, "
                + "AVG(l.amount) AS 평균 FROM ledger l GROUP BY dept, ym";
        String coarseSql = "SELECT dept, AVG(amount) AS 평균 FROM ledger GROUP BY dept";
        SqlResult fine = result(List.of("dept", "ym", "합계", "건수", "평균"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL,
                        ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{"영업", "01", new BigDecimal("30"), 3, new BigDecimal("10")},
                new Object[]{"영업", "02", new BigDecimal("10"), 1, new BigDecimal("10")});
        SqlResult coarse = result(List.of("dept", "평균"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"영업", new BigDecimal("10")});

        SqlEvalResult ev = compare(fineSql, coarseSql, fine, coarse, ADDITIVE);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(ev.getVerdictDetail()).isEqualTo(Verdict.GrainDirection.PRED_COARSER.name());
    }

    /** 반대쪽 — SUM·COUNT 중 하나라도 없으면 Undecidable다. 그 사유가 실제로 그 사유여야 한다. */
    @Test
    void avgWithoutSumAndCountOnTheFineSide_isUndecidable() {
        String fineSql = "SELECT dept, ym, AVG(amount) AS 평균 FROM ledger GROUP BY dept, ym";
        String coarseSql = "SELECT dept, AVG(amount) AS 평균 FROM ledger GROUP BY dept";
        SqlResult fine = result(List.of("dept", "ym", "평균"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"영업", "01", new BigDecimal("10")},
                new Object[]{"영업", "02", new BigDecimal("10")});
        SqlResult coarse = result(List.of("dept", "평균"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"영업", new BigDecimal("10")});

        SqlEvalResult ev = compare(fineSql, coarseSql, fine, coarse, ADDITIVE);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(ev.getVerdictDetail()).contains("AVG 재계산에 필요한 SUM·COUNT");
    }

    /**
     * COUNT 의 인자가 컬럼이 아니면 세밀한 쪽이 집계여도 roll-up 하지 않는다 — 세밀한 쪽이 원시 행일 때와
     * 같은 판정이다. 같은 모양의 COUNT 가 양쪽에 있어도 그렇다.
     */
    @Test
    void countOverNonColumnArgument_isUndecidableEvenWhenTheFineSideIsAggregated() {
        String fineSql = "SELECT acct_code, acct_no, COUNT(CASE WHEN amount > 0 THEN 1 END) AS n "
                + "FROM ledger WHERE yr = 2025 GROUP BY acct_code, acct_no";
        String coarseSql = "SELECT acct_no, COUNT(CASE WHEN amount > 0 THEN 1 END) AS n "
                + "FROM ledger WHERE yr = 2025 GROUP BY acct_no";
        SqlResult fine = result(List.of("acct_code", "acct_no", "n"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.INTEGER),
                new Object[]{"A", 1, 2}, new Object[]{"B", 1, 3}, new Object[]{"A", 2, 4});
        SqlResult coarse = result(List.of("acct_no", "n"), List.of(ColumnType.INTEGER, ColumnType.INTEGER),
                new Object[]{1, 5}, new Object[]{2, 4});

        SqlEvalResult ev = compare(fineSql, coarseSql, fine, coarse, ADDITIVE);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(UndecidableReason.kindsOf(ev.getVerdictDetail())).containsExactly(UndecidableReason.Kind.MEASURE);
        assertThat(ev.getVerdictDetail()).contains("COUNT 의 인자가 컬럼이 아님");

        // 짝 — COUNT(컬럼) 은 같은 자리에서 건수를 더해 roll-up 한다.
        String fineByColumn = fineSql.replace("COUNT(CASE WHEN amount > 0 THEN 1 END)", "COUNT(amount)");
        String coarseByColumn = coarseSql.replace("COUNT(CASE WHEN amount > 0 THEN 1 END)", "COUNT(amount)");
        assertThat(compare(fineByColumn, coarseByColumn, fine, coarse, ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);
    }

    /**
     * Undecidable 사유는 사람이 읽는 것이다 — 비교는 식의 트리로 하되, 사유에는 원문 표기를 싣는다.
     * 트리 덤프가 새면 그 줄은 운영자에게 아무것도 알려주지 않는다.
     */
    @Test
    void undecidableReasonsCarryTheSourceNotationNotTheAstDump() {
        String fineSql = "SELECT 계정코드, 계좌번호, SUM(금액 * 환율) AS 금액 FROM 전표 GROUP BY 계정코드, 계좌번호";
        String coarseSql = "SELECT 계좌번호, SUM(금액 * 환율) AS 금액 FROM 전표 GROUP BY 계좌번호";

        SqlEvalResult ev = compare(fineSql, coarseSql, fine(), coarse("15"), ADDITIVE);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(ev.getVerdictDetail())
                .contains("SUM(금액 * 환율)")
                .doesNotContain("Identifier")
                .doesNotContain("(Mul");
    }

    /** 묶음 키 목록도 같은 자리다. */
    @Test
    void keySetsInReasonsCarryTheSourceNotation() {
        String goldSql = "SELECT 계정코드, 계좌번호, SUM(amount) AS amt FROM ledger GROUP BY 계정코드, 계좌번호";
        String predSql = "SELECT 계정코드, 부서, SUM(amount) AS amt FROM ledger GROUP BY 계정코드, 부서";
        SqlResult g = result(List.of("계정코드", "계좌번호", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", "1", new BigDecimal("10")});
        SqlResult p = result(List.of("계정코드", "부서", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", "영업", new BigDecimal("10")},
                new Object[]{"B", "관리", new BigDecimal("5")});

        SqlEvalResult ev = compare(goldSql, predSql, g, p, ADDITIVE);

        assertThat(ev.getVerdictDetail())
                .contains("계좌번호").contains("부서").doesNotContain("Identifier");
    }

    /** 투영하지 않은 GROUP BY 키도 묶음 단위다 — 같은 키로 읽으면 세밀한 답이 Fail 로 끝난다. */
    @Test
    void unprojectedGroupingKey_makesThatSideFiner() {
        String hidden = "SELECT acct_no, SUM(amount) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_no, acct_code";
        SqlEvalResult predFiner = compare(COARSE_SQL, hidden, coarse("15"), hiddenRows(), ADDITIVE);
        assertThat(predFiner.getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(predFiner.getVerdictDetail()).isEqualTo(Verdict.GrainDirection.PRED_FINER.name());
        assertThat(compare(hidden, COARSE_SQL, hiddenRows(), coarse("15"), ADDITIVE).getVerdictDetail())
                .isEqualTo(Verdict.GrainDirection.PRED_COARSER.name());
        assertThat(compare(COARSE_SQL, hidden, coarse("16"), hiddenRows(), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.FAIL);

        // 안쪽이 투영한 키를 바깥이 고르지 않아도 같다.
        String wrapped = "WITH a AS (" + FINE_SQL + ") SELECT acct_no, amt FROM a";
        assertThat(compare(COARSE_SQL, wrapped, coarse("15"), hiddenRows(), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);

        // 양쪽이 같은 키로 묶었으면 한쪽만 투영해도 같은 키다.
        assertThat(compare(FINE_SQL, hidden, fine(), coarse("15"), ADDITIVE).getVerdict()).isEqualTo(Verdict.FAIL);
    }

    /** 별칭·위치·괄호로 적은 키는 투영한 키다 — 투영하지 않은 키로 세면 같은 단위가 다른 단위가 된다. */
    @Test
    void groupingKeyWrittenByAliasPositionOrParentheses_isTheProjectedKey() {
        String select = "SELECT UPPER(acct_no) AS no, SUM(amount) AS amt FROM ledger WHERE yr = 2025 GROUP BY ";
        for (String key : List.of("no", "1", "(UPPER(acct_no))")) {
            assertThat(compare(select + "UPPER(acct_no)", select + key, coarse("15"), hiddenRows(), ADDITIVE).getVerdict())
                    .as(key).isEqualTo(Verdict.FAIL);
        }
        // 별칭과 이름이 같은 입력 컬럼으로 묶은 것은 투영하지 않은 키다.
        String inputColumn = "SELECT acct_no AS acct_code, SUM(amount) AS amt FROM ledger WHERE yr = 2025 "
                + "GROUP BY acct_no, acct_code";
        assertThat(compare(COARSE_SQL, inputColumn, coarse("15"), hiddenRows(), ADDITIVE).getVerdict())
                .isEqualTo(Verdict.GRAIN_MISMATCH);
    }

    private static SqlResult hiddenRows() {
        return result(List.of("acct_no", "amt"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("10")},
                new Object[]{1, new BigDecimal("5")},
                new Object[]{2, new BigDecimal("7")});
    }
}
