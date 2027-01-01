package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.UndecidableReason;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.service.eval.derive.ResultDerivability;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 정규화가 한쪽을 펴서 행 수가 달라진 뒤에도, 묶음 키가 같으면 roll-up 할 것이 없어 답이 다른
 *          것이고 판정은 Fail 이다. 펴서 만든 차원 축은 그쪽의 묶음 키이므로, 편 쪽을 저작된 투영 수로 읽어 "모양을 읽을
 *          수 없다" 로 빠지지 않는다. 한쪽에만 걸린 WHERE 조건은 사유에 실린다. 묶음 키가 다르면 roll-up 이 판정하되,
 *          펴서 만든 축이 남아 있으면 행 묶음으로 대조하고, 그 축을 roll-up 으로 없애야 하면 펴기가 읽은 값 목록이
 *          기반 행 집합을 좁히므로 판정하지 않는다.
 *          (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: SE-I77, SE-I76
 */
class UnpivotedRowCountDifferenceTest {

    private static final String LONG_BY_REGION_MONTH =
            "SELECT region, month, SUM(amount) AS amount FROM sales GROUP BY region, month";
    private static final String WIDE_BY_REGION =
            "SELECT region, "
                    + "SUM(CASE WHEN month = '1' THEN amount END) AS m1, "
                    + "SUM(CASE WHEN month = '2' THEN amount END) AS m2, "
                    + "SUM(CASE WHEN month = '3' THEN amount END) AS m3 "
                    + "FROM sales";

    private static final ResultDerivability.AdditivityLookup ADDITIVE =
            (table, column) -> "sales".equals(table) && "amount".equals(column)
                    ? Optional.of(ColumnAdditivity.ADDITIVE) : Optional.empty();

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }

    private static Object[] row(Object... cells) {
        return cells;
    }

    private static BigDecimal n(long v) {
        return BigDecimal.valueOf(v);
    }

    /** 지역 A·B·X 의 1~3월 — 세로로. */
    private static SqlResult longAbx() {
        return result(List.of("region", "month", "amount"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                row("A", "1", n(10)), row("A", "2", n(20)), row("A", "3", n(30)),
                row("B", "1", n(5)), row("B", "2", n(6)), row("B", "3", n(7)),
                row("X", "1", n(1)), row("X", "2", n(2)), row("X", "3", n(3)));
    }

    private static SqlResult longAb() {
        return result(List.of("region", "month", "amount"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                row("A", "1", n(10)), row("A", "2", n(20)), row("A", "3", n(30)),
                row("B", "1", n(5)), row("B", "2", n(6)), row("B", "3", n(7)));
    }

    private static SqlResult wide(Object[]... rows) {
        return result(List.of("region", "m1", "m2", "m3"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL, ColumnType.DECIMAL), rows);
    }

    private static SqlEvalResult compare(String goldSql, String predSql, SqlResult gold, SqlResult pred,
                                         ResultDerivability.AdditivityLookup lookup) {
        return ResultComparison.compare(goldSql, predSql, "postgres", gold, pred,
                EvalOptions.builder().build(), lookup);
    }

    @Test
    void pivotedPredWithItsOwnWhere_failsAndQuotesTheCondition() {
        SqlEvalResult ev = compare(LONG_BY_REGION_MONTH,
                WIDE_BY_REGION + " WHERE region <> 'X' GROUP BY region",
                longAbx(),
                wide(row("A", n(10), n(20), n(30)), row("B", n(5), n(6), n(7))),
                ADDITIVE);

        assertThat(ev.getNormalizations()).anyMatch(s -> s.startsWith("pred unpivoted"));
        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(ev.getReason())
                .contains("행 수 불일치 · Gold 9행 / 예측 6행")
                .contains("예측 SQL 에만 있는 조건: region <> 'X'");
    }

    @Test
    void pivotedGoldAgainstLongPredWithItsOwnWhere_fails() {
        SqlEvalResult ev = compare(WIDE_BY_REGION + " GROUP BY region",
                "SELECT region, month, SUM(amount) AS amount FROM sales WHERE region <> 'X' GROUP BY region, month",
                wide(row("A", n(10), n(20), n(30)), row("B", n(5), n(6), n(7)), row("X", n(1), n(2), n(3))),
                longAb(),
                ADDITIVE);

        assertThat(ev.getNormalizations()).anyMatch(s -> s.startsWith("gold unpivoted"));
        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(ev.getReason()).contains("예측 SQL 에만 있는 조건: region <> 'X'");
    }

    /** 라벨로 세운 쪽도 같다 — 라벨 축은 상대가 라벨을 실은 열과 같은 키다. */
    @Test
    void labelUnpivotedSide_sameKeys_fails() {
        String gold = "SELECT g.category, COUNT(DISTINCT g.cust) AS cnt FROM ("
                + "SELECT 'card' AS category, cust FROM card_holder "
                + "UNION ALL SELECT 'loan', cust FROM loan_holder "
                + "UNION ALL SELECT 'deposit', cust FROM deposit_holder"
                + ") g WHERE g.category <> 'deposit' GROUP BY g.category";
        String pred = "SELECT "
                + "(SELECT COUNT(DISTINCT cust) FROM card_holder) AS card, "
                + "(SELECT COUNT(DISTINCT cust) FROM loan_holder) AS loan, "
                + "(SELECT COUNT(DISTINCT cust) FROM deposit_holder) AS deposit";
        SqlEvalResult ev = compare(gold, pred,
                result(List.of("category", "cnt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                        row("card", n(3)), row("loan", n(2))),
                result(List.of("card", "loan", "deposit"),
                        List.of(ColumnType.DECIMAL, ColumnType.DECIMAL, ColumnType.DECIMAL),
                        row(n(3), n(2), n(4))),
                ADDITIVE);

        assertThat(ev.getNormalizations()).anyMatch(s -> s.startsWith("pred unpivoted by the other side's UNION ALL labels"));
        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(ev.getReason()).contains("Gold SQL 에만 있는 조건");
    }

    /** 묶음 키가 다르면 roll-up 이 판정한다 — 편 쪽의 측정값은 세로로 쓴 집계와 같은 식으로 읽힌다. */
    @Test
    void pivotedCoarserSide_rollsUpTheFinerOne() {
        SqlEvalResult ev = compare(
                "SELECT region, team, month, SUM(amount) AS amount FROM sales GROUP BY region, team, month",
                WIDE_BY_REGION + " GROUP BY region",
                result(List.of("region", "team", "month", "amount"),
                        List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                        row("A", "t1", "1", n(10)), row("A", "t2", "1", n(5)), row("A", "t1", "2", n(20)),
                        row("A", "t1", "3", n(30)), row("B", "t1", "1", n(7)), row("B", "t1", "2", n(8)),
                        row("B", "t2", "3", n(9))),
                wide(row("A", n(15), n(20), n(30)), row("B", n(7), n(8), n(9))),
                ADDITIVE);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.GRAIN_MISMATCH);
        assertThat(ev.getVerdictDetail()).isEqualTo(Verdict.GrainDirection.PRED_COARSER.name());
    }

    /** roll-up 뒤에도 펴서 만든 축은 남아 있다 — 축을 가로질러 값이 뒤바뀐 답은 Grain 이 아니다. */
    @Test
    void afterRollUp_valuesSwappedAcrossTheUnpivotedAxis_doNotPass() {
        SqlEvalResult ev = compare(
                "SELECT region, team, month, SUM(amount) AS amount FROM sales GROUP BY region, team, month",
                WIDE_BY_REGION + " GROUP BY region",
                result(List.of("region", "team", "month", "amount"),
                        List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                        row("A", "t1", "1", n(10)), row("A", "t2", "1", n(5)), row("A", "t1", "2", n(20)),
                        row("A", "t1", "3", n(30)), row("B", "t1", "1", n(7)), row("B", "t1", "2", n(8)),
                        row("B", "t2", "3", n(9))),
                wide(row("A", n(20), n(15), n(30)), row("B", n(7), n(8), n(9))),
                ADDITIVE);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
    }

    /** 펴기는 선언된 값 목록만 읽는다 — 그 축을 roll-up 으로 없애면 두 쪽이 같은 행을 셌는지 구조로 확인되지 않는다. */
    @Test
    void rollingUpAwayTheUnpivotedAxis_isUndecidable() {
        SqlEvalResult ev = compare(
                "SELECT region, SUM(amount) AS amount FROM sales GROUP BY region",
                "SELECT region, team, "
                        + "SUM(CASE WHEN month = '1' THEN amount END) AS m1, "
                        + "SUM(CASE WHEN month = '2' THEN amount END) AS m2 "
                        + "FROM sales GROUP BY region, team",
                result(List.of("region", "amount"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                        row("A", n(15)), row("B", n(7)), row("C", n(3))),
                result(List.of("region", "team", "m1", "m2"),
                        List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                        row("A", "t1", n(10), null), row("A", "t2", null, n(5)),
                        row("B", "t1", n(7), null), row("C", "t1", null, n(3))),
                ADDITIVE);

        assertThat(ev.getNormalizations()).anyMatch(s -> s.startsWith("pred unpivoted"));
        assertThat(ev.getVerdict()).isEqualTo(Verdict.UNDECIDABLE);
        assertThat(UndecidableReason.kindsOf(ev.getVerdictDetail())).contains(UndecidableReason.Kind.BASE_ROWSET);
    }
}
