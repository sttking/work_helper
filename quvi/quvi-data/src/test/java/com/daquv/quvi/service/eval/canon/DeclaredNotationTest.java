package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.service.eval.ResultComparison;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 코드값 표기 차이는 그 column 의 element 에 Notation 이 선언됐을 때만 정규화한다.
 *          결과 열을 원본 column 까지 되짚어(함수로 감싼 열도) 패턴에 자리까지 맞는 값만 구분자 없는 형태로
 *          바꾸고(패턴이 여럿이면 그중 하나), 되짚지 못한 열·선언이 없는 열·어느 패턴에도 맞지 않는 값은 그대로 둔다. 그래서 같은 값의 다른
 *          표기는 같고, 표기는 비슷하지만 다른 값과 구분자 자리가 다른 두 코드는 여전히 다르다.
 *
 * Rule: SE-I76
 */
class DeclaredNotationTest {

    private static final DeclaredNotation.Lookup DECLARED = (table, column) -> Optional.ofNullable(Map.of(
            "ym", "####-##", "base_dt", "####-##-##", "code", "####-##",
            "acct_no", "###-####-#######, ###-######-#####").get(column.toLowerCase()));
    private static final DeclaredNotation.Lookup NONE = (table, column) -> Optional.empty();

    private static final String GOLD_BY_MONTH = "SELECT ym, SUM(amt) AS amt FROM ledger GROUP BY ym";
    private static final String PRED_DASHED = "SELECT TO_CHAR(TO_DATE(ym, 'YYYYMM'), 'YYYY-MM') AS ym, SUM(amt) AS amt"
            + " FROM ledger GROUP BY ym";

    @Test
    void sameValueInAnotherNotation_passes_andIsRecorded() {
        SqlEvalResult ev = compare(GOLD_BY_MONTH, PRED_DASHED,
                monthly(202601L, 202602L), monthly("2026-01", "2026/02"), DECLARED);
        assertThat(ev.isPass()).as(ev.getReason()).isTrue();
        assertThat(ev.getNormalizations()).anySatisfy(n -> assertThat(n).contains("pred notation normalized"));
    }

