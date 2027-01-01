package com.daquv.quvi.service.eval.derive;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.UndecidableReason;
import com.daquv.quvi.dto.eval.UndecidableReason.Kind;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.service.eval.ResultComparison;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Undecidable의 사유는 종류를 달고 나가며, 종류가 사람이 할 일을 가른다: SHAPE·MEASURE 는
 *          그쪽 SQL 을 다시 쓸 일, BASE_ROWSET·KEYS 는 pred 를 볼 일, ADDITIVITY 는 가산성을 저작할 일,
 *          NON_SUMMABLE 은 선언된 가산성이 roll-up 을 막아 묶음 단위 차이를 볼 일 — 저작을 마친 column 은
 *          ADDITIVITY 로 다시 올라오지 않는다.
 *          종류는 이 여섯뿐이다 — roll-up 검사 자체가 예외로 끝나면 Undecidable 사유가 아니라 판정 없는 오류다.
 *          영속 형태(`[종류] 산문 / …`)는 왕복해도 종류를 잃지 않는다.
 *
 * Rule: SE-I87
 */
class UndecidableReasonKindTest {

    private static final ResultDerivability.AdditivityLookup ADDITIVE = (t, c) -> Optional.of(ColumnAdditivity.ADDITIVE);
    private static final ResultDerivability.AdditivityLookup UNDECLARED = (t, c) -> Optional.empty();
    private static final ResultDerivability.AdditivityLookup NON_ADDITIVE = (t, c) -> Optional.of(ColumnAdditivity.NON_ADDITIVE);
    private static final ResultDerivability.AdditivityLookup SEMI_ADDITIVE = (t, c) -> Optional.of(ColumnAdditivity.SEMI_ADDITIVE);

    private static final String FINE = "SELECT acct_code, acct_no, SUM(amt) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_code, acct_no";
    private static final String COARSE = "SELECT acct_no, SUM(amt) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_no";

    @Test
    void shape_whenOneSideCannotBeRead() {
        SqlEvalResult ev = compare(FINE, COARSE + " HAVING SUM(amt) > 0", ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.SHAPE);
    }

    @Test
    void shape_whenOnlyOneSideJoins() {
        String joinedFine = "SELECT acct_code, acct_no, SUM(amt) AS amt FROM ledger "
                + "JOIN acct ON acct.acct_no = ledger.acct_no WHERE yr = 2025 GROUP BY acct_code, acct_no";
        SqlEvalResult ev = compare(joinedFine, COARSE, ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.SHAPE);
        assertThat(ev.getVerdictDetail()).contains("gold");
    }

    @Test
    void baseRowset_whenBothSidesJoinDifferently() {
        String fineJoin = "SELECT acct_code, acct_no, SUM(amt) AS amt FROM ledger "
                + "JOIN acct ON acct.acct_no = ledger.acct_no WHERE yr = 2025 GROUP BY acct_code, acct_no";
        String coarseJoin = "SELECT acct_no, SUM(amt) AS amt FROM ledger "
                + "JOIN dept ON dept.acct_no = ledger.acct_no WHERE yr = 2025 GROUP BY acct_no";
        SqlEvalResult ev = compare(fineJoin, coarseJoin, ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.BASE_ROWSET);
    }

    @Test
    void baseRowset_whenWhereDiffers() {
        SqlEvalResult ev = compare(FINE, COARSE.replace("2025", "2024"), ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.BASE_ROWSET);
    }

