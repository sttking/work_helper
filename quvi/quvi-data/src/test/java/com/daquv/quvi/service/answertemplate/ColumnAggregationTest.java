package com.daquv.quvi.service.answertemplate;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 빈 셀이 섞였을 때 집계가 무엇을 세는가.
 *
 * <p>{@code count()} 는 값이 있는 셀 수, {@code len()} 은 행 수다. 둘이 뒤바뀌어도 예외가 나지
 * 않고 <b>그럴듯한 다른 수</b>가 나가므로 여기서 붙잡는다.
 */
class ColumnAggregationTest {

    /** 값 셋 중 하나가 비어 있는 컬럼 — 행은 셋, 값은 둘. */
    private static Map<String, SqlResult> withHole() {
        return ResultFixture.one("v", ColumnType.INTEGER, 10, null, 20);
    }

    @Nested
    @DisplayName("빈 셀이 섞인 컬럼")
    class WithNulls {

        @Test
        void count_는_값이_있는_셀_수() {
            assertThat(ResultFixture.value("v.count()", withHole())).isEqualTo("2");
        }

        @Test
        void len_은_행_수() {
            assertThat(ResultFixture.value("len(v)", withHole())).isEqualTo("3");
            assertThat(ResultFixture.value("len(df)", withHole())).isEqualTo("3");
        }

        @Test
        void 합계는_빈_셀을_건너뛴다() {
            assertThat(ResultFixture.value("v.sum()", withHole())).isEqualTo("30");
        }

        @Test
        @DisplayName("평균의 분모는 행 수가 아니라 값의 수 — 30/3 이 아니라 30/2")
        void 평균의_분모() {
            assertThat(ResultFixture.value("v.mean()", withHole())).isEqualTo("15");
        }

        @Test
        @DisplayName("문장에 실린 값 목록은 빈 셀을 뺀다 — None 이 사용자 문장에 끼면 안 된다")
        void 값_목록() {
            assertThat(ResultFixture.value("v.tolist()", withHole())).isEqualTo("10, 20");
        }

        @Test
        @DisplayName("목록을 문장에 싣지 않고 셀 때는 빈 셀도 센다 — 행을 세는 표면이다")
        void 값_목록의_길이() {
            assertThat(ResultFixture.value("len(v.tolist())", withHole())).isEqualTo("3");
        }

        @Test
        void 빈_셀을_직접_가리키면_그대로_보인다() {
            assertThat(ResultFixture.value("v.iloc[1]", withHole())).isEqualTo("None");
        }

        @Test
        @DisplayName("부동소수 컬럼의 NaN 도 결측이다 — 소스가 빈 셀을 그렇게 실어 보낸다")
        void NaN() {
            Map<String, SqlResult> nan = ResultFixture.one("r", ColumnType.DOUBLE,
                    1.5d, Double.NaN, 2.5d);
            assertThat(ResultFixture.value("r.sum()", nan)).isEqualTo("4.0");
            assertThat(ResultFixture.value("r.count()", nan)).isEqualTo("2");
        }
    }

    @Nested
    @DisplayName("값이 하나도 없는 컬럼")
    class Empty {

        private final Map<String, SqlResult> empty = ResultFixture.one("v", ColumnType.INTEGER);
        private final Map<String, SqlResult> allNull =
                ResultFixture.one("v", ColumnType.INTEGER, new Object[]{null, null});

        @Test
        @DisplayName("합계는 0 — 세지 못한 것이 아니라 더할 것이 없는 것이다")
        void 합계는_0() {
            assertThat(ResultFixture.value("v.sum()", empty)).isEqualTo("0");
            assertThat(ResultFixture.value("v.sum()", allNull)).isEqualTo("0");
        }

        @Test
        void 개수는_0() {
            assertThat(ResultFixture.value("v.count()", empty)).isEqualTo("0");
            assertThat(ResultFixture.value("len(df)", empty)).isEqualTo("0");
            assertThat(ResultFixture.value("v.count()", allNull)).isEqualTo("0");
        }

        @Test
        @DisplayName("평균은 값이 아니다 — 0 으로도 nan 으로도 답하지 않는다")
        void 평균은_값이_아니다() {
            assertThat(ResultFixture.render("평균 {v.mean()}원", empty))
                    .isEqualTo(ResultFixture.FAILED);
            assertThat(ResultFixture.render("평균 {v.mean()}원", allNull))
                    .isEqualTo(ResultFixture.FAILED);
        }

        @Test
        void 값_목록은_빈_문자열() {
            assertThat(ResultFixture.value("v.tolist()", empty)).isEmpty();
        }
    }

    @Nested
    @DisplayName("값 목록을 문장에 늘어놓기")
    class NaturalList {

        @Test
        @DisplayName("다섯 이하는 전부 — 따옴표 없이 쉼표로만 잇는다")
        void 다섯_이하는_전부() {
            assertThat(ResultFixture.value("v.tolist()", ResultFixture.ints("v", 1, 2, 3, 4, 5)))
                    .isEqualTo("1, 2, 3, 4, 5");
            assertThat(ResultFixture.value("c.tolist()", ResultFixture.strings("c", "서울", "부산")))
                    .isEqualTo("서울, 부산");
        }

        @Test
        @DisplayName("다섯을 넘으면 앞 다섯만 보이고 전체 개수를 밝힌다 — 답변이 목록이 되면 안 읽힌다")
        void 다섯_초과는_접는다() {
            assertThat(ResultFixture.value("v.tolist()", ResultFixture.ints("v", 1, 2, 3, 4, 5, 6)))
                    .isEqualTo("1, 2, 3, 4, 5...등 6개");
        }

        @Test
        @DisplayName("접는 문구는 배포의 언어 판을 따른다 — 영어 판 배포의 답에 한국어가 끼지 않는다")
        void 접는_문구는_언어_판을_따른다() {
            assertThat(new AnswerTemplateRenderer("en")
                    .render("{v.tolist()}", ResultFixture.ints("v", 1, 2, 3, 4, 5, 6, 7)).text())
                    .isEqualTo("1, 2, 3, 4, 5 and 2 more");
        }
    }
}
