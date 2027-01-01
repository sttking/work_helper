package com.daquv.quviagent.llm.claude;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.llmsetting.ModelCallSettings;
import com.daquv.quviagent.llmsetting.RegisteredModel;
import com.daquv.quviagent.llmsetting.RegisteredProvider;

/**
 * invariant — the call settings a System Admin registers on a model never break a claude call: a value the model's
 * generation refuses (temperature, a thinking budget as `budget_tokens`, top-p, top-k) is left out of the request and
 * what the generation takes still goes.
 *
 * Rule: LLM-I17, LLM-I23, LLM-I28
 */
class ModelCallSettingsClaudeTest {

    private final ClaudeRequestBuilder builder = new ClaudeRequestBuilder();

    private static LlmConfig registered(String modelName, ModelCallSettings settings) {
        RegisteredProvider provider = new RegisteredProvider("p", "Claude", "claude",
                "https://api.anthropic.com/v1/messages", Map.of("api_key", "k-claude-0a1"), null, null);
        return LlmModels.configOf(new RegisteredModel("m", modelName, modelName, null, null, provider, settings));
    }

    @Test
    void anAdaptiveOnlyModelTakesNeitherTheRegisteredSamplingNorABudgetAndStillThinks() {
        ModelCallSettings settings = new ModelCallSettings(0.7, 0.9, 40, 2000, null, "high", null);

        Map<String, Object> body = builder.buildStructuredRequest(registered("claude-opus-4-7", settings),
                LlmRequest.ofUser("hi"));

        assertThat(body).doesNotContainKeys("temperature", "top_p", "top_k");
        assertThat(body.get("thinking")).asString().contains("adaptive").doesNotContain("budget_tokens");
    }

    @Test
    void anOlderModelKeepsTheRegisteredTemperatureAndNeverGetsTopPOrTopK() {
        ModelCallSettings settings = new ModelCallSettings(0.7, 0.9, 40, null, null, null, null);

        Map<String, Object> body = builder.buildStructuredRequest(registered("claude-sonnet-4-6", settings),
                LlmRequest.ofUser("hi"));

        assertThat(body).containsEntry("temperature", 0.7).doesNotContainKeys("top_p", "top_k");
    }
}