    @Test
    void keys_whenGroupingKeysAreNotNested() {
        String other = "SELECT acct_code, dept, SUM(amt) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_code, dept";
        SqlResult pred = result(List.of("acct_code", "dept", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", "sales", new BigDecimal("17")},
                new Object[]{"B", "sales", new BigDecimal("5")});
        SqlEvalResult ev = compare(FINE, other, pred, ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.KEYS);
    }

    @Test
    void additivity_whenUndeclared() {
        SqlEvalResult ev = compare(FINE, COARSE, UNDECLARED);
        assertThat(kinds(ev)).containsExactly(Kind.ADDITIVITY);
    }

    @Test
    void nonSummable_whenDeclaredNonAdditive() {
        SqlEvalResult ev = compare(FINE, COARSE, NON_ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.NON_SUMMABLE);
    }

    @Test
    void nonSummable_whenSemiAdditiveRollsUpOverTime() {
        String fineByMonth = "SELECT ym, acct_no, SUM(amt) AS amt FROM ledger WHERE yr = 2025 GROUP BY ym, acct_no";
        SqlResult gold = result(List.of("ym", "acct_no", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{"2025-01", 1, new BigDecimal("10")},
                new Object[]{"2025-02", 1, new BigDecimal("5")},
                new Object[]{"2025-01", 2, new BigDecimal("7")});
        SqlEvalResult ev = ResultComparison.compare(fineByMonth, COARSE, "postgres", gold, predByAcct(),
                EvalOptions.builder().build(), SEMI_ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.NON_SUMMABLE);
    }

    /** 결과에 없는 키는 열 타입을 읽을 수 없다 — 이름이 시간 같지 않아도 시간 축이 아니라고 확인되지 않는다. */
    @Test
    void nonSummable_whenSemiAdditiveRollsUpOverAnUnprojectedKey() {
        for (String key : List.of("ym", "base")) {
            String fineSql = "SELECT acct_code, acct_no, SUM(amt) AS amt FROM ledger WHERE yr = 2025 "
                    + "GROUP BY acct_code, acct_no, " + key;
            assertThat(kinds(compare(fineSql, COARSE, SEMI_ADDITIVE))).as(key).containsExactly(Kind.NON_SUMMABLE);
        }
    }

    @Test
    void shape_whenTheCoarserSideDoesNotProjectItsKey() {
        String coarseHidden = "SELECT acct_no, SUM(amt) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_no, dept";
        String fineSql = "SELECT acct_code, acct_no, SUM(amt) AS amt FROM ledger WHERE yr = 2025 "
                + "GROUP BY acct_code, acct_no, dept";
        assertThat(kinds(compare(fineSql, coarseHidden, ADDITIVE))).containsExactly(Kind.SHAPE);
    }

    @Test
    void shape_whenASubtotalAxisIsNotProjected() {
        String subtotals = "SELECT acct_code, acct_no, SUM(amt) AS amt FROM ledger WHERE yr = 2025 "
                + "GROUP BY acct_code, acct_no, ROLLUP(dept)";
        String plain = "SELECT acct_code, acct_no, SUM(amt) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_code, acct_no";
        SqlResult pred = result(List.of("acct_code", "acct_no", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{"A", 1, new BigDecimal("10")});
        assertThat(kinds(compare(subtotals, plain, pred, ADDITIVE))).containsExactly(Kind.SHAPE);
    }

    @Test
    void shape_whenTheFinerSideGroupsWithoutAnAggregate() {
        String grouped = "SELECT acct_code, acct_no, amt FROM ledger WHERE yr = 2025 GROUP BY acct_code, acct_no, amt";
        String count = "SELECT acct_no, COUNT(*) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_no";
        assertThat(kinds(compare(grouped, count, ADDITIVE))).containsExactly(Kind.SHAPE);
    }

    @Test
    void shape_whenCountDistinctMustRollUp() {
        String coarseDistinct = "SELECT acct_no, COUNT(DISTINCT acct_code) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_no";
        SqlEvalResult ev = compare(FINE, coarseDistinct, ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.SHAPE);
    }

    @Test
    void measure_whenAggregateArgumentIsNotAColumn() {
        String coarseExpr = "SELECT acct_no, SUM(amt * rate) AS amt FROM ledger WHERE yr = 2025 GROUP BY acct_no";
        SqlEvalResult ev = compare(FINE, coarseExpr, ADDITIVE);
        assertThat(kinds(ev)).containsExactly(Kind.MEASURE);
    }

    @Test
    void aRollUpCheckThatThrowsErrorsOutInsteadOfGivingAnUndecidableReason() {
        ResultDerivability.AdditivityLookup broken = (t, c) -> {
            throw new IllegalStateException("lookup broke");
        };
        assertThatThrownBy(() -> compare(FINE, COARSE, broken))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("roll-up 검사 중 오류")
                .hasMessageContaining("lookup broke");
    }

    @Test
    void persistedForm_roundTripsKinds_andToleratesUntaggedLegacyRows() {
        List<UndecidableReason> reasons = List.of(
                new UndecidableReason(Kind.BASE_ROWSET, "WHERE 가 다름 — 기반 행 집합이 같은지 확인할 수 없음"),
                new UndecidableReason(Kind.ADDITIVITY, "가산성 미선언: ledger.amt / ledger.qty"));
        String joined = UndecidableReason.join(reasons);
        assertThat(UndecidableReason.parse(joined)).isEqualTo(reasons);
        assertThat(UndecidableReason.kindsOf("가산성 미선언: ledger.amt")).isEmpty();
        assertThat(UndecidableReason.kindsOf("[ERROR] roll-up 검사 중 오류: x")).isEmpty();
    }

    private static List<Kind> kinds(SqlEvalResult ev) {
        assertThat(ev.getVerdict()).as(ev.getReason()).isEqualTo(Verdict.UNDECIDABLE);
        return UndecidableReason.kindsOf(ev.getVerdictDetail());
    }

    private static SqlEvalResult compare(String goldSql, String predSql, ResultDerivability.AdditivityLookup lookup) {
        return compare(goldSql, predSql, predByAcct(), lookup);
    }

    private static SqlResult predByAcct() {
        return result(List.of("acct_no", "amt"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{1, new BigDecimal("15")},
                new Object[]{2, new BigDecimal("7")});
    }

    private static SqlEvalResult compare(String goldSql, String predSql, SqlResult pred,
                                         ResultDerivability.AdditivityLookup lookup) {
        SqlResult gold = result(List.of("acct_code", "acct_no", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.INTEGER, ColumnType.DECIMAL),
                new Object[]{"A", 1, new BigDecimal("10")},
                new Object[]{"B", 1, new BigDecimal("5")},
                new Object[]{"A", 2, new BigDecimal("7")});
        return ResultComparison.compare(goldSql, predSql, "postgres", gold, pred, EvalOptions.builder().build(), lookup);
    }

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }
}