    @Test
    void expressionWithoutAlias_isTracedByItsPosition() {
        // 헤더 이름은 DBMS 가 정한다 — PostgreSQL 은 btrim, SQL Server 는 빈 이름.
        for (String header : List.of("btrim", "")) {
            SqlResult pred = result(List.of(header, "sum"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                    new Object[]{"2026-01", new BigDecimal("10")},
                    new Object[]{"2026-02", new BigDecimal("20")});
            SqlEvalResult ev = compare(GOLD_BY_MONTH, "SELECT TRIM(ym), SUM(amt) FROM ledger GROUP BY TRIM(ym)",
                    monthly(202601L, 202602L), pred, DECLARED);
            assertThat(ev.isPass()).as(ev.getReason()).isTrue();
        }
    }

    @Test
    void expressionWithoutAliasAfterStar_isTracedFromTheEnd() {
        String gold = "SELECT dept, amt, ym FROM ledger";
        SqlResult g = result(List.of("dept", "amt", "ym"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.VARCHAR),
                new Object[]{"A", new BigDecimal("10"), "202601"});
        SqlResult p = result(List.of("dept", "amt", "btrim"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.VARCHAR),
                new Object[]{"A", new BigDecimal("10"), "2026-01"});
        SqlEvalResult ev = compare(gold, "SELECT l.*, TRIM(m.ym) FROM ledger_line l JOIN ledger m ON l.id = m.id",
                g, p, DECLARED);
        assertThat(ev.isPass()).as(ev.getReason()).isTrue();
    }

    @Test
    void aggregateSharingItsHeaderWithATracedColumn_isLeftAlone() {
        String gold = "SELECT ym AS v, TO_CHAR(SUM(amt)) AS v FROM ledger GROUP BY ym";
        List<ColumnType> types = List.of(ColumnType.VARCHAR, ColumnType.VARCHAR);
        SqlResult g = result(List.of("v", "v"), types, new Object[]{"2026-01", "2026-05"});
        SqlResult p = result(List.of("v", "v"), types, new Object[]{"202601", "202605"});
        assertThat(compare(gold, gold, g, p, DECLARED).isPass()).isFalse();
    }

    @Test
    void undeclaredColumn_keepsNotationDifferenceAsDifferentValue() {
        SqlEvalResult ev = compare(GOLD_BY_MONTH, PRED_DASHED,
                monthly(202601L, 202602L), monthly("2026-01", "2026-02"), NONE);
        assertThat(ev.isPass()).isFalse();
    }

    @Test
    void similarLookingButDifferentValue_stillFails() {
        SqlEvalResult ev = compare(GOLD_BY_MONTH, PRED_DASHED,
                monthly(202601L, 202602L), monthly("2026-01", "2026-03"), DECLARED);
        assertThat(ev.isPass()).isFalse();
    }

    @Test
    void separatorInAnotherPlace_isNotTheSameCode() {
        // 구분자를 자리 없이 지우면 둘 다 "101001" 이 된다 — 자리가 맞는 쪽만 바뀌어야 다른 값으로 남는다.
        String sql = "SELECT code, SUM(amt) AS amt FROM ledger GROUP BY code";
        SqlResult gold = result(List.of("code", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"1010-01", new BigDecimal("5")});
        SqlResult pred = result(List.of("code", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"10-1001", new BigDecimal("5")});
        assertThat(compare(sql, sql, gold, pred, DECLARED).isPass()).isFalse();
    }

    @Test
    void sameValueGroupedByAnotherDeclaredPattern_passes() {
        String sql = "SELECT acct_no, SUM(amt) AS amt FROM ledger GROUP BY acct_no";
        SqlResult gold = result(List.of("acct_no", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"123-4567-8901234", new BigDecimal("5")},
                new Object[]{"98765432109876", new BigDecimal("7")});
        SqlResult pred = result(List.of("acct_no", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"123-456789-01234", new BigDecimal("5")},
                new Object[]{"987-6543-2109876", new BigDecimal("7")});
        SqlEvalResult ev = compare(sql, sql, gold, pred, DECLARED);
        assertThat(ev.isPass()).as(ev.getReason()).isTrue();
    }

    @Test
    void columnNotTracedToTheDeclaredColumn_isLeftAlone() {
        // 금액이 우연히 202601 이어도 ym 에서 오지 않았으면 바꾸지 않는다.
        String gold = "SELECT SUM(amt) AS total FROM ledger";
        String pred = "SELECT TO_CHAR(SUM(amt)) AS total FROM ledger";
        SqlResult g = result(List.of("total"), List.of(ColumnType.DECIMAL), new Object[]{new BigDecimal("202601")});
        SqlResult p = result(List.of("total"), List.of(ColumnType.VARCHAR), new Object[]{"2026-01"});
        assertThat(compare(gold, pred, g, p, DECLARED).isPass()).isFalse();
    }

    @Test
    void dateValuesFromTheDriver_readAsTheirDayNotation() {
        // Oracle DATE 는 시각이 붙은 Timestamp 로 온다.
        String goldSql = "SELECT base_dt, SUM(amt) AS amt FROM ledger GROUP BY base_dt";
        String predSql = "SELECT TO_CHAR(base_dt, 'YYYYMMDD') AS base_dt, SUM(amt) AS amt FROM ledger GROUP BY base_dt";
        SqlResult gold = result(List.of("base_dt", "amt"), List.of(ColumnType.DATE, ColumnType.DECIMAL),
                new Object[]{Date.valueOf("2026-09-30"), new BigDecimal("5")},
                new Object[]{Timestamp.valueOf("2026-08-31 00:00:00"), new BigDecimal("7")});
        SqlResult pred = result(List.of("base_dt", "amt"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"20260930", new BigDecimal("5")},
                new Object[]{"20260831", new BigDecimal("7")});
        SqlEvalResult ev = compare(goldSql, predSql, gold, pred, DECLARED);
        assertThat(ev.isPass()).as(ev.getReason()).isTrue();
    }

    private static SqlResult monthly(Object first, Object second) {
        ColumnType type = first instanceof String ? ColumnType.VARCHAR : ColumnType.INTEGER;
        return result(List.of("ym", "amt"), List.of(type, ColumnType.DECIMAL),
                new Object[]{first, new BigDecimal("10")},
                new Object[]{second, new BigDecimal("20")});
    }

    private static SqlEvalResult compare(String goldSql, String predSql, SqlResult gold, SqlResult pred,
                                         DeclaredNotation.Lookup notations) {
        return ResultComparison.compare(goldSql, predSql, "postgres", gold, pred,
                EvalOptions.builder().build(), null, notations);
    }

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }
}
