package com.daquv.quviagent.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.vertex.VertexClient;
import org.junit.jupiter.api.Test;

/**
 * Purpose: boundary — LLM 연결 테스트 probe 지원 여부({@code supportsModelListing}) provider contract
 * 설정 화면의 "Test LLM" 은 모델 목록({@code GET …/models}) 조회를 1차 probe 로 쓰고, 미지원
 * provider 만 실제 호출 1회로 fallback 한다. 이 플래그가 어긋나면 (a) 목록이 없는 endpoint 를 치거나
 * (b) 토큰을 태우는 fallback 으로 조용히 되돌아간다. 네트워크 호출 없이 dispatch 만 검증.
 */
public class ModelListingSupportTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    private static LlmConfig config(String modelType, String url, String apiKey) {
        return LlmConfig.builder()
                .modelType(modelType).url(url).modelName("m").apiKey(apiKey)
                .temperature(0.1).maxTokens(1024).build();
    }

    @Test
    public void openAiCompatibleProvidersSupportListing() {
        assertThat(new LlmClient(config("vllm", "http://vllm:8000", null), TX).supportsModelListing()).isTrue();
        assertThat(new LlmClient(config("gpt", "https://api.openai.com/v1", "sk-x"), TX).supportsModelListing()).isTrue();
        assertThat(new LlmClient(config("openrouter", "https://openrouter.ai/api/v1", "or-x"), TX).supportsModelListing()).isTrue();
    }

    @Test
    public void claudeRequiresApiKeyForListing() {
        // Models API 는 x-api-key 필수 — 무인증 설정에서 목록을 치면 무조건 401 이라 fallback 이 맞다.
        assertThat(new LlmClient(config("claude", "https://api.anthropic.com/v1/messages", "sk-ant"), TX)
                .supportsModelListing()).isTrue();
        assertThat(new LlmClient(config("claude", "https://api.anthropic.com/v1/messages", null), TX)
                .supportsModelListing()).isFalse();
    }

    @Test
    public void geminiWithoutCredentialsDoesNotSupportListing() {
        // apiKey/jsonKeyFile 없음 → AuthType.NONE
        assertThat(new LlmClient(config("gemini", "https://generativelanguage.googleapis.com/v1beta", null), TX)
                .supportsModelListing()).isFalse();
        assertThat(new LlmClient(config("gemini", "https://generativelanguage.googleapis.com/v1beta", "AIza-x"), TX)
                .supportsModelListing()).isTrue();
    }

    @Test
    public void vertexShouldNotInheritVllmListing() {
        // VertexClient 는 VllmClient 상속 — override 를 빠뜨리면 managed endpoint 에 없는
        // /v1/models 를 치고, 그 실패가 연결 테스트 결과를 오염시킨다(상속 누수 함정).
        for (String modelType : new String[] {"vertex", "vertex-endpoint"}) {
            LlmConfig cfg = config(modelType, "https://endpoint.example.com", null);
            assertThat(new LlmClient(cfg, TX).supportsModelListing()).isFalse();
            assertThatThrownBy(() -> new VertexClient(cfg, TX).listModels())
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Test
    public void gptListsModelsButHasNoContextWindow() {
        // 두 플래그가 갈리는 유일한 provider — /v1/models 는 되지만 응답에 토큰 한도가 없다.
        // 같이 묶으면 gpt 가 매 turn 한도 없는 목록을 조회하거나(낭비) 연결 테스트가 ping 으로 후퇴한다.
        LlmClient gpt = new LlmClient(config("gpt", "https://api.openai.com/v1", "sk-x"), TX);
        assertThat(gpt.supportsModelListing()).isTrue();
        assertThat(gpt.supportsContextWindowFetch()).isFalse();
        assertThat(gpt.fetchContextWindow()).isEmpty();
    }

    @Test
    public void unknownModelTypeIsNeitherSupportedNorDispatched() {
        LlmClient client = new LlmClient(config("mystery", "https://x.example.com", null), TX);
        assertThat(client.supportsModelListing()).isFalse();
        assertThat(client.supportsContextWindowFetch()).isFalse();
        assertThat(client.fetchContextWindow()).isEmpty();
        assertThatThrownBy(client::listModels).isInstanceOf(IllegalArgumentException.class);
    }
}
