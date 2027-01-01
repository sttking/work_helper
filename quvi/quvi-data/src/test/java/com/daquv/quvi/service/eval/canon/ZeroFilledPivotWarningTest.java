package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 0 은 행 없음이 아니다. gold 가 피벗의 빈 칸을 0 으로 채웠으면({@code SUM(… ELSE 0)} 또는
 *          {@code COALESCE(<피벗 집계>, 0)}) 그 0 은 비교에서 한 행으로 남고, 상대가 세로일 때 정규화 기록이 그 gold 가
 *          판정을 흔들 수 있다고 경고한다. 빈 칸을 NULL 로 둔 gold 와, 양쪽이 다 가로인 비교에는 경고가 없다.
 *
 * Rule: SE-I76
 */
class ZeroFilledPivotWarningTest {

    private static final Dialect PG = Dialect.of("postgres");
    private static final String PRED_LONG = "SELECT dept, ym, SUM(amt) FROM sales GROUP BY dept, ym";

    @Test
    void sumElseZeroKeepsTheZeroAsARowAndWarns() {
        String goldSql = "SELECT dept, "
                + "SUM(CASE WHEN ym = '202501' THEN amt ELSE 0 END) AS \"1월\", "
                + "SUM(CASE WHEN ym = '202502' THEN amt ELSE 0 END) AS \"2월\" "
                + "FROM sales GROUP BY dept";

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, PRED_LONG, PG, wideGold(), longPred());

        assertThat(c.notes()).contains(ResultCanonicalizer.ZERO_FILL_WARNING);
        assertThat(c.gold().rows()).anyMatch(r -> "B".equals(r[0]) && "202502".equals(r[1])
                && new BigDecimal("0").compareTo((BigDecimal) r[2]) == 0);
        assertThat(c.gold().rowCount()).isNotEqualTo(c.pred().rowCount());
    }

    @Test
    void coalesceToZeroOverAPivotKeepsTheZeroAsARowAndWarns() {
        String goldSql = "SELECT dept, "
                + "COALESCE(SUM(CASE WHEN ym = '202501' THEN amt END), 0) AS \"1월\", "
                + "COALESCE(SUM(CASE WHEN ym = '202502' THEN amt END), 0) AS \"2월\" "
                + "FROM sales GROUP BY dept";

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, PRED_LONG, PG, wideGold(), longPred());

        assertThat(c.notes()).contains(ResultCanonicalizer.ZERO_FILL_WARNING);
        assertThat(c.unfolded()).isNotNull();
        assertThat(c.unfolded().pred()).isFalse();
        assertThat(c.unfolded().measures()).singleElement()
                .satisfies(m -> assertThat(m.sql(PG)).isEqualToIgnoringCase("SUM(amt)"));
        assertThat(c.gold().rows()).anyMatch(r -> "B".equals(r[0]) && "202502".equals(r[1])
                && new BigDecimal("0").compareTo((BigDecimal) r[2]) == 0);
        assertThat(c.gold().rowCount()).isNotEqualTo(c.pred().rowCount());
    }

    @Test
    void emptyCellsLeftNullDoNotWarn() {
        String goldSql = "SELECT dept, "
                + "SUM(CASE WHEN ym = '202501' THEN amt END) AS \"1월\", "
                + "SUM(CASE WHEN ym = '202502' THEN amt END) AS \"2월\" "
                + "FROM sales GROUP BY dept";

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(goldSql, PRED_LONG, PG, wideGold(), longPred());

        assertThat(c.notes()).doesNotContain(ResultCanonicalizer.ZERO_FILL_WARNING);
    }

    @Test
    void bothSidesWideDoNotWarn() {
        String sql = "SELECT dept, "
                + "SUM(CASE WHEN ym = '202501' THEN amt ELSE 0 END) AS \"1월\", "
                + "SUM(CASE WHEN ym = '202502' THEN amt ELSE 0 END) AS \"2월\" "
                + "FROM sales GROUP BY dept";

        ResultCanonicalizer.Canonical c = ResultCanonicalizer.canonicalize(sql, sql, PG, wideGold(), wideGold());

        assertThat(c.notes()).doesNotContain(ResultCanonicalizer.ZERO_FILL_WARNING);
    }

    /** B 는 2월에 판매가 없다 — gold 는 그 칸을 0 으로 채웠다. */
    private static SqlResult wideGold() {
        return result(List.of("dept", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"A", new BigDecimal("10"), new BigDecimal("20")},
                new Object[]{"B", new BigDecimal("5"), new BigDecimal("0")});
    }

    /** 판매가 없는 (B, 2월) 은 행이 없다. */
    private static SqlResult longPred() {
        return result(List.of("dept", "ym", "sum"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"A", "202501", new BigDecimal("10")},
                new Object[]{"A", "202502", new BigDecimal("20")},
                new Object[]{"B", "202501", new BigDecimal("5")});
    }

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }
}
