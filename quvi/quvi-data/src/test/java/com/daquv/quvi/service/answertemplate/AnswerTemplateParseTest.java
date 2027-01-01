package com.daquv.quvi.service.answertemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 템플릿 원문을 리터럴과 구멍으로 쪼개는 규칙.
 *
 * <p>여기가 틀리면 <b>표현식이 잘려서</b> 실패가 된다 — 예외는 나지만 원인이 표현식이 아니라
 * 쪼개기라는 것이 로그에 드러나지 않아 컬럼 이름을 의심하게 된다. 특히 {@code :} 와 {@code !} 는
 * 대괄호·따옴표 밖에서만 구분자다.
 */
class AnswerTemplateParseTest {

    private static final Map<String, SqlResult> T = ResultFixture.sample();

    private static String render(String template) {
        return ResultFixture.render(template, T);
    }

    @Nested
    @DisplayName("구멍의 세 조각 — 계산 / !변환 / :형식")
    class Splitting {

        @Test
        @DisplayName("콜론이 대괄호 안에 있으면 형식 지정자가 아니다 — 컬럼 이름의 일부다")
        void 대괄호_안의_콜론() {
            Map<String, SqlResult> odd = Map.of("Table1", new SqlResult(
                    List.of(new ColumnHeader("a:b", ColumnType.DECIMAL, 10, 2)),
                    List.<Object[]>of(new Object[]{new BigDecimal("1234.60")})));
            assertThat(ResultFixture.render("{df['Table1.a:b'].sum():,.0f}", odd)).isEqualTo("1,235");
        }

        @Test
        @DisplayName("문자열 안의 중괄호는 구멍을 닫지 않는다")
        void 문자열_안의_중괄호() {
            assertThat(render("{city.iloc[0] + '}'}")).isEqualTo("서울}");
        }

        @Test
        @DisplayName("!= 는 변환 지정자가 아니다")
        void 부등호() {
            assertThat(render("{1 != 2}")).isEqualTo("True");
        }

        @Test
        void 변환_지정자_셋() {
            assertThat(render("{cnt.sum()!s}")).isEqualTo("6");
            assertThat(render("{city.iloc[0]!r}")).isEqualTo("'서울'");
            assertThat(render("{city.iloc[0]!a}")).isEqualTo("'\\uc11c\\uc6b8'");
        }

        @Test
        @DisplayName("변환이 형식보다 먼저다 — 수에는 쓸 수 없는 형식이 문자열에는 통한다")
        void 변환이_먼저() {
            // !s 로 문자열이 된 뒤라 '.4' 는 자르기다. 순서가 반대면 수에 형식 문자 없는 정밀도라
            // 거절돼 실패했을 것이다.
            assertThat(render("{amt.iloc[0]!s:.4}")).isEqualTo("10.5");
            assertThat(render("{amt.iloc[0]:.4}")).isEqualTo(ResultFixture.FAILED);
        }

        @Test
        void 표현식_앞뒤_공백은_무시된다() {
            assertThat(render("{  cnt.sum()  }")).isEqualTo("6");
        }
    }

    @Nested
    @DisplayName("리터럴과 구멍의 배치")
    class Layout {

        @Test
        void 구멍이_여럿() {
            assertThat(render("합 {cnt.sum()} / 수 {len(df)} / 끝")).isEqualTo("합 6 / 수 3 / 끝");
        }

        @Test
        void 구멍이_붙어_있어도_된다() {
            assertThat(render("{cnt.iloc[0]}{cnt.iloc[1]}")).isEqualTo("12");
        }

        @Test
        void 구멍이_없으면_원문_그대로() {
            assertThat(render("안녕하세요")).isEqualTo("안녕하세요");
            assertThat(render("")).isEmpty();
        }

        @Test
        @DisplayName("짝 없는 닫는 중괄호는 리터럴로 남는다")
        void 짝없는_닫는_중괄호() {
            assertThat(render("끝} 입니다")).isEqualTo("끝} 입니다");
        }
    }

    @Nested
    @DisplayName("LLM 이 붙여 오는 껍데기")
    class LlmWrapping {

        @Test
        void f_마커를_벗긴다() {
            assertThat(render("f\"합 {cnt.sum()}\"")).isEqualTo("합 6");
            assertThat(render("f'합 {cnt.sum()}'")).isEqualTo("합 6");
        }

        @Test
        @DisplayName("f 로 시작해도 마커가 아니면 건드리지 않는다")
        void f로_시작하는_문장() {
            assertThat(render("figure {cnt.sum()}")).isEqualTo("figure 6");
        }

        @Test
        void 이중_중괄호를_축소한다() {
            assertThat(render("{{cnt.sum()}}")).isEqualTo("6");
        }

        @Test
        @DisplayName("삼중 이상도 하나로 — 프롬프트가 이중을 쓰라고 지시해 LLM 이 겹쳐 쓴다")
        void 삼중_중괄호() {
            assertThat(render("{{{cnt.sum()}}}")).isEqualTo("6");
        }
    }

    @Nested
    @DisplayName("쪼개기가 실패하는 자리")
    class Malformed {

        @Test
        void 닫히지_않은_중괄호() {
            assertThat(render("합 {cnt.sum()")).isEqualTo(ResultFixture.FAILED);
        }

        @Test
        void 빈_구멍() {
            assertThat(render("합 {}")).isEqualTo(ResultFixture.FAILED);
            assertThat(render("합 {   }")).isEqualTo(ResultFixture.FAILED);
        }

        @Test
        void 알_수_없는_변환_지정자() {
            assertThat(render("{cnt.sum()!q}")).isEqualTo(ResultFixture.FAILED);
            assertThat(render("{cnt.sum()!sr}")).isEqualTo(ResultFixture.FAILED);
        }

        @Test
        @DisplayName("한 구멍이 실패하면 문장 전체를 버린다 — 반쯤 채워진 답을 내보내지 않는다")
        void 부분_실패는_전체_실패() {
            assertThat(render("합 {cnt.sum()} / 평균 {nope}")).isEqualTo(ResultFixture.FAILED);
        }
    }
}
