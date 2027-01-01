package com.daquv.quviagent.llm.vllm;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.store.StoredMessages;
import com.daquv.quviagent.llm.common.OpenAiStreamAccumulator;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;

/**
 * Purpose: boundary — Chat Completions 응답의 생각이 다음 요청의 같은 assistant 메시지에, 받은 field 이름 그대로 실려
 * 나간다. 지금 tool loop 것뿐 아니라 앞선 turn 것도 — DeepSeek 은 tools 요청에서 이전 생각이 빠지면 400 이고, Qwen 의
 * chat template 은 받은 생각을 그리지 않으면 빈 칸을 그린다. 받지 않은 생각은 싣지 않는다.
 *
 * Rule: LLM-C9
 */
class ReasoningRoundTripTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final VllmResponseParser parser = new VllmResponseParser(objectMapper);
    private final VllmRequestBuilder builder = new VllmRequestBuilder(objectMapper);

    private LlmConfig config() {
        return LlmConfig.builder().url("").modelName("Qwen/Qwen3.8").modelType("vllm")
                .temperature(0.1).maxTokens(1024).build();
    }

    private LlmResponse parse(String reasoningKey, String thought) throws Exception {
        String body = """
                {"choices":[{"finish_reason":"tool_calls","index":0,"message":{"role":"assistant","%s":"%s",
                "tool_calls":[{"function":{"arguments":"{\\"sql\\":\\"SELECT 1\\"}","name":"ExecuteSql"},
                "id":"call-a","type":"function"}]}}]}
                """.formatted(reasoningKey, thought);
        return parser.parseStructured(objectMapper.readValue(body, VllmResponseDto.class), body);
    }

    private List<Map<String, Object>> send(List<LlmMessage> messages) throws Exception {
        return listAt(builder.buildStructuredRequest(config(), LlmRequest.builder().messages(messages).build()),
                "messages");
    }

    @Test
    void reasoningIsSentBackUnderTheFieldItCameIn() throws Exception {
        Map<String, Object> vllm = send(List.of(parse("reasoning", "read t1 first").toAssistantMessage())).get(0);
        assertThat(vllm).containsEntry("reasoning", "read t1 first").doesNotContainKey("reasoning_content");

        Map<String, Object> deepseek = send(List.of(parse("reasoning_content", "read t1 first").toAssistantMessage())).get(0);
        assertThat(deepseek).containsEntry("reasoning_content", "read t1 first").doesNotContainKey("reasoning");
    }

    @Test
    void streamedReasoningIsSentBack() throws Exception {
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "vllm", c -> {});
        acc.feed("{\"choices\":[{\"delta\":{\"reasoning\":\"read \"}}]}");
        acc.feed("{\"choices\":[{\"delta\":{\"reasoning\":\"t1 first\"}}]}");
        acc.feed("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call-a\",\"function\":"
                + "{\"name\":\"ExecuteSql\",\"arguments\":\"{}\"}}]},\"finish_reason\":\"tool_calls\"}]}");

        Map<String, Object> sent = send(List.of(acc.finish(true).toAssistantMessage())).get(0);

        assertThat(sent).containsEntry("reasoning", "read t1 first");
    }

    @Test
    void anEarlierTurnsReasoningIsSentBackToo() throws Exception {
        LlmMessage earlierTurn = parse("reasoning", "earlier").toAssistantMessage();
        LlmMessage currentLoop = parse("reasoning", "current").toAssistantMessage();

        List<Map<String, Object>> sent = send(List.of(
                LlmMessage.user("q1"), earlierTurn, LlmMessage.toolResult("call-a", "1"),
                LlmMessage.user("q2"), currentLoop, LlmMessage.toolResult("call-a", "1")));

        assertThat(sent.get(1)).containsEntry("reasoning", "earlier");
        assertThat(sent.get(4)).containsEntry("reasoning", "current");
    }

    @Test
    void reasoningSurvivesAStoredConversation() throws Exception {
        LlmMessage stored = StoredMessages.deserialize(
                StoredMessages.serialize(List.of(parse("reasoning_content", "kept").toAssistantMessage()))).get(0);

        assertThat(send(List.of(stored)).get(0)).containsEntry("reasoning_content", "kept");
    }

    @Test
    void thinkingNotReceivedOnThisWireIsNotSent() throws Exception {
        LlmMessage fromClaude = LlmMessage.assistantWithThinking(
                List.of(ToolCall.builder().id("call-a").name("ExecuteSql").arguments(Map.of()).build()),
                null, "claude thinking", "sig");
        String body = """
                {"choices":[{"finish_reason":"stop","index":0,"message":{"role":"assistant","content":"done"}}]}
                """;
        LlmMessage noThought = parser.parseStructured(objectMapper.readValue(body, VllmResponseDto.class), body)
                .toAssistantMessage();

        List<Map<String, Object>> sent = send(List.of(fromClaude, noThought));

        assertThat(sent.get(0)).doesNotContainKeys("reasoning", "reasoning_content");
        assertThat(sent.get(1)).doesNotContainKeys("reasoning", "reasoning_content");
    }
}
