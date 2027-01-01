package com.daquv.quviagent.llm.openrouter;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.store.StoredMessages;
import com.daquv.quviagent.llm.common.OpenAiStreamAccumulator;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;

/**
 * Purpose: boundary — openrouter 응답의 {@code reasoning_details}(서명·암호문을 담은 구조화된 생각)는 다음 요청의 같은
 * assistant 메시지에 평문 생각과 함께, 받은 그대로 실린다. stream 으로 쪼개 온 항목은 모델이 낸 원래 항목 하나로 이어
 * 붙어야 서명이 맞는다.
 *
 * Rule: LLM-C10
 */
class OpenRouterReasoningDetailsRoundTripTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final OpenRouterResponseParser parser = new OpenRouterResponseParser(objectMapper);
    private final OpenRouterRequestBuilder builder = new OpenRouterRequestBuilder(objectMapper);

    private LlmConfig config() {
        return LlmConfig.builder().url("https://openrouter.ai/api/v1").modelName("anthropic/claude-sonnet-4.5")
                .modelType("openrouter").temperature(0.1).maxTokens(1024).build();
    }

    private Map<String, Object> send(LlmMessage message) throws Exception {
        return listAt(builder.buildStructuredRequest(config(), LlmRequest.builder().messages(List.of(message)).build()),
                "messages").get(0);
    }

    private LlmMessage parse() throws Exception {
        String body = """
                {"choices":[{"finish_reason":"tool_calls","index":0,"message":{"role":"assistant",
                "reasoning":"read t1 first",
                "reasoning_details":[
                  {"type":"reasoning.text","text":"read t1 first","signature":"sig-1","format":"anthropic-claude-v1","index":0},
                  {"type":"reasoning.encrypted","data":"ZW5j","format":"anthropic-claude-v1","index":1}],
                "tool_calls":[{"function":{"arguments":"{}","name":"ExecuteSql"},"id":"call-a","type":"function"}]}}]}
                """;
        return parser.parseStructured(objectMapper.readValue(body, VllmResponseDto.class), body).toAssistantMessage();
    }

    private static final List<Map<String, Object>> RECEIVED = List.of(
            Map.of("type", "reasoning.text", "text", "read t1 first", "signature", "sig-1",
                    "format", "anthropic-claude-v1", "index", 0),
            Map.of("type", "reasoning.encrypted", "data", "ZW5j", "format", "anthropic-claude-v1", "index", 1));

    @Test
    void reasoningDetailsAreSentBackUnchangedBesideThePlainThinking() throws Exception {
        Map<String, Object> sent = send(parse());

        assertThat(sent).containsEntry("reasoning", "read t1 first");
        assertThat(sent.get("reasoning_details")).isEqualTo(RECEIVED);
    }

    @Test
    void streamedPiecesJoinIntoTheItemsTheModelProduced() throws Exception {
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "openrouter", c -> {});
        acc.feed("""
                {"choices":[{"delta":{"reasoning":"read ","reasoning_details":[{"type":"reasoning.text","text":"read ",\
                "format":"anthropic-claude-v1","index":0}]}}]}""");
        acc.feed("""
                {"choices":[{"delta":{"reasoning":"t1 first","reasoning_details":[{"type":"reasoning.text",\
                "text":"t1 first","format":"anthropic-claude-v1","index":0}]}}]}""");
        acc.feed("""
                {"choices":[{"delta":{"reasoning_details":[{"type":"reasoning.text","text":"","signature":"sig-1",\
                "format":"anthropic-claude-v1","index":0},{"type":"reasoning.encrypted","data":"ZW5j",\
                "format":"anthropic-claude-v1","index":1}]}}]}""");
        acc.feed("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-a","function":{"name":"ExecuteSql",\
                "arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""");

        Map<String, Object> sent = send(acc.finish(true).toAssistantMessage());

        assertThat(sent).containsEntry("reasoning", "read t1 first");
        assertThat(sent.get("reasoning_details")).isEqualTo(RECEIVED);
    }

    @Test
    void reasoningDetailsSurviveAStoredConversation() throws Exception {
        LlmMessage stored = StoredMessages.deserialize(StoredMessages.serialize(List.of(parse()))).get(0);

        assertThat(send(stored).get("reasoning_details")).isEqualTo(RECEIVED);
    }

    @Test
    void aResponseWithoutReasoningDetailsSendsNone() throws Exception {
        String body = """
                {"choices":[{"finish_reason":"stop","index":0,"message":{"role":"assistant","content":"done",
                "reasoning":"plain only"}}]}
                """;
        LlmMessage plain = parser.parseStructured(objectMapper.readValue(body, VllmResponseDto.class), body)
                .toAssistantMessage();

        assertThat(send(plain)).containsEntry("reasoning", "plain only").doesNotContainKey("reasoning_details");
    }
}
