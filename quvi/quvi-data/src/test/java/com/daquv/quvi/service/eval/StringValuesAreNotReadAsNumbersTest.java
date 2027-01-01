package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 문자열끼리는 숫자처럼 보여도 글자 그대로 비교한다. 코드값·계좌번호처럼 앞자리 0 이 의미 있는
 *          문자열을 {@code Double.parseDouble} 로 읽으면 {@code "007"} 과 {@code "7"} 이 같은 값이 되고,
 *          {@code tolerance} 0 이어도 막지 못한다. 숫자 셀과 견줄 때도 문자열은 문자열이다.
 *
 * Rule: SE-I4
 */
public class StringValuesAreNotReadAsNumbersTest {

    private final SqlResultEvaluator evaluator = new SqlResultEvaluator();

    private static SqlResult column(Object... cells) {
        List<Object[]> rows = new ArrayList<>();
        for (Object cell : cells) rows.add(new Object[]{cell});
        return new SqlResult(List.of(new ColumnHeader("c", ColumnType.VARCHAR)), rows);
    }

    private boolean passes(SqlResult gold, SqlResult pred, EvalOptions options) {
        return evaluator.evaluate(gold, pred, options).isPass();
    }

    private boolean passes(Object gold, Object pred) {
        return passes(column(gold), column(pred), EvalOptions.builder().build());
    }

    @Test
    public void leadingZeroString_isNotTheSameAsPlainDigits() {
        assertThat(passes("007", "7")).isFalse();
    }

    @Test
    public void leadingZeroString_isNotTheSameEvenAtToleranceZero() {
        EvalOptions strict = EvalOptions.builder().tolerance(0.0).build();
        assertThat(passes(column("007"), column("7"), strict)).isFalse();
    }

    @Test
    public void numberLookingStrings_compareByTextWhenBothAreStrings() {
        assertThat(passes("1.0", "1")).isFalse();
        assertThat(passes("1e1", "10")).isFalse();
        assertThat(passes("007", "007")).isTrue();
    }

    @Test
    public void identicalNonFiniteLookingStrings_match() {
        assertThat(passes("NaN", "NaN")).isTrue();
    }

    @Test
    public void numbers_stillCompareByValueWithinTolerance() {
        assertThat(passes(1.0, 1)).isTrue();
        assertThat(passes(new BigDecimal("100.00"), 100L)).isTrue();
        assertThat(passes(new BigDecimal("100.004"), new BigDecimal("100"))).isTrue();
        assertThat(passes(new BigDecimal("100.5"), new BigDecimal("100"))).isFalse();
    }

    @Test
    public void aStringAgainstANumber_isNeverReadAsANumber() {
        assertThat(passes("7", 7)).isFalse();
        assertThat(passes(7, "7.0")).isFalse();
        assertThat(passes("7", 7.004)).isFalse();
        assertThat(passes("007", 7)).isFalse();
    }

    @Test
    public void rowOrderIgnored_stringsKeepTheirSpelling() {
        EvalOptions unordered = EvalOptions.builder().ignoreRowOrder(true).build();
        assertThat(passes(column("007", "7"), column("7", "007"), unordered)).isTrue();
        assertThat(passes(column("007", "8"), column("7", "8"), unordered)).isFalse();
    }

    @Test
    public void rowOrderIgnored_stringsAmongNumbersStayStrings() {
        EvalOptions unordered = EvalOptions.builder().ignoreRowOrder(true).build();
        assertThat(passes(column("10", "9", "2"), column(9, 2, 10), unordered)).isFalse();
    }
}
