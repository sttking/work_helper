package com.daquv.quvi.agent.common;

import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.workflow.GenerationRequestFormatter;
import com.daquv.quvi.service.workflow.GenerationRequestParser;
import com.daquv.quvi.service.workflow.ParsedGenerationInput;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quvi.fixture.JsonMaps.listAt;
import static com.daquv.quvi.fixture.JsonMaps.mapAt;

/**
 * Purpose: invariant — `GenerationRequestFormatter` 와 `GenerationRequestParser` 의 **round-trip**
 *          (request → display text → request 복원). System / user / assistant / toolCalls
 *          모든 message type + OpenAI 호환 JSON 직렬화. **round-trip 깨지면 audit log /
 *          trace UI 의 시각화된 LLM 호출이 *실제로 LLM 에 보낸 내용* 과 일치 안 함** —
 *          운영자 디버깅 시 잘못된 mental model.
 *          페어 잠금: `GenerationRequestFormatterTest` (생산자 측).
 *          (CLAUDE.md `Testing > Test purpose`)
 */
public class GenerationRequestParserTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    @Test
    public void parse_SystemAndUserOnly_RestoresMessages() {
        String request = GenerationRequestFormatter.format("system content",
                List.of(
                        ConversationMessage.user("hello"),
                        ConversationMessage.assistant("hi there")),
                null, null, null);

        ParsedGenerationInput parsed = GenerationRequestParser.parse(request);

        assertThat(parsed.systemPrompt()).isEqualTo("system content");
        assertThat(parsed.messages()).hasSize(2);
        assertThat(parsed.messages().get(0).getRole()).isEqualTo("user");
        assertThat(parsed.messages().get(0).getContent()).isEqualTo("hello");
        assertThat(parsed.messages().get(1).getRole()).isEqualTo("assistant");
        assertThat(parsed.messages().get(1).getContent()).isEqualTo("hi there");
    }

    @Test
    public void parse_AssistantToolCalls_RestoresToolCallNameAndArguments() {
        ToolCall call = ToolCall.builder()
                .name("getModelData")
                .arguments(Map.of("modelName", "Companies", "limit", 10))
                .build();

        String request = GenerationRequestFormatter.format("sys",
                List.of(
                        ConversationMessage.user("question"),
                        ConversationMessage.assistantWithToolCalls(List.of(call), null),
                        ConversationMessage.toolResult("call-1", "{\"data\":\"result\"}")),
                null, null, null);

        ParsedGenerationInput parsed = GenerationRequestParser.parse(request);

        assertThat(parsed.messages()).hasSize(3);
        ConversationMessage assistant = parsed.messages().get(1);
        assertThat(assistant.getRole()).isEqualTo("assistant");
        assertThat(assistant.getToolCalls()).hasSize(1);
        ToolCall restored = assistant.getToolCalls().get(0);
        assertThat(restored.getName()).isEqualTo("getModelData");
        assertThat(restored.getArguments())
                .containsEntry("modelName", "Companies")
                .containsEntry("limit", 10);

        ConversationMessage tool = parsed.messages().get(2);
        assertThat(tool.getRole()).isEqualTo("tool");
        assertThat(tool.getToolCallId()).isEqualTo("call-1");
        assertThat(tool.getContent()).contains("result");
    }

    @Test
    public void parse_NullOrBlank_ReturnsEmpty() {
        ParsedGenerationInput nullCase = GenerationRequestParser.parse(null);
        assertThat(nullCase.systemPrompt()).isEmpty();
        assertThat(nullCase.messages()).isEmpty();

        ParsedGenerationInput blankCase = GenerationRequestParser.parse("   ");
        assertThat(blankCase.systemPrompt()).isEmpty();
        assertThat(blankCase.messages()).isEmpty();
    }

    @Test
    public void toMessagesJson_AddsAssistantTurnFromOutput() throws Exception {
        String request = GenerationRequestFormatter.format("sys",
                List.of(ConversationMessage.user("question")),
                null, null, null);
        String formatted = request;

        // LlmResponseFormatter style output: text-only
        String output = "{\"finishReason\":\"STOP\",\"content\":\"the answer\"}";

        String json = GenerationRequestParser.formattedToMessagesJson(formatted, output);

        List<Map<String, Object>> messages = MAPPER.readValue(json,
                new TypeReference<List<Map<String, Object>>>() {});
        assertThat(messages).hasSize(3);
        assertThat(messages.get(0).get("role")).isEqualTo("system");
        assertThat(messages.get(1).get("role")).isEqualTo("user");
        assertThat(messages.get(2).get("role")).isEqualTo("assistant");
        assertThat(messages.get(2).get("content")).isEqualTo("the answer");
    }

    @Test
    public void toMessagesJson_AssistantToolCallArgumentsSerializedAsString() throws Exception {
        String request = GenerationRequestFormatter.format(null,
                List.of(
                        ConversationMessage.user("q"),
                        ConversationMessage.assistantWithToolCalls(
                                List.of(ToolCall.builder()
                                        .name("doThing")
                                        .arguments(Map.of("flag", true))
                                        .build()),
                                null)),
                null, null, null);
        String formatted = request;

        String json = GenerationRequestParser.formattedToMessagesJson(formatted, null);

        List<Map<String, Object>> messages = MAPPER.readValue(json,
                new TypeReference<List<Map<String, Object>>>() {});
        Map<String, Object> assistant = messages.get(1);
        assertThat(assistant.get("role")).isEqualTo("assistant");
        List<Map<String, Object>> toolCalls = listAt(assistant, "tool_calls");
        assertThat(toolCalls).hasSize(1);
        Map<String, Object> tc = toolCalls.get(0);
        assertThat(tc.get("type")).isEqualTo("function");
        Map<String, Object> fn = mapAt(tc, "function");
        assertThat(fn.get("name")).isEqualTo("doThing");
        // arguments is a JSON-encoded string per OpenAI convention
        assertThat(fn.get("arguments")).isInstanceOf(String.class);
        assertThat((String) fn.get("arguments")).contains("\"flag\"").contains("true");
    }

    @Test
    public void toMessagesJson_OutputWithToolCalls_RenderedAsAssistantToolCalls() throws Exception {
        String request = GenerationRequestFormatter.format("sys",
                List.of(ConversationMessage.user("q")),
                null, null, null);
        String formatted = request;

        // LlmResponseFormatter style output with toolCalls
        String output = "{\"finishReason\":\"TOOL_CALLS\","
                + "\"toolCalls\":[{\"name\":\"runTest\",\"arguments\":{\"evalCaseIds\":[]}}]}";

        String json = GenerationRequestParser.formattedToMessagesJson(formatted, output);

        List<Map<String, Object>> messages = MAPPER.readValue(json,
                new TypeReference<List<Map<String, Object>>>() {});
        Map<String, Object> assistant = messages.get(messages.size() - 1);
        assertThat(assistant.get("role")).isEqualTo("assistant");
        List<Map<String, Object>> toolCalls = listAt(assistant, "tool_calls");
        assertThat(toolCalls).hasSize(1);
        Map<String, Object> fn = mapAt(toolCalls.get(0), "function");
        assertThat(fn.get("name")).isEqualTo("runTest");
        assertThat((String) fn.get("arguments")).contains("evalCaseIds");
    }

    @Test
    public void parse_MultilineUserContent_PreservesNewlines() {
        String request = GenerationRequestFormatter.format(null,
                List.of(ConversationMessage.user("line one\nline two\nline three")),
                null, null, null);

        ParsedGenerationInput parsed = GenerationRequestParser.parse(request);

        assertThat(parsed.messages()).hasSize(1);
        assertThat(parsed.messages().get(0).getContent())
                .isEqualTo("line one\nline two\nline three");
    }
}
