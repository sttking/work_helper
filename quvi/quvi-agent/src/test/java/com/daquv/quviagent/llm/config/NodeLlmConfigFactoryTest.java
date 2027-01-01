package com.daquv.quviagent.llm.config;

import com.daquv.quviagent.llm.config.LlmOverride;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — NodeLlmConfigFactory.mergeConfig 의 override→base fallback 동작.
 *          특히 per-node `url` override 는 base.url 을 대체하되, 미설정이면 base 를 유지한다.
 *          (node 별로 다른 provider endpoint 를 지정하기 위한 필드 — credentials 파일은 provider
 *          별 인증만 보유하고 url 은 갖지 않으므로 endpoint 는 node 가 직접 준다.)
 */
public class NodeLlmConfigFactoryTest {

    private static LlmConfig baseConfig() {
        return LlmConfig.builder()
                .url("http://vllm:8002")
                .modelName("cyankiwi/Qwen3-Coder-30B-A3B-Instruct-AWQ-4bit")
                .modelType("vllm")
                .temperature(0.0)
                .maxTokens(4096)
                .build();
    }

    @Test
    @DisplayName("override.url 이 있으면 base.url 을 대체한다")
    public void mergeConfig_overrideUrl_replacesBaseUrl() {
        // Given
        LlmConfig base = baseConfig();
        LlmOverride override = new LlmOverride();
        override.setUrl("https://generativelanguage.googleapis.com/v1beta/models/gemini:generateContent");

        // When
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base, override);

        // Then
        assertThat(merged.getUrl())
                .isEqualTo("https://generativelanguage.googleapis.com/v1beta/models/gemini:generateContent");
        // 나머지는 base 유지
        assertThat(merged.getModelName()).isEqualTo(base.getModelName());
        assertThat(merged.getModelType()).isEqualTo(base.getModelType());
    }

    @Test
    @DisplayName("override.url 이 없으면 base.url 을 유지한다")
    public void mergeConfig_overrideUrlNull_keepsBaseUrl() {
        // Given
        LlmConfig base = baseConfig();
        LlmOverride override = new LlmOverride();
        override.setModelName("some-other-model");

        // When
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base, override);

        // Then
        assertThat(merged.getUrl()).isEqualTo(base.getUrl());
        assertThat(merged.getModelName()).isEqualTo("some-other-model");
    }

    @Test
    @DisplayName("url 은 credentials 재로드와 독립 — modelType 안 바뀌어도 url 만 적용된다")
    public void mergeConfig_overrideUrlOnly_appliedWithCredentialsKept() {
        // Given: modelType 동일, url 만 다른 endpoint 로 지정 (credential 재로드 트리거 안 됨)
        LlmConfig base = baseConfig();
        LlmOverride override = new LlmOverride();
        override.setUrl("http://vllm-secondary:8003");

        // When
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base, override);

        // Then
        assertThat(merged.getUrl()).isEqualTo("http://vllm-secondary:8003");
        assertThat(merged.getModelType()).isEqualTo(base.getModelType());
        assertThat(merged.getApiKey()).isEqualTo(base.getApiKey());
    }

    @Test
    @DisplayName("context window 는 node override 없이 base(전역) 값이 merge 결과로 그대로 통과한다")
    public void mergeConfig_contextWindow_passesThroughFromBase() {
        // Given — context window 는 전역(LlmSettings)에서만 설정되고 node override 대상이 아니다.
        //         다른 필드를 override 해도 base 의 window 가 결과에 보존되어야 한다.
        LlmConfig base = LlmConfig.builder()
                .url("http://vllm:8002").modelName("gemma").modelType("vllm").temperature(0.0).maxTokens(4096)
                .thinkingBudget(0).verbosity("medium").effortLevel("medium").apiKey("").jsonKeyFile("").customHeaders(null).streamingDefault(false)
                .parallelToolCalls(null).vertexLocation("").contextWindowTokens(32768)
                .build();
        LlmOverride override = new LlmOverride();
        override.setModelName("some-other-model");

        // When
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base, override);

        // Then
        assertThat(merged.getContextWindowTokens()).isEqualTo(32768);
        assertThat(merged.getModelName()).isEqualTo("some-other-model");
    }

    @Test
    @DisplayName("override 가 비어있으면 base 를 그대로 반환한다")
    public void mergeConfig_emptyOverride_returnsBaseUnchanged() {
        // Given
        LlmConfig base = baseConfig();

        // When
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base, new LlmOverride());

        // Then — hasAnyOverride()==false 이므로 base 인스턴스 그대로
        assertThat(merged).isSameAs(base);
    }

    // 앞 provider 의 키가 새 provider 로 나가면 안 된다 (#2944)
    @Test
    @DisplayName("provider 를 바꾸는 조정은 앞 provider 의 키·서비스 계정·리전을 잇지 않는다")
    public void mergeConfig_providerSwitch_dropsPreviousCredentials() {
        LlmConfig base = LlmConfig.builder()
                .url("https://aiplatform.googleapis.com").modelName("gemini").modelType("vertex")
                .temperature(0.0).maxTokens(4096)
                .apiKey("sk-previous").jsonKeyFile("/secrets/vertex-sa.json").vertexLocation("us-central1")
                .build();
        LlmOverride override = new LlmOverride();
        override.setModelType("gpt");
        override.setUrl("https://api.openai.com");

        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base, override);

        assertThat(merged.getModelType()).isEqualTo("gpt");
        assertThat(merged.getApiKey()).isEmpty();
        assertThat(merged.getJsonKeyFile()).isEmpty();
        assertThat(merged.getVertexLocation()).isEmpty();
    }

    // 어느 층도 temperature 를 정하지 않았을 때만 "제품 기본값" 이다 — node 가 정하면 추론 모델에도 그 값이 나가야 한다
    @Test
    @DisplayName("node 가 temperature 를 정하면 기본값 표시가 꺼지고, 다른 것만 정하면 base 의 표시를 잇는다")
    public void mergeConfig_temperatureDefaulted_followsWhoSetIt() {
        LlmConfig base = baseConfig().toBuilder().temperatureDefaulted(true).build();

        LlmOverride setsTemperature = new LlmOverride();
        setsTemperature.setTemperature(0.6);
        LlmOverride setsMaxTokens = new LlmOverride();
        setsMaxTokens.setMaxTokens(2048);

        assertThat(NodeLlmConfigFactory.mergeConfig(base, setsTemperature).isTemperatureDefaulted()).isFalse();
        assertThat(NodeLlmConfigFactory.mergeConfig(base, setsMaxTokens).isTemperatureDefaulted()).isTrue();
    }

    @Test
    @DisplayName("top-p·top-k 는 항목마다 따로 얹힌다 — node 가 top-p 만 정하면 top-k 는 아래 층 값이다")
    public void mergeConfig_topPAndTopK_layerOneByOne() {
        LlmConfig base = baseConfig().toBuilder().topK(20).build();
        LlmOverride override = new LlmOverride();
        override.setTopP(0.8);

        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base, override);

        assertThat(merged.getTopP()).isEqualTo(0.8);
        assertThat(merged.getTopK()).isEqualTo(20);
        assertThat(baseConfig().getTopP()).as("어느 층도 정하지 않으면 비어 있다").isNull();
    }
}
