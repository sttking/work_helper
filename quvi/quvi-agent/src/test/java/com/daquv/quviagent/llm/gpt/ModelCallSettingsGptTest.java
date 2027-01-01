package com.daquv.quviagent.llm.gpt;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.llmsetting.ModelCallSettings;
import com.daquv.quviagent.llmsetting.RegisteredModel;
import com.daquv.quviagent.llmsetting.RegisteredProvider;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — the call settings a System Admin registers on a model never break a gpt call: top-p and top-k are never
 * sent, and a temperature is left out while the model reasons.
 *
 * Rule: LLM-I23, LLM-I28
 */
class ModelCallSettingsGptTest {

    private final GptRequestBuilder builder = new GptRequestBuilder(new ObjectMapper());

    private static LlmConfig registered(ModelCallSettings settings) {
        RegisteredProvider provider = new RegisteredProvider("p", "OpenAI", "gpt", "https://api.openai.com/v1",
                Map.of("api_key", "k-gpt-0a1"), null, null);
        return LlmModels.configOf(new RegisteredModel("m", "gpt-6-luna", "gpt-6-luna", null, null, provider, settings));
    }

    @Test
    void topPAndTopKRegisteredOnAModelAreNotSentAndATemperatureYieldsToReasoning() {
        Map<String, Object> reasoning = builder.build(registered(new ModelCallSettings(0.7, 0.9, 40, null, "high",
                "high", null)), LlmRequest.ofUser("hi"), false);
        assertThat(reasoning).doesNotContainKeys("top_p", "top_k", "temperature");

        Map<String, Object> plain = builder.build(registered(new ModelCallSettings(0.7, 0.9, 40, null, null, null,
                null)), LlmRequest.ofUser("hi"), false);
        assertThat(plain).containsEntry("temperature", 0.7).doesNotContainKeys("top_p", "top_k");
    }
}
