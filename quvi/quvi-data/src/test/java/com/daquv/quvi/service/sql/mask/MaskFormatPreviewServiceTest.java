package com.daquv.quvi.service.sql.mask;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — Masking Format 미리보기의 입출력. 틀린 규칙은 예외가 아니라 {@code valid=false} 와 빈
 * 결과로 돌아오고, 예시 값은 앞의 50개만, 값마다 앞의 200자만 돌려 보며, null 값은 빈 문자열로 본다.
 */
class MaskFormatPreviewServiceTest {

    private final MaskFormatPreviewService service = new MaskFormatPreviewService();

    @Test
    void anInvalidRuleComesBackAsInvalidWithAReasonInsteadOfThrowing() {
        for (Object format : Arrays.asList(null, "NO_SUCH_PRESET", "{not json", Map.of("type", "UNKNOWN"))) {
            Map<String, Object> out = service.preview(format, List.of("홍길동"));

            assertThat(out.get("valid")).as(String.valueOf(format)).isEqualTo(false);
            assertThat((String) out.get("error")).as(String.valueOf(format)).isNotBlank();
            assertThat((List<?>) out.get("results")).as(String.valueOf(format)).isEmpty();
        }
    }

    @Test
    void onlyTheFirstFiftyValuesArePreviewed() {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            values.add("value" + i);
        }

        Map<String, Object> out = service.preview("HEAD_TAIL", values);

        assertThat(out.get("valid")).isEqualTo(true);
        assertThat(out.get("token")).isEqualTo("HEAD_TAIL");
        assertThat(results(out)).hasSize(50);
    }

    @Test
    void eachValueIsCutToItsFirstTwoHundredCharacters() {
        String value = "a".repeat(199) + "b" + "c".repeat(50);

        Map<String, Object> out = service.preview("HEAD_TAIL", List.of(value));

        assertThat(results(out).get(0).get("text")).isEqualTo("a" + "*".repeat(198) + "b");
    }

    @Test
    void aNullValueIsPreviewedAsAnEmptyString() {
        Map<String, Object> out = service.preview("NAME", Arrays.asList(null, "홍길동"));

        List<Map<String, Object>> results = results(out);
        assertThat(results).hasSize(2);
        assertThat(results.get(0).get("text")).isEqualTo("");
        assertThat((List<?>) results.get(0).get("segments")).isEmpty();
        assertThat(results.get(0).get("fellBack")).isEqualTo(false);
        assertThat(results.get(1).get("text")).isEqualTo("홍*동");
    }

    @Test
    void noValuesGiveAnEmptyResultForAValidRule() {
        Map<String, Object> out = service.preview("NAME", null);

        assertThat(out.get("valid")).isEqualTo(true);
        assertThat(results(out)).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> results(Map<String, Object> out) {
        return (List<Map<String, Object>>) out.get("results");
    }
}
