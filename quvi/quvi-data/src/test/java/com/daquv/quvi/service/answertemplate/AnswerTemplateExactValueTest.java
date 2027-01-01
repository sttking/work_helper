package com.daquv.quvi.service.answertemplate;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>답변 문장의 값은 정확히 세거나, 세지 못하면 값이 아니라 문장을 포기한다.</b>
 * 유한 십진으로 셀 수 있는 집계는 부동소수로 내려가지 않고, 정의되지 않는 집계는 결과표를 가리키는
 * 문구로 마감된다.
 *
 * <p>옛 경로는 이 둘을 다 어겼다 — 캐리어의 {@code BigDecimal} 이 JSON number 로 직렬화되며 이미
 * float64 로 뭉개졌고, 빈 결과의 평균은 {@code nan} 이 되어 문장에 실렸다.
 */
class AnswerTemplateExactValueTest {

    @Test
    @DisplayName("큰 금액의 합계가 float64 오차 없이 나온다")
    void decimalSumIsExact() {
        Map<String, SqlResult> tables =
                ResultFixture.decimals("amt", "1234567890123456.78", "1234567890123456.78");
        assertThat(ResultFixture.render("합계 {amt.sum():,.2f}원", tables))
                .isEqualTo("합계 2,469,135,780,246,913.56원");
    }

    @Test
    @DisplayName("소수 합계에 이진 부동소수 꼬리가 붙지 않는다")
    void decimalSumHasNoBinaryTail() {
        assertThat(ResultFixture.value("amt.sum()", ResultFixture.decimals("amt", "0.1", "0.2")))
                .isEqualTo("0.3");
    }

    @Test
    @DisplayName("나누어떨어지지 않는 평균도 정확한 십진이다")
    void meanIsExact() {
        assertThat(ResultFixture.value("amt.mean()", ResultFixture.decimals("amt", "1", "2")))
                .isEqualTo("1.5");
    }

    @Test
    @DisplayName("빈 결과의 평균은 문장이 아니라 실패한다 — 'nan원' 은 답이 아니다")
    void meanOfNothingIsNotAValue() {
        Map<String, SqlResult> tables = ResultFixture.one("amt", ColumnType.DECIMAL);
        String answer = ResultFixture.render("평균 금액은 {amt.mean():,.0f}원입니다", tables);
        assertThat(answer).isEqualTo(ResultFixture.FAILED);
        assertThat(answer).doesNotContain("nan");
    }

    @Test
    @DisplayName("소스가 부동소수인 컬럼만 근사로 남는다 — 근사 갈래를 우리가 만들지 않는다")
    void approximationOnlyComesFromTheSource() {
        assertThat(ResultFixture.value("ratio.sum()", ResultFixture.doubles("ratio", 0.1, 0.2)))
                .isEqualTo("0.30000000000000004");
    }
}
