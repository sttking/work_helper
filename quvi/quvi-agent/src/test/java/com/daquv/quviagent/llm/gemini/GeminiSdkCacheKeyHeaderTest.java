package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.google.genai.types.HttpOptions;

/**
 * Purpose: invariant — Service Account 로 인증하는 gemini 도 값을 {@code {cache_key}} 로 적은 header 에 요청의 cache 라우팅
 * 키를 싣고, 키가 없는 요청에는 그 header 를 싣지 않는다. key file 마다 하나인 SDK client 에는 자리표시자 글자가 실리지 않는다.
 *
 * Rule: LLM-I21
 */
class GeminiSdkCacheKeyHeaderTest {

    private final LlmConfig config = LlmConfig.builder().modelName("gemini-x").modelType("gemini").maxTokens(1024)
            .jsonKeyFile("/keys/sa.json")
            .customHeaders(Map.of("x-session-id", "{cache_key}", "X-Gateway-Key", "gw-1"))
            .build();
    private final GeminiSdkDelegate delegate = new GeminiSdkDelegate(config, null, new LlmHttpTransport());

    @Test
    void theClientCarriesTheFixedHeadersButNotThePlaceholder() {
        assertThat(GeminiSdkDelegate.clientHeaders(config)).containsExactly(Map.entry("X-Gateway-Key", "gw-1"));
    }

    @Test
    void aKeyedRequestCarriesItsKeyInThePlaceholderHeader() {
        LlmRequest keyed = request();
        keyed.setCacheKey("quvi-abc");

        assertThat(delegate.buildConfig(keyed).httpOptions()).get()
                .extracting(o -> o.headers().orElseThrow())
                .isEqualTo(Map.of("x-session-id", "quvi-abc"));
    }

    @Test
    void aRequestWithNoKeyCarriesNoSuchHeader() {
        assertThat(delegate.buildConfig(request()).httpOptions()).map(HttpOptions::headers).isEmpty();
    }

    private static LlmRequest request() {
        return LlmRequest.builder().systemPrompt("system").messages(List.of(LlmMessage.user("hello"))).build();
    }
}
