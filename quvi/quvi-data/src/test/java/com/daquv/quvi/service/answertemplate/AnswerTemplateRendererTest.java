package com.daquv.quvi.service.answertemplate;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: refactor-safety — 템플릿이 렌더러를 통과해 나오는 <b>최종 문장</b>(입력 → 출력).
 *
 * <p>문법·산술·형식·값 텍스트의 세부는 형제 클래스가 각각 잠근다 — 여기는 그것들이 조립된
 * 결과만 본다. <b>세부 케이스를 여기에 늘리지 말 것</b>(잠글 자리가 이미 따로 있다).
 */
class AnswerTemplateRendererTest {

    private static String render(String template, Map<String, SqlResult> tables) {
        return ResultFixture.render(template, tables);
    }

    /**
     * Purpose: invariant — 문장은 조각을 이어 붙인 것과 같고, 값 조각만 제 식을 든다. MakeDataResponse 가 어느 글자가
     * 서버가 채운 값인지 이것으로 가린다.
     */
    @Test
    @DisplayName("값 조각은 식을 들고, 이어 붙이면 문장이다")
    void partsCarryTheirExpression() {
        AnswerTemplateRenderer.Rendered rendered = new AnswerTemplateRenderer()
                .render("합계 {price.sum():,}원", ResultFixture.ints("price", 1000, 2000));

        assertThat(rendered.text()).isEqualTo("합계 3,000원");
        assertThat(rendered.parts()).extracting(AnswerTemplateRenderer.Part::text, AnswerTemplateRenderer.Part::expression)
                .containsExactly(tuple("합계 ", null),
                        tuple("3,000", "price.sum()"),
                        tuple("원", null));
    }

    // ===== [A] 정상 평가 =====

    @Nested
    @DisplayName("A. 집계·형식")
    class Aggregation {

        @Test
        @DisplayName("A1. mean() + 형식 :.2f — 두 정수의 몫이 부동소수를 거치지 않는다")
        void meanWithFormatSpec() {
            assertThat(render("평균: {price.mean():.2f}원", ResultFixture.ints("price", 1000, 2000, 3000)))
                    .isEqualTo("평균: 2000.00원");
        }

        @Test
        @DisplayName("A2. sum() + len(df)")
        void sumAndRowCount() {
            assertThat(render("총 매출: {price.sum()}원, 주문 수: {len(df)}건",
                    ResultFixture.ints("price", 1000, 2000, 3000)))
                    .isEqualTo("총 매출: 6000원, 주문 수: 3건");
        }

        @Test
        @DisplayName("A3. iloc[0] 스칼라 추출")
        void positionalScalar() {
            assertThat(render("값: {x.iloc[0]}", ResultFixture.ints("x", 42))).isEqualTo("값: 42");
        }

        @Test
        @DisplayName("A4. 삼항 조건")
        void conditional() {
            assertThat(render("판정: {\"통과\" if score.iloc[0] >= 60 else \"탈락\"}",
                    ResultFixture.ints("score", 75)))
                    .isEqualTo("판정: 통과");
        }

        @Test
        @DisplayName("A5. 빈 결과의 len(df)는 0")
        void emptyRowCount() {
            assertThat(render("건수: {len(df)}", ResultFixture.ints("x"))).isEqualTo("건수: 0");
        }

        @Test
        @DisplayName("A6. tolist() 는 값을 문장에 늘어놓는다")
        void listContainsValue() {
            assertThat(render("도시: {city.tolist()}", ResultFixture.strings("city", "서울", "부산", "대구")))
                    .contains("서울");
        }

        @Test
        @DisplayName("A7. tolist() 결과에 대괄호가 없다")
        void listHasNoBrackets() {
            assertThat(render("도시: {city.tolist()}", ResultFixture.strings("city", "서울", "부산", "대구")))
                    .doesNotContain("[");
        }
    }

    // ===== [B] 자연어 "오류" 오탐 =====

    @Nested
    @DisplayName("B. 자연어에 '오류'가 있어도 실패가 아니다")
    class ErrorWordFalsePositive {

        @Test
        @DisplayName("B1. 한글 '오류' 포함 — 실패 아님")
        void koreanErrorWord() {
            assertThat(render("분석 결과 오류율은 {rate.iloc[0]}%입니다", ResultFixture.ints("rate", 5)))
                    .doesNotContain(ResultFixture.FAILED);
        }

