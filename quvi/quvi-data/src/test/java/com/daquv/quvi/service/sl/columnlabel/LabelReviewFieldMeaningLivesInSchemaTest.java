package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — label_review 의 label field 뜻은 한 곳에만 산다. 저장된 label 이 이후 질문에서 무엇을 대신하는지는
 *          response format schema 의 description 에, 보류가 빈 label 이라는 대응은 prompt 의 두 판에만 있다.
 *
 * Rule: RF-C3
 */
class LabelReviewFieldMeaningLivesInSchemaTest {

    private static final List<String> PROMPTS = List.of(
            "seed/prompts/label_review.system.prompt", "seed/prompts/en/label_review.system.prompt");

    // 저장의 결과(이후 질문이 label 을 새로 짓지 않고 저장된 것을 쓴다)를 prompt 에 다시 적을 때 생기는 표현
    private static final List<String> CONSEQUENCE_MARKERS = List.of(
            "every later question", "instead of generating", "다음 질문마다", "새로 짓지 않고");

    // 보류 = 빈 label 의 대응. vLLM 의 gpt-oss 는 schema description 을 받지 못해 description 에만 두면 판정어를 label 에
    // 적는다(#7074) — 그래서 이 대응은 schema 가 아니라 prompt 에 둔다
    private static final List<String> VALUE_MAPPING_MARKERS = List.of("empty string", "빈 문자열");

    @Test
    void seededSchemaDescribesWhatASavedLabelDoes() throws IOException {
        JsonNode schema = JsonMappers.DEFAULT.readTree(
                SeedManifest.readSeededResponseFormatSchema("label_review").orElseThrow());

        assertThat(schema.at("/properties/columns/items/properties/label/description").asText())
                .contains("every later question")
                .doesNotContain("empty string");
    }

    @Test
    void promptsDoNotRestateWhatASavedLabelDoes() throws IOException {
        for (String path : PROMPTS) {
            assertThat(read(path)).as(path).doesNotContain(CONSEQUENCE_MARKERS.toArray(String[]::new));
        }
    }

    @Test
    void promptsStateThatHoldIsAnEmptyLabel() throws IOException {
        for (String path : PROMPTS) {
            assertThat(read(path)).as(path).containsAnyOf(VALUE_MAPPING_MARKERS.toArray(String[]::new));
        }
    }

    private static String read(String path) throws IOException {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
