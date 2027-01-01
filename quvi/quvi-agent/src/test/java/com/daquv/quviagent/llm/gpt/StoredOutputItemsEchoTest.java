package com.daquv.quviagent.llm.gpt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.store.StoredMessages;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 저장했다 꺼낸 대화의 gpt assistant 턴은 그 턴이 받은 output item(암호화된 추론·phase)을 그대로 되돌려,
 * 꺼낸 대화로 만든 요청이 저장 전 대화로 만든 요청과 같다. 그 item 을 낸 model 과 다른 model 의 요청에는 item 없이 글과 호출로만
 * 간다.
 * (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: LLM-I8
 */
class StoredOutputItemsEchoTest {

    private final GptRequestBuilder builder = new GptRequestBuilder(new ObjectMapper());

    private static LlmConfig config(String model) {
        return LlmConfig.builder().url("https://api.openai.com/v1").modelName(model)
                .modelType("gpt").maxTokens(1024).build();
    }

    private static List<LlmMessage> conversation(String model) {
        ToolCall call = ToolCall.builder().id("call_1").name("AskData").arguments(Map.of("question", "q")).build();
        LlmMessage asked = LlmMessage.assistantWithToolCalls(List.of(call));
        asked.setRawProviderContent(new ResponsesOutputItems(List.of(
                Map.of("type", "reasoning", "id", "rs_1", "summary", List.of(), "encrypted_content", "enc-1"),
                Map.of("type", "function_call", "call_id", "call_1", "name", "AskData",
                        "arguments", "{\"question\":\"q\"}")), model));
        LlmMessage answered = LlmMessage.assistant("answer");
        answered.setRawProviderContent(new ResponsesOutputItems(List.of(
                Map.of("type", "reasoning", "id", "rs_2", "summary", List.of(), "encrypted_content", "enc-2"),
                Map.of("type", "message", "role", "assistant", "phase", "final_answer",
                        "content", List.of(Map.of("type", "output_text", "text", "answer")))), model));
        return List.of(LlmMessage.user("Q1"), asked, LlmMessage.toolResult("call_1", "rows"), answered,
                LlmMessage.user("Q2"));
    }

    private Object input(String model, List<LlmMessage> messages) {
        return builder.build(config(model), LlmRequest.builder().messages(messages).build(), false).get("input");
    }

    private static List<LlmMessage> storedAndRead(List<LlmMessage> messages) throws Exception {
        return StoredMessages.deserialize(StoredMessages.serialize(messages));
    }

    @Test
    void aConversationReadBackFromStorage_sendsTheSameInputAsBeforeItWasStored() throws Exception {
        List<LlmMessage> live = conversation("gpt-x");

        assertThat(input("gpt-x", storedAndRead(live))).isEqualTo(input("gpt-x", live));
        assertThat(input("gpt-x", storedAndRead(live)).toString()).contains("enc-1", "enc-2", "final_answer");
    }

    @Test
    void itemsOfAnotherModel_goAsTextAndCallsOnly() throws Exception {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sent = (List<Map<String, Object>>) input("gpt-y", storedAndRead(conversation("gpt-x")));

        assertThat(sent).extracting(item -> item.get("type"))
                .containsExactly("message", "function_call", "function_call_output", "message", "message");
        assertThat(sent.toString()).doesNotContain("enc-1", "enc-2");
    }
}
