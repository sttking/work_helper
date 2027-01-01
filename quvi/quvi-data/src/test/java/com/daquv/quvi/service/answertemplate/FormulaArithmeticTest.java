package com.daquv.quvi.service.answertemplate;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — 연산의 의미론. 여기서 깨지면 예외가 아니라 <b>다른 숫자</b>가 나가므로
 * 사용자도 로그도 알아채지 못한다. 결합순위·부호 처리·갈래 승격이 대상이다.
 *
 * <p>기준은 프롬프트가 지시하는 표기의 출처(파이썬)다 — 자바 기본과 갈리는 자리가 셋 있다:
 * 단항 마이너스와 거듭제곱의 순서, 음수의 몫·나머지, 그리고 정수끼리의 나눗셈.
 */
class FormulaArithmeticTest {

    private static final Map<String, SqlResult> T = ResultFixture.ints("cnt", 1, 2, 3);

    private static void is(String expression, String expected) {
        assertThat(ResultFixture.value(expression, T)).as(expression).isEqualTo(expected);
    }

    @Nested
    @DisplayName("결합순위")
    class Precedence {

        @Test
        @DisplayName("단항 마이너스는 거듭제곱보다 느슨하다 — -2**2 는 4 가 아니라 -4")
        void 단항과_거듭제곱() {
            is("-2 ** 2", "-4");
            is("(-2) ** 2", "4");
        }

        @Test
        @DisplayName("거듭제곱은 오른쪽 결합 — 2**3**2 는 64 가 아니라 512")
        void 거듭제곱_결합() {
            is("2 ** 3 ** 2", "512");
        }

        @Test
        void 곱셈이_덧셈보다_강하다() {
            is("1 + 2 * 3", "7");
            is("2 * 3 + 1", "7");
            is("8 - 2 - 3", "3");
            is("100 / 10 / 2", "5");
        }

        @Test
        @DisplayName("단항 마이너스는 몫·나머지보다 강하다 — (-7)//2 로 묶인다")
        void 단항과_몫() {
            is("-7 // 2", "-4");
            is("-(7 // 2)", "-3");
        }

        @Test
        void 비교가_산술보다_느슨하다() {
            is("1 + 1 == 2", "True");
        }
    }

    @Nested
    @DisplayName("음수의 몫과 나머지 — 파이썬은 -무한대 쪽으로 내리고 나머지 부호는 나누는 수를 따른다")
    class NegativeDivision {

        @Test
        void 몫() {
            is("7 // 2", "3");
            is("-7 // 2", "-4");
            is("7 // -2", "-4");
            is("-7 // -2", "3");
            is("6 // 3", "2");
            is("-6 // 3", "-2");
        }

        @Test
        void 나머지() {
            is("7 % 2", "1");
            is("-7 % 2", "1");
            is("7 % -2", "-1");
            is("-7 % -2", "-1");
        }
    }

    @Nested
    @DisplayName("갈래 승격 — 근사는 우리가 만들지 않는다")
    class Promotion {

        @Test
        @DisplayName("정수끼리 나눠도 부동소수로 내려가지 않는다")
        void 정수_나눗셈() {
            is("1 / 2", "0.5");
            is("6 / 3", "2");
            is("cnt.sum() / 4", "1.5");
        }

        @Test
        @DisplayName("유한 십진이 아닌 몫만 34 유효자리에서 멈춘다")
        void 무한소수() {
            assertThat(ResultFixture.value("1 / 3", T)).startsWith("0.333333333333333333333333333333");
        }

        @Test
        void 정수와_십진을_섞으면_십진() {
            is("1 + 0.5", "1.5");
            is("0.1 + 0.2", "0.3");
        }

        @Test
        @DisplayName("소스가 부동소수일 때만 근사가 섞인다")
        void 부동소수_전염() {
            Map<String, SqlResult> d = ResultFixture.doubles("r", 0.1, 0.2);
            assertThat(ResultFixture.value("r.iloc[0] + r.iloc[1]", d)).isEqualTo("0.30000000000000004");
        }

        @Test
        @DisplayName("거듭제곱의 지수가 정수가 아니면 무리수라 근사로 내려간다")
        void 무리수() {
            is("4 ** 0.5", "2.0");
        }
    }

    @Nested
    @DisplayName("0 나누기 — 세 연산 모두 전용 문구로 간다")
    class DivisionByZero {

        @Test
        void 세_연산() {
            for (String expression : new String[]{"1 / 0", "1 // 0", "1 % 0", "1 / 0.0",
                    "1 / (cnt.sum() - 6)"}) {
                assertThatThrownBy(() -> ResultFixture.evaluate(expression, T))
                        .as(expression)
                        .isInstanceOf(TemplateDivisionByZeroException.class);
            }
        }

        @Test
        @DisplayName("0 나누기만 갈라진다 — 다른 실패는 같은 실패로 모인다")
        void 다른_실패와_구분() {
            assertThat(ResultFixture.render("{1/0}", T))
                    .isEqualTo(ResultFixture.DIVIDED_BY_ZERO);
            assertThat(ResultFixture.render("{nope}", T))
                    .isEqualTo(ResultFixture.FAILED);
        }
    }

    @Nested
    @DisplayName("수가 아닌 것")
    class NonNumeric {

        @Test
        void 문자열_이어붙이기() {
            Map<String, SqlResult> s = ResultFixture.strings("city", "서울");
            assertThat(ResultFixture.value("city.iloc[0] + '시'", s)).isEqualTo("서울시");
        }

        @Test
        @DisplayName("문자열과 수를 더하려 하면 조용히 이어붙지 않는다")
        void 문자열과_수() {
            Map<String, SqlResult> s = ResultFixture.strings("city", "서울");
            assertThatThrownBy(() -> ResultFixture.evaluate("city.iloc[0] + 1", s))
                    .isInstanceOf(TemplateEvalException.class);
        }

        @Test
        void 문자열_비교는_사전순() {
            is("'a' < 'b'", "True");
            is("'10' < '9'", "True");
        }

        @Test
        @DisplayName("빈 셀은 0 으로 취급되지 않는다")
        void null_연산() {
            Map<String, SqlResult> n = ResultFixture.one("v", ColumnType.INTEGER, new Object[]{null});
            assertThatThrownBy(() -> ResultFixture.evaluate("v.iloc[0] + 1", n))
                    .isInstanceOf(TemplateEvalException.class);
        }
    }

    @Nested
    @DisplayName("논리 — 파이썬처럼 마지막으로 본 피연산자를 돌려준다")
    class Logic {

        @Test
        void 단축평가() {
            is("0 or 7", "7");
            is("7 or 0", "7");
            is("0 and 7", "0");
            is("7 and 3", "3");
        }

        @Test
        void 참거짓_판정() {
            is("not 0", "True");
            is("not ''", "True");
            is("not 'x'", "False");
        }

        @Test
        @DisplayName("컬럼은 참·거짓이 없다 — 여러 값을 한 번에 판정하라는 요구라 조용히 답하지 않는다")
        void 컬럼은_조건이_아니다() {
            assertThatThrownBy(() -> ResultFixture.evaluate("'a' if cnt else 'b'", T))
                    .isInstanceOf(TemplateEvalException.class);
        }
    }
}
