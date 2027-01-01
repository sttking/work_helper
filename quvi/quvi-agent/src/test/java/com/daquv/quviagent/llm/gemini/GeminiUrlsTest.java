package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Purpose: boundary — 운영자가 적은 Gemini 주소는 어떤 꼴이든 서버만 정하고, 부르는 모델은 늘 등록한 이름이다.
 *
 * Rule: LLM-I30
 */
class GeminiUrlsTest {

    @ParameterizedTest
    @ValueSource(strings = {"https://gw.example", "https://gw.example/", "https://gw.example/v1beta",
            "https://gw.example/v1beta/", "https://gw.example/v1beta/models",
            "https://gw.example/v1beta/models/written:generateContent",
            "https://gw.example/v1beta/models/written:streamGenerateContent?alt=sse"})
    void everyAcceptedFormCallsTheRegisteredModelOnTheSameServer(String url) {
        String model = "https://gw.example/v1beta/models/named";
        assertThat(GeminiUrls.generate(url, "named")).isEqualTo(model + ":generateContent");
        assertThat(GeminiUrls.stream(url, "named")).isEqualTo(model + ":streamGenerateContent?alt=sse");
        assertThat(GeminiUrls.countTokens(url, "named")).isEqualTo(model + ":countTokens");
        assertThat(GeminiUrls.modelUrl(url, "named")).isEqualTo(model);
        assertThat(GeminiUrls.models(url)).isEqualTo("https://gw.example/v1beta/models");
        assertThat(GeminiUrls.gatewayModels(url)).contains("https://gw.example/v1/models");
        assertThat(GeminiUrls.decisions(url)).isEqualTo("https://gw.example/v1beta/decisions");
    }

    @Test
    void whatStandsBeforeTheModelIsKeptAsWritten() {
        assertThat(GeminiUrls.generate("https://h/v1/models/a:generateContent", "b"))
                .isEqualTo("https://h/v1/models/b:generateContent");
        assertThat(GeminiUrls.generate("https://h/v1/publishers/google/models/a:generateContent", "b"))
                .isEqualTo("https://h/v1/publishers/google/models/b:generateContent");
        assertThat(GeminiUrls.generate("https://h/gemini", "b"))
                .isEqualTo("https://h/gemini/v1beta/models/b:generateContent");
    }

    @Test
    void theWrittenQueryStaysAndAltFollowsTheCall() {
        String url = "https://h/v1beta/models/a:streamGenerateContent?alt=sse&x=1";
        assertThat(GeminiUrls.generate(url, "b")).isEqualTo("https://h/v1beta/models/b:generateContent?x=1");
        assertThat(GeminiUrls.stream(url, "b")).isEqualTo("https://h/v1beta/models/b:streamGenerateContent?alt=sse&x=1");
    }

    @Test
    void aNameGivenWithItsPrefixIsNotPrefixedTwice() {
        assertThat(GeminiUrls.modelUrl("https://h", "models/b")).isEqualTo("https://h/v1beta/models/b");
    }
}
