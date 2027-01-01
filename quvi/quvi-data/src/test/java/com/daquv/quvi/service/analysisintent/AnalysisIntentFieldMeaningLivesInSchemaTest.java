package com.daquv.quvi.service.analysisintent;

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
 * Purpose: invariant — analysis_intent 의 intent 값이 각각 무엇을 뜻하는지(분석이 아님 포함)는 response format schema 의
 *          description 에 한 번만 산다. prompt 의 두 판은 그 뜻을 다시 적지 않고 고르는 판단만 싣는다.
 *
 * Rule: RF-C3
 */
class AnalysisIntentFieldMeaningLivesInSchemaTest {

    private static final List<String> PROMPTS = List.of(
            "seed/prompts/analysis_intent.system.prompt", "seed/prompts/en/analysis_intent.system.prompt");

    // intent 값의 뜻을 prompt 에 다시 적을 때 생기는 절 제목과 표지
    private static final List<String> FIELD_MEANING_MARKERS = List.of(
            "## Intents", "## Is it an analysis", "## 의도", "## 분석인가",
            "not_analysis:", "analysis:", "분석이 아님(not_analysis)", "분석(analysis)",
            "Compare A and B", "A 와 B 비교해줘", "side by side", "나란히",
            "whether reading the result answers it", "결과를 읽기만 하면 답이 되는지");

    @Test
    void seededSchemaDescribesEveryIntentValue() throws IOException {
        JsonNode intent = schema().at("/properties/intent");

        String description = intent.at("/description").asText();
        assertThat(intent.at("/enum")).isNotEmpty();
        for (JsonNode value : intent.at("/enum")) {
            assertThat(description).contains(value.asText() + ":");
        }
    }

    @Test
    void promptsDoNotRestateTheFieldMeaning() throws IOException {
        for (String path : PROMPTS) {
            assertThat(read(path)).as(path).doesNotContain(FIELD_MEANING_MARKERS.toArray(String[]::new));
        }
    }

    private static JsonNode schema() throws IOException {
        return JsonMappers.DEFAULT.readTree(SeedManifest.readSeededResponseFormatSchema("analysis_intent").orElseThrow());
    }

    private static String read(String path) throws IOException {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
