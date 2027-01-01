package com.daquv.quvi.service.pipeline;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — 이름 있는 값 조각의 값은 칸뿐 아니라 받는 주소와 DB 원천의 문장에서도 {@code ${value.이름}} 자리에 들어간다. 이름 없는
 * {@code ${value}} 와 섞여도 각자 제 값을 받고, 이 조각이 두지 않은 이름은 빈 글이다.
 * Rule: DP-I21
 */
class RunVariablesNamedValueTest {

    private static final RunVariables VARS = new RunVariables(LocalDate.of(2026, 12, 31), null, null, null, null, null,
            null, null).withValues(Map.of("value.meet", "1", "value.Year", "2026")).withValue("a b");

    @Test
    void aNamedValueFillsItsPlaceInTheAddressAndTheQuery() {
        assertThat(VARS.fill("meet=${value.meet}&y=${value.year}&v=${value}")).isEqualTo("meet=1&y=2026&v=a b");
        assertThat(VARS.fillUrl("/race/${value.meet}/${value.YEAR}/${value}")).isEqualTo("/race/1/2026/a%20b");
    }

    @Test
    void aNamedValueIsBoundInADbSourceStatement() {
        List<Object> params = new ArrayList<>();

        String sql = VARS.bind("SELECT 1 FROM t WHERE meet = ${value.meet} AND y = ${value.year}", params);

        assertThat(sql).isEqualTo("SELECT 1 FROM t WHERE meet = ? AND y = ?");
        assertThat(params).containsExactly("1", "2026");
    }

    @Test
    void aNameThisSliceDoesNotSetIsEmpty() {
        assertThat(VARS.fill("x=${value.other}")).isEqualTo("x=");
    }
}
