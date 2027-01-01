package com.daquv.quviagent.llm.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * invariant — a conversation's model runs on quvi-data's defaults when the deployment states nothing: temperature 0.1 as a
 * default the provider's own recommendation may replace. An output limit left blank is not filled with a default: the
 * request carries none and the model's own stands — except Claude, whose request needs one.
 *
 * Rule: LLM-I29
 */
class AgentLlmDefaultsLikeQuviTest {

    @Test
    void anUnstatedTemperatureAndOutputLimitAreQuvisDefaults() {
        LlmConfig config = LlmConfigFactory.createLLMConfig(LlmSettings.builder().llmModelType("vllm")
                .llmUrl("http://127.0.0.1:1/v1").llmModelName("m").build(), null, null);

        assertThat(config.getTemperature()).isEqualTo(0.1);
        assertThat(config.isTemperatureDefaulted()).isTrue();
        assertThat(config.getMaxTokens()).isNull();
        assertThat(config.requestMaxTokens()).isNull();
    }

    @Test
    void claudeIsSentAnOutputLimitEvenWhenItIsBlankBecauseItsRequestNeedsOne() {
        LlmConfig config = LlmConfig.builder().url("https://api.anthropic.com/v1/messages").modelName("m")
                .modelType("claude").temperature(0.1).maxTokens(null).build();

        assertThat(config.getMaxTokens()).isNull();
        assertThat(config.requestMaxTokens()).isEqualTo(LlmSettings.CLAUDE_REQUIRED_MAX_TOKENS);
    }

    @Test
    void aStatedOutputLimitStandsAsStated() {
        LlmConfig config = LlmConfigFactory.createLLMConfig(LlmSettings.builder().llmModelType("vllm")
                .llmUrl("http://127.0.0.1:1/v1").llmModelName("m").llmMaxTokens(4096).build(), null, null);

        assertThat(config.getMaxTokens()).isEqualTo(4096);
    }
}
