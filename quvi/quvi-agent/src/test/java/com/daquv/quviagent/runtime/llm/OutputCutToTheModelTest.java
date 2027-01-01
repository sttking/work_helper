package com.daquv.quviagent.runtime.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfigFactory;
import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — a conversation asks the model for the output limit its registration states, but never for more than the model
 * takes: on a model whose window is smaller, the request that goes out carries the room the window leaves, and on a
 * larger window the stated limit goes out as it is. A model registered with no output limit is asked for none.
 *
 * Rule: LLM-I29
 */
class OutputCutToTheModelTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void aModelWithASmallerWindowIsAskedForNoMoreThanItHolds() throws Exception {
        try (LlmStub provider = new LlmStub()) {
            provider.modelsBody = "{\"data\":[{\"id\":\"small\",\"max_model_len\":16000}]}";

            Integer sent = maxTokensSent(provider, "small", 32_768);

            assertThat(sent).isLessThan(16_000).isGreaterThan(1_000);
        }
    }

    @Test
    void aModelWithALargeWindowIsAskedForTheStatedLimit() throws Exception {
        try (LlmStub provider = new LlmStub()) {
            provider.modelsBody = "{\"data\":[{\"id\":\"large\",\"max_model_len\":131072}]}";

            assertThat(maxTokensSent(provider, "large", 32_768)).isEqualTo(32_768);
        }
    }

    @Test
    void aModelWithNoStatedLimitIsAskedForNoneWhateverItsWindow() throws Exception {
        try (LlmStub provider = new LlmStub()) {
            provider.modelsBody = "{\"data\":[{\"id\":\"small\",\"max_model_len\":16000}]}";

            assertThat(maxTokensSent(provider, "small", null)).isNull();
        }
    }

    private static Integer maxTokensSent(LlmStub provider, String model, Integer stated) throws Exception {
        LlmClient client = new LlmClient(LlmConfigFactory.createLLMConfig(LlmSettings.builder().llmModelType("vllm")
                .llmUrl(provider.url()).llmModelName(model).llmMaxTokens(stated).build(), null, null), new LlmHttpTransport());
        List<LlmMessage> messages = new ArrayList<>(List.of(LlmMessage.user("hi")));
        try {
            client.callLLM("test", LlmRequest.builder().messages(messages).streaming(false).build(), null, null).join();
        } catch (RuntimeException ignored) {
            // the stub refuses the call; only the request it received matters
        }
        assertThat(provider.chatBodies).isNotEmpty();
        JsonNode body = JSON.readTree(provider.chatBodies.get(0));
        JsonNode sent = body.has("max_completion_tokens") ? body.get("max_completion_tokens") : body.get("max_tokens");
        return sent == null ? null : sent.asInt();
    }
}
