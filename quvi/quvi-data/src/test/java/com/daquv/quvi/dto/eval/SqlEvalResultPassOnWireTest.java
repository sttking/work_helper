package com.daquv.quvi.dto.eval;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — quvi-data 가 내보내는 결과 비교 JSON 의 {@code pass} 는 web_quvi 가 읽는 필드다.
 * {@code pass} 는 저장하지 않고 {@code verdict} 에서 계산하므로, JSON 에서 빠지거나 {@code verdict} 와 어긋나면 안 된다.
 */
@DisplayName("결과 비교 JSON 의 pass 는 verdict 에서 나오고 따로 놀지 않는다")
class SqlEvalResultPassOnWireTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    @Test
    @DisplayName("다섯 판정 모두 JSON 의 pass 가 verdict == PASS 와 같다")
    void serializedPass_followsVerdict() throws Exception {
        List<SqlEvalResult> results = List.of(
                SqlEvalResult.pass(3, 3),
                SqlEvalResult.fail(SqlEvalResult.Category.ROW_COUNT, "행 수", 3, 5),
                SqlEvalResult.grainMismatch(Verdict.GrainDirection.PRED_FINER, "grain", 3, 9, List.of()),
                SqlEvalResult.rangeWider("ORDER_DT", "범위", 3, 5, List.of()),
                SqlEvalResult.undecidable(List.of(), "판정 불가", 3, 5));

        for (SqlEvalResult result : results) {
            JsonNode json = MAPPER.valueToTree(result);
            assertThat(json.has("pass")).as(result.getVerdict().name()).isTrue();
            assertThat(json.get("pass").asBoolean()).as(result.getVerdict().name())
                    .isEqualTo(result.getVerdict() == Verdict.PASS);
        }
    }

    @Test
    @DisplayName("사본을 만들어도 pass 는 verdict 를 따른다")
    void copies_keepPassInStepWithVerdict() {
        SqlEvalResult failed = SqlEvalResult.fail(SqlEvalResult.Category.COLUMN_MATCH, "값 다름", 3, 3)
                .withNormalizations(List.of("공백 제거"));
        SqlEvalResult passed = SqlEvalResult.pass(3, 3).withNormalizations(List.of("공백 제거"));

        assertThat(failed.isPass()).isFalse();
        assertThat(passed.isPass()).isTrue();
    }

    @Test
    @DisplayName("verdict 와 어긋난 pass 가 실린 JSON 을 읽어도 pass 는 verdict 를 따른다")
    void contradictoryPassInJson_isIgnoredOnRead() throws Exception {
        SqlEvalResult read = MAPPER.readValue("{\"pass\":true,\"verdict\":\"FAIL\"}", SqlEvalResult.class);

        assertThat(read.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(read.isPass()).isFalse();
    }
}
