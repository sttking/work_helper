package com.daquv.quviagent.llm.openrouter;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — OpenAI 계열 endpoint URL 은 입력 형식에 무관하게 provider 의 표준 형태로 수렴한다.
 * openrouter 는 OpenRouter 가 안내하는 {@code …/api/v1} 을 넣어도, 풀 경로를 넣어도 {@code …/api/v1/chat/completions} 로 나간다.
 */
class OpenRouterRequestUrlTest {

    private static final String CANONICAL = "https://openrouter.ai/api/v1/chat/completions";

    private static OpenRouterClient client(String url) {
        return new OpenRouterClient(LlmConfig.builder().url(url).modelName("m").modelType("openrouter")
                .temperature(0.1).maxTokens(1024).apiKey("k").build(), new LlmHttpTransport());
    }

    @Test
    void documentedBaseUrlConvergesToChatCompletions() {
        assertThat(client("https://openrouter.ai/api/v1").requestUrl()).isEqualTo(CANONICAL);
        assertThat(client("https://openrouter.ai/api/v1/").requestUrl()).isEqualTo(CANONICAL);
    }

    @Test
    void fullEndpointIsSentUnchanged() {
        assertThat(client(CANONICAL).requestUrl()).isEqualTo(CANONICAL);
    }
}
