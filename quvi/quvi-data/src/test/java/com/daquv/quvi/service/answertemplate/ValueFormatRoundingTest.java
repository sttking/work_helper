package com.daquv.quvi.service.answertemplate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 형식 지정자의 반올림은 <b>half-even</b> 이고, 그 판정은 값의 <b>정확한 표현</b>에
 * 걸린다. 자바 기본값(HALF_UP)과 갈리는 지점이 정확히 ".5" 이고 배포된 프롬프트가 금액에
 * {@code ,.0f} 를 지시하므로, 이 방향 하나가 금액 답변 전체의 정오를 가른다.
 */
class ValueFormatRoundingTest {

    private static String zeroDigits(String decimalLiteral) {
        return ResultFixture.render("{v.iloc[0]:.0f}", ResultFixture.decimals("v", decimalLiteral));
    }

    @Test
    @DisplayName("정확히 .5 는 짝수 쪽으로 — HALF_UP 이면 전부 하나씩 크다")
    void halfGoesToEven() {
        assertThat(zeroDigits("0.5")).isEqualTo("0");
        assertThat(zeroDigits("1.5")).isEqualTo("2");
        assertThat(zeroDigits("2.5")).isEqualTo("2");
        assertThat(zeroDigits("3.5")).isEqualTo("4");
        assertThat(zeroDigits("-2.5")).isEqualTo("-2");
    }

    @Test
    @DisplayName(".5 가 아니면 평범한 반올림이다")
    void otherwiseNearest() {
        assertThat(zeroDigits("2.4")).isEqualTo("2");
        assertThat(zeroDigits("2.6")).isEqualTo("3");
    }

    @Test
    @DisplayName("십진 컬럼은 적힌 값 그대로, 부동소수 컬럼은 실제 이진값으로 반올림한다")
    void roundingFollowsTheSourceRepresentation() {
        // 2.675 의 이진값은 2.67499999… 라 내려가고, DECIMAL 2.675 는 그대로라 짝수 쪽(2.68)으로 간다.
        // 같은 숫자가 컬럼 타입에 따라 갈리는 것이 이상해 보이지만, 각각 그 소스가 실제로 담은 값이다.
        assertThat(ResultFixture.render("{v.iloc[0]:.2f}", ResultFixture.doubles("v", 2.675)))
                .isEqualTo("2.67");
        assertThat(ResultFixture.render("{v.iloc[0]:.2f}", ResultFixture.decimals("v", "2.675")))
                .isEqualTo("2.68");
    }

    @Test
    @DisplayName("세 자리 구분이 소수부를 건너뛴다")
    void groupingAppliesToIntegerPartOnly() {
        assertThat(ResultFixture.render("{v.iloc[0]:,.2f}", ResultFixture.decimals("v", "1234567.891")))
                .isEqualTo("1,234,567.89");
    }
}
