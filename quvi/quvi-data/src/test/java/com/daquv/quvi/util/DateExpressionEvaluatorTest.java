package com.daquv.quvi.util;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 자릿수는 최상위 래퍼가 정한다. 맨 바깥 {@code dash(...)} 가 구분자를,
 *          그 안쪽 {@code ym(...)}/{@code y(...)} 가 자릿수를 고르며, 둘 다 없으면 {@code yyyyMMdd} 다.
 *          기존 gold 문법의 뜻은 이 래퍼들이 생겨도 바뀌지 않는다.
 *
 * <p>gold SQL 쪽 문법 전반은 {@code GoldSqlTemplateResolverTest} 가 잠그므로, 여기서는 두 소비자를
 * 합치면서 새로 생긴 것(자릿수 래퍼, 분기 경계)만 본다.
 *
 * Rule: SE-I44
 */
class DateExpressionEvaluatorTest {

    private static final LocalDate FRIDAY = LocalDate.of(2026, 9, 11);

    @Test
    void bareExpressionIsCompactDay() {
        assertThat(eval("today")).isEqualTo("20260911");
        assertThat(eval("today - 30")).isEqualTo("20260812");
        assertThat(eval("month_start(today - 1m)")).isEqualTo("20260801");
    }

    @Test
    void dashAddsSeparatorsAtWhateverDigitShapeIsInside() {
        assertThat(eval("dash(today)")).isEqualTo("2026-09-11");
        assertThat(eval("dash(month_end(today - 1m))")).isEqualTo("2026-08-31");
        assertThat(eval("dash(ym(today))")).isEqualTo("2026-09");
        assertThat(eval("dash(ym(today - 1y))")).isEqualTo("2025-09");
    }

    @Test
    void ymAndYPickTheDigitShape() {
        assertThat(eval("ym(today)")).isEqualTo("202609");
        assertThat(eval("y(today)")).isEqualTo("2026");
        assertThat(eval("y(today - 1y)")).isEqualTo("2025");
    }

    @Test
    void yearHasNowhereToPutASeparatorSoDashChangesNothing() {
        assertThat(eval("dash(y(today))")).isEqualTo(eval("y(today)"));
    }

    @Test
    void quarterBoundaries() {
        assertThat(eval("quarter_start(today)")).isEqualTo("20260701");
        assertThat(eval("quarter_end(today)")).isEqualTo("20260930");
        assertThat(eval("quarter_start(today - 6m)")).isEqualTo("20260101");
        assertThat(eval("quarter_end(today - 6m)")).isEqualTo("20260331");
    }

    @Test
    void unknownFunctionThrowsSoCallersCanDecideWhatToDo() {
        assertThatThrownBy(() -> eval("unknown(today)"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> eval("tomorrow"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String eval(String expr) {
        return DateExpressionEvaluator.evalToken(expr, FRIDAY);
    }
}
