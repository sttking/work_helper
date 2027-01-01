package com.daquv.quviagent.llm.vllm;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import org.junit.jupiter.api.Test;

/**
 * Purpose: incident — 2026-10-13 quvi_llm_key.json 의 vllm 항목에 api_key 를 넣어도 채팅 호출에
 * Authorization 이 실리지 않아, 키를 요구하는 vLLM 서버에 연결 테스트(/models)만 통과하고 실제 질문은 401 이 났다.
 *
 * Rule: LLM-A4, LLM-A7
 */
class VllmAuthHeaderTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    private VllmClient client(String apiKey) {
        return new VllmClient(LlmConfig.builder().url("http://vllm:8000").modelName("m").modelType("vllm")
                .temperature(0.1).maxTokens(1024).apiKey(apiKey).build(), TX);
    }

    @Test
    void chatCallCarriesBearerWhenKeyIsSet() {
        assertThat(client("k-123").buildHeaders(false)).containsEntry("Authorization", "Bearer k-123");
        assertThat(client("k-123").buildHeaders(true)).containsEntry("Authorization", "Bearer k-123");
    }

    @Test
    void keylessServerGetsNoAuthorizationHeader() {
        assertThat(client("").buildHeaders(false)).doesNotContainKey("Authorization");
        assertThat(client(null).buildHeaders(false)).doesNotContainKey("Authorization");
    }
}
