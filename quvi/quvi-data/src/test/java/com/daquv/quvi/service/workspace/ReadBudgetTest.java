package com.daquv.quvi.service.workspace;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 읽는 도구 한 번의 예산은 모델 창의 비율이고, 작은 창도 하한 아래로는 내려가지 않는다.
 *          창을 모르는 경우는 여기 없다 — 그때의 창은 ContextWindowResolver 가 정하고 이 식은 같은 비율로 돈다.
 */
class ReadBudgetTest {

    @Test
    void isAFractionOfTheWindow() {
        assertThat(ReadBudget.tokens(1_000_000, 0.25)).isEqualTo(250_000);
        assertThat(ReadBudget.tokens(32_000, 0.25)).isEqualTo(8_000);
    }

    @Test
    void neverGoesBelowTheFloor() {
        assertThat(ReadBudget.tokens(2_000, 0.25)).isEqualTo(ReadBudget.MIN_TOKENS);
    }
}