        @Test
        @DisplayName("B2. '오류율은 5%' 가 그대로 나간다")
        void koreanErrorWordExposed() {
            assertThat(render("분석 결과 오류율은 {rate.iloc[0]}%입니다", ResultFixture.ints("rate", 5)))
                    .contains("오류율은 5%");
        }

        @Test
        @DisplayName("B3. 영문 'Error' 포함 — 실패 아님")
        void englishErrorWord() {
            assertThat(render("Error rate is {rate.iloc[0]}%", ResultFixture.ints("rate", 3)))
                    .doesNotContain(ResultFixture.FAILED);
        }

        @Test
        @DisplayName("B4. 결과값 자체가 '오류 없음' — 실패 아님")
        void errorWordInValue() {
            assertThat(render("상태: {status.iloc[0]}", ResultFixture.strings("status", "오류 없음")))
                    .isEqualTo("상태: 오류 없음");
        }
    }

    // ===== [C] 평가 실패 → 단일 착지 =====

    @Nested
    @DisplayName("C. 평가 실패는 실패 한 곳으로 모인다")
    class Fallback {

        @Test
        @DisplayName("C1. 없는 컬럼")
        void missingColumn() {
            assertThat(render("값: {missing_col}", ResultFixture.ints("a", 1)))
                    .isEqualTo(ResultFixture.FAILED);
        }

        @Test
        @DisplayName("C2. 문법 오류")
        void syntaxError() {
            assertThat(render("값: {a +}", ResultFixture.ints("a", 1)))
                    .isEqualTo(ResultFixture.FAILED);
        }

        @Test
        @DisplayName("C3. 정의되지 않은 함수 호출")
        void unknownFunction() {
            assertThat(render("값: {open(\"/etc/passwd\")}", ResultFixture.ints("a", 1)))
                    .isEqualTo(ResultFixture.FAILED);
        }
    }

    // ===== [D] 0 나누기 =====

    @Nested
    @DisplayName("D. 0 나누기만 이유를 말해 준다")
    class DivisionByZero {

        @Test
        @DisplayName("D1. 리터럴 1/0")
        void literal() {
            assertThat(render("비율: {1/0}", ResultFixture.ints("a", 1)))
                    .isEqualTo(ResultFixture.DIVIDED_BY_ZERO);
        }

        @Test
        @DisplayName("D2. len(df)/0")
        void rowCountDividedByZero() {
            assertThat(render("비율: {len(df)/0}", ResultFixture.ints("a", 1)))
                    .isEqualTo(ResultFixture.DIVIDED_BY_ZERO);
        }
    }

    // ===== [E] 다중 테이블 =====

    @Nested
    @DisplayName("E. 표가 여럿일 때")
    class MultipleTables {

        private final Map<String, SqlResult> tables = ResultFixture.named(
                "T1", ResultFixture.column("x", ColumnType.INTEGER, 10, 20),
                "T2", ResultFixture.column("y", ColumnType.INTEGER, 1, 2));

        @Test
        @DisplayName("E1. 표 이름으로 직접 참조")
        void byTableName() {
            assertThat(render("{T1[\"x\"].sum()} + {T2[\"y\"].sum()}", tables)).isEqualTo("30 + 3");
        }

        @Test
        @DisplayName("E2. df['표.컬럼'] 참조")
        void byDottedKey() {
            assertThat(render("{df[\"T1.x\"].sum()} + {df[\"T2.y\"].sum()}", tables)).isEqualTo("30 + 3");
        }
    }

    // ===== [F] 엣지 =====

    @Nested
    @DisplayName("F. 엣지")
    class Edge {

        @Test
        @DisplayName("F1. 빈 템플릿")
        void empty() {
            assertThat(render("", ResultFixture.ints("a", 1))).isEmpty();
        }

        @Test
        @DisplayName("F2. 구멍 없는 리터럴")
        void literalOnly() {
            assertThat(render("안녕하세요", ResultFixture.ints("a", 1))).isEqualTo("안녕하세요");
        }

        @Test
        @DisplayName("F3. f\"…\" 마커를 벗긴다")
        void stripsMarker() {
            assertThat(render("f\"값: {a.iloc[0]}\"", ResultFixture.ints("a", 42))).isEqualTo("값: 42");
        }
    }
}
