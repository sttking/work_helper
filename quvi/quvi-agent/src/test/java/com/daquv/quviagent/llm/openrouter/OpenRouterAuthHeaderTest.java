package com.daquv.quviagent.llm.openrouter;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — openrouter 의 채팅·stream 호출은 키가 있을 때만 {@code Authorization: Bearer} 를 싣는다. 키가 비면
 * 빈 Bearer 를 보내지 않는다(모델 목록 조회와 같은 규칙).
 *
 * Rule: LLM-A4
 */
class OpenRouterAuthHeaderTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    private OpenRouterClient client(String apiKey) {
        return new OpenRouterClient(LlmConfig.builder().url("https://openrouter.ai/api/v1").modelName("m")
                .modelType("openrouter").temperature(0.1).maxTokens(1024).apiKey(apiKey).build(), TX);
    }

    @Test
    void chatAndStreamCallsCarryBearerWhenKeyIsSet() {
        assertThat(client("k-123").buildHeaders(false)).containsEntry("Authorization", "Bearer k-123");
        assertThat(client("k-123").buildHeaders(true)).containsEntry("Authorization", "Bearer k-123")
                .containsEntry("Accept", "text/event-stream");
    }

    @Test
    void anEmptyKeyGetsNoAuthorizationHeader() {
        assertThat(client("").buildHeaders(false)).doesNotContainKey("Authorization");
        assertThat(client(null).buildHeaders(true)).doesNotContainKey("Authorization");
    }
}
