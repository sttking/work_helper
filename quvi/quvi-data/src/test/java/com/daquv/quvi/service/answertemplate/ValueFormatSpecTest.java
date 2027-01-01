package com.daquv.quvi.service.answertemplate;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 형식 지정자가 받는 것과 안 받는 것, 그리고 받은 것의 결과.
 *
 * <p>받는 문법은 {@code [,][.N][f|d]} 넷뿐이다. 여기 없는 지정자는 답 대신 실패한다 —
 * 넓히면 각각이 별도의 반올림·패딩 표면이 되고, 프롬프트가 그것을 지시한 적이 없다.
 * 반올림 방향 자체는 {@link ValueFormatRoundingTest} 가 따로 잠근다.
 */
class ValueFormatSpecTest {

    private static final Map<String, SqlResult> T = ResultFixture.decimals("v", "1234.5");

    private static String of(String literal, String spec) {
        return ResultFixture.render("{" + literal + ":" + spec + "}", T);
    }

    private static void rejected(String spec) {
        assertThat(ResultFixture.render("{v.iloc[0]:" + spec + "}", T))
                .as(spec)
                .isEqualTo(ResultFixture.FAILED);
    }

    @Nested
    @DisplayName("받는 넷")
    class Accepted {

        @Test
        void 고정소수점() {
            assertThat(of("1234.5", ".0f")).isEqualTo("1234");
            assertThat(of("1234.5", ".2f")).isEqualTo("1234.50");
            assertThat(of("1", "f")).isEqualTo("1.000000");
        }

        @Test
        void 자리구분() {
            assertThat(of("1234567", ",")).isEqualTo("1,234,567");
            assertThat(of("1234567", ",d")).isEqualTo("1,234,567");
            assertThat(of("1234567.891", ",.2f")).isEqualTo("1,234,567.89");
            assertThat(of("100", ",")).isEqualTo("100");
        }

        @Test
        @DisplayName("음수는 부호가 자리구분 밖에 남는다")
        void 음수() {
            assertThat(of("-1234567", ",")).isEqualTo("-1,234,567");
            assertThat(of("-1234.5", ",.1f")).isEqualTo("-1,234.5");
            assertThat(of("-1234.5", ".0f")).isEqualTo("-1234");
        }

        @Test
        @DisplayName("형식 문자가 없으면 자리구분만 얹고 값은 그대로 둔다")
        void 형식문자_없음() {
            assertThat(of("1234.5", ",")).isEqualTo("1,234.5");
        }

        @Test
        @DisplayName("문자열에는 자르기만 — 자리구분은 뜻이 없다")
        void 문자열() {
            Map<String, SqlResult> s = ResultFixture.strings("city", "서울특별시");
            assertThat(ResultFixture.render("{city.iloc[0]:.2}", s)).isEqualTo("서울");
            assertThat(ResultFixture.render("{city.iloc[0]:,}", s))
                    .isEqualTo(ResultFixture.FAILED);
        }
    }

    @Nested
    @DisplayName("d 는 소수부를 버리지 않는다")
    class IntegerFormat {

        @Test
        @DisplayName("값이 정수면 타입과 무관하게 통과한다 — DECIMAL(10,2) 합계 300.00 도 정수다")
        void 값으로_판정() {
            Map<String, SqlResult> amounts = ResultFixture.decimals("amt", "100.00", "200.00");
            assertThat(ResultFixture.render("{amt.sum():,d}", amounts)).isEqualTo("300");
        }

        @Test
        @DisplayName("소수부가 있으면 잘라서 내보내는 대신 답을 버린다 — 잘린 값은 반올림처럼 보인다")
        void 소수부가_있으면_실패() {
            assertThat(of("1234.5", "d")).isEqualTo(ResultFixture.FAILED);
            assertThat(of("1234.5", ",d")).isEqualTo(ResultFixture.FAILED);
        }
    }

    /**
     * Purpose: incident (2026-08-25) — 지수 표기로 내려간 값에 세 자리 구분을 얹어
     * {@code 1e,+16} 이 나갔다. 수로 읽히지 않는 글자라 사용자에게는 오타로 보이고, 형식
     * 지정자를 탄 값이라 예외도 로그도 남지 않는다.
     */
    @Nested
    @DisplayName("자리구분은 숫자열에만 얹는다")
    class GroupingOnDigitsOnly {

        @Test
        @DisplayName("지수 표기에는 자리구분을 얹지 않는다 — 1e,+16 은 수가 아니다")
        void 지수표기() {
            assertThat(ResultFixture.render("{v.iloc[0]:,}", ResultFixture.doubles("v", 1e16d)))
                    .isEqualTo("1e+16");
        }

        @Test
        @DisplayName("같은 크기라도 십진으로 서 있으면 얹는다")
        void 십진표기() {
            assertThat(ResultFixture.render("{v.iloc[0]:,}", ResultFixture.decimals("v", "10000000000000000")))
                    .isEqualTo("10,000,000,000,000,000");
        }
    }

    @Nested
    @DisplayName("+ 는 0 이상에도 부호를 붙인다 — 증감 문장의 표기")
    class Signed {

        private String rendered(String spec, String value) {
            return ResultFixture.render("{v.iloc[0]:" + spec + "}", ResultFixture.decimals("v", value));
        }

        @Test
        void 늘면_더하기_줄면_빼기() {
            assertThat(rendered("+,.0f", "1234.4")).isEqualTo("+1,234");
            assertThat(rendered("+.1f", "-20.74")).isEqualTo("-20.7");
            assertThat(rendered("+", "5")).isEqualTo("+5");
        }

        @Test
        void 글자에는_쓸_수_없다() {
            assertThat(ResultFixture.render("{v.iloc[0]:+}", ResultFixture.strings("v", "a"))).isEqualTo(ResultFixture.FAILED);
        }
    }

    @Nested
    @DisplayName("안 받는 지정자 — 각각이 별도의 반올림·패딩 표면이라 열지 않는다")
    class Rejected {

        @Test
        void 정렬과_너비() {
            rejected(">10");
            rejected("<10");
            rejected("^10");
            rejected("010.2f");
            rejected("*>10");
        }

        @Test
        void 다른_수_형식() {
            rejected("e");
            rejected("E");
            rejected(".2g");
            rejected("%");
            rejected("x");
            rejected("b");
            rejected("n");
        }

        @Test
        @DisplayName("s 도 받지 않는다 — 프롬프트 근거가 없다. 받을 근거는 '해가 없다'가 아니다")
        void 문자열_형식문자() {
            rejected("s");
        }

        @Test
        void 형식문자_없는_정밀도는_수에_쓸_수_없다() {
            rejected(".2");
        }

        @Test
        void 망가진_지정자() {
            rejected(".");
            rejected(",,");
            rejected("f.2");
        }
    }
}
