package com.daquv.quviagent.llm.config;

import com.daquv.quviagent.llm.config.LlmOverride;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — provider 를 바꾼 조정은 endpoint 도 같이 가져와야 한다. 바꾼 층이나 그 뒤 층이 url 을
 * 주지 않으면 앞 provider 의 주소로 새 provider 의 wire 를 보내지 않고 병합에서 거절한다.
 *
 * Rule: LLM-I6
 */
class ProviderSwitchEndpointTest {

    private static LlmConfig base(LlmOverride personal) {
        return LlmConfig.builder()
                .url("http://vllm:8002").modelName("qwen").modelType("vllm")
                .temperature(0.0).maxTokens(4096)
                .personalOverride(personal)
                .build();
    }

    private static LlmOverride node(String modelType, String url) {
        LlmOverride n = new LlmOverride();
        n.setModelType(modelType);
        n.setUrl(url);
        n.setModelName("node-모델");
        return n;
    }

    private static LlmOverride personal(String modelType, String url) {
        LlmOverride p = new LlmOverride();
        p.setModelType(modelType);
        p.setUrl(url);
        p.setModelName("개인-모델");
        return p;
    }

    @Test
    void nodeSwitchingProviderWithoutUrl_isRefused() {
        assertThatThrownBy(() -> NodeLlmConfigFactory.mergeConfig(base(null), node("gpt", null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("vllm → gpt");
    }

    @Test
    void nodeSwitchingProviderWithItsUrl_goesToThatUrl() {
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base(null), node("gpt", "https://api.openai.com"));

        assertThat(merged.getModelType()).isEqualTo("gpt");
        assertThat(merged.getUrl()).isEqualTo("https://api.openai.com");
    }

    /** 같은 provider 를 다시 적은 것은 바꾼 것이 아니다 — 앞 층의 주소를 그대로 쓴다. */
    @Test
    void restatingTheSameProvider_keepsTheEarlierUrl() {
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base(null), node("VLLM", null));

        assertThat(merged.getUrl()).isEqualTo("http://vllm:8002");
    }

    /** node 의 모델 묶음이 이기므로 개인이 가져온 url 은 node 가 url 없이 바꾼 provider 를 덮지 못한다. */
    @Test
    void personalUrl_doesNotCoverANodeSwitch() {
        assertThatThrownBy(() -> NodeLlmConfigFactory.mergeConfig(
                base(personal("claude", "https://api.anthropic.com/v1/messages")), node("gpt", null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("vllm → gpt");
    }

    /** node 가 모델 칸을 정하지 않으면 개인이 바꾼 provider 가 남는다 — 그 층이 url 을 안 가져오면 거절. */
    @Test
    void personalSwitchingProviderWithoutUrl_isRefused() {
        LlmOverride onlyTemperature = new LlmOverride();
        onlyTemperature.setTemperature(0.2);

        assertThatThrownBy(() -> NodeLlmConfigFactory.mergeConfig(
                base(personal("claude", null)), onlyTemperature))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("vllm → claude");
    }

    /** managed vertex 는 url 을 쓰지 않는다 — location 으로 주소를 조립한다. */
    @Test
    void switchingToManagedVertexWithoutUrl_isAllowed() {
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base(null), node("vertex", null));

        assertThat(merged.getModelType()).isEqualTo("vertex");
    }
}
