package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Func;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>"이 함수가 집계인가" 는 {@code FunctionCatalog.isAggregate} 하나로 판정한다.</b>
 *
 * <p>Access Rule 왜곡·별칭 되짚기·절 분해·결과 유도 가능성이 각자 판정하면 같은 질의가 곳에 따라 집계이기도
 * 아니기도 하고, 그 갈림은 어느 쪽도 에러를 내지 않는다. 승격된 집계({@code AggFunc})와 승격되지 않아
 * {@code Anonymous} 로 남은 집계가 같은 답을 내야 한다.
 */
@DisplayName("집계 판정 — 하나로 모은다")
class FunctionCatalogAggregateTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    private static Func call(String function) {
        return SqlAst.parseOne("SELECT " + function + " FROM t", POSTGRES).find(Func.class).orElseThrow();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "COUNT(x)", "SUM(x)", "AVG(x)", "MIN(x)", "MAX(x)", "STDDEV_SAMP(x)", "VAR_SAMP(x)",
            "STDDEV(x)", "VARIANCE(x)", "STDDEV_POP(x)", "VAR_POP(x)", "STRING_AGG(x, ',')",
            "LISTAGG(x)", "GROUP_CONCAT(x)", "ARRAY_AGG(x)", "JSON_AGG(x)", "JSONB_AGG(x)",
            "MEDIAN(x)", "BOOL_AND(x)", "BOOL_OR(x)",
            "COUNT_BIG(DISTINCT x)", "WM_CONCAT(DISTINCT x)"})
    @DisplayName("승격 여부와 상관없이 집계 함수는 집계다")
    void aggregateFunctionsAreAggregates(String function) {
        assertThat(FunctionCatalog.isAggregate(call(function))).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"UPPER(x)", "COALESCE(x, 0)", "ROUND(x, 1)", "NVL(x, 0)", "SUBSTR(x, 1, 2)"})
    @DisplayName("스칼라 함수는 집계가 아니다")
    void scalarFunctionsAreNot(String function) {
        assertThat(FunctionCatalog.isAggregate(call(function))).isFalse();
    }
}
