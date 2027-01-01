package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.service.eval.ResultComparison;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 가로로 편 쪽의 구분 값은 SQL 리터럴 글자뿐이라 타입이 없다. 긴 형태로 펼 때 상대 결과에 그 값이
 *          숫자로 든 열이 있으면 숫자로, 아니면 글자로 만든다. 비교기가 문자열을 숫자로 읽지 않으므로 펴는 자리에서
 *          타입을 맞추지 않으면 {@code IN ('1')} 로 쓴 gold 가 정수 월 열의 pred 와 어긋난다.
 *
 * Rule: SE-I4
 */
class PivotLabelTypeTest {

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }

    private static boolean passes(String inList, ColumnType monthType, Object m1, Object m2, boolean unordered) {
        String goldSql = "SELECT * FROM 전표 PIVOT (SUM(금액) FOR 월 IN (" + inList + "))";
        String predSql = "SELECT 계정과목, 월, SUM(금액) AS 금액 FROM 전표 GROUP BY 계정과목, 월";
        SqlResult gold = result(List.of("계정과목", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"매출", new BigDecimal("100"), new BigDecimal("120")},
                new Object[]{"비용", new BigDecimal("30"), new BigDecimal("40")});
        SqlResult pred = result(List.of("계정과목", "월", "금액"),
                List.of(ColumnType.VARCHAR, monthType, ColumnType.DECIMAL),
                new Object[]{"매출", m1, new BigDecimal("100")},
                new Object[]{"매출", m2, new BigDecimal("120")},
                new Object[]{"비용", m1, new BigDecimal("30")},
                new Object[]{"비용", m2, new BigDecimal("40")});
        return ResultComparison.compare(goldSql, predSql, "oracle", gold, pred,
                EvalOptions.builder().ignoreRowOrder(unordered).build(), (t, c) -> Optional.empty()).isPass();
    }

    @Test
    void quotedLabelsTakeTheNumericTypeOfTheOtherSidesMonthColumn() {
        for (boolean unordered : new boolean[]{false, true}) {
            assertThat(passes("'1' AS \"1월\", '2' AS \"2월\"", ColumnType.INTEGER, 1, 2, unordered)).isTrue();
            assertThat(passes("1 AS \"1월\", 2 AS \"2월\"", ColumnType.INTEGER, 1, 2, unordered)).isTrue();
        }
    }

    @Test
    void labelsStayTextWhenTheOtherSidesMonthColumnIsText() {
        for (boolean unordered : new boolean[]{false, true}) {
            assertThat(passes("'1' AS \"1월\", '2' AS \"2월\"", ColumnType.VARCHAR, "1", "2", unordered)).isTrue();
            assertThat(passes("'01' AS \"1월\", '02' AS \"2월\"", ColumnType.VARCHAR, "01", "02", unordered)).isTrue();
        }
    }

    @Test
    void leadingZeroLabelIsACodeNotANumber() {
        assertThat(passes("'01' AS \"1월\", '02' AS \"2월\"", ColumnType.INTEGER, 1, 2, true)).isFalse();
        assertThat(passes("'01' AS \"1월\", '02' AS \"2월\"", ColumnType.VARCHAR, "1", "2", true)).isFalse();
    }

    @Test
    void labelsAreNotTypedByAColumnThatDoesNotHoldThem() {
        // 월 열의 값이 구분 값과 다르면(3·4) 숫자 열이 있어도 라벨을 숫자로 만들지 않는다 — 어차피 다른 답이다.
        assertThat(passes("'1' AS \"1월\", '2' AS \"2월\"", ColumnType.INTEGER, 3, 4, true)).isFalse();
    }
}
