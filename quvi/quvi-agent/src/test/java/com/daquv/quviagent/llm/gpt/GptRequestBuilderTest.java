package com.daquv.quviagent.llm.gpt;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ResponseFormatDto;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;
import static com.daquv.quviagent.fixture.JsonMaps.mapAt;

/**
 * Purpose: boundary — {@code LlmRequest} → OpenAI Responses API 요청 body
 *
 * Rule: LLM-A5, LLM-C5, LLM-I8, LLM-I23, RF-I3, LLM-I29
 */
class GptRequestBuilderTest {

    private static final byte[] PNG_BYTES = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D};

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GptRequestBuilder builder = new GptRequestBuilder(objectMapper);
    private final GptResponseParser parser = new GptResponseParser(objectMapper);

    private static LlmConfig config(String effort) {
        return LlmConfig.builder().url("https://api.openai.com/v1").modelName("gpt-6-luna")
                .modelType("gpt").temperature(0.1).maxTokens(1024).effortLevel(effort).build();
    }

    private static ToolDefinition tool(String name) {
        return ToolDefinition.builder().name(name).description("run")
                .parameters(Map.of("type", "object")).build();
    }

    @Test
    void systemPromptGoesToInstructionsAndUserTextToInputText() {
        Map<String, Object> body = builder.build(config(null), LlmRequest.of("sys", "hi"), false);

        assertThat(body).containsEntry("model", "gpt-6-luna")
                .containsEntry("instructions", "sys")
                .containsEntry("max_output_tokens", 1024)
                .containsEntry("store", false)
                .doesNotContainKeys("stream", "messages", "include");
        List<Map<String, Object>> input = listAt(body, "input");
        assertThat(input).containsExactly(Map.of("type", "message", "role", "user",
                "content", List.of(Map.of("type", "input_text", "text", "hi"))));
    }

    @Test
    void streamFlagOnlyWhenStreaming() {
        assertThat(builder.build(config(null), LlmRequest.ofUser("hi"), true)).containsEntry("stream", true);
    }

    @Test
    void toolLoopTurnsBecomeFunctionCallItems() {
        ToolCall call = ToolCall.builder().id("call_1").name("ExecuteSql")
                .arguments(Map.of("sql", "SELECT 1")).build();
        LlmRequest request = LlmRequest.builder()
                .messages(List.of(
                        LlmMessage.user("q"),
                        LlmMessage.assistantWithToolCalls(List.of(call), "checking"),
                        LlmMessage.toolResult("call_1", "rows")))
                .tools(List.of(tool("ExecuteSql")))
                .build();

        List<Map<String, Object>> input = listAt(builder.build(config(null), request, false), "input");

        assertThat(input).hasSize(4);
        assertThat(input.get(1)).isEqualTo(Map.of("type", "message", "role", "assistant",
                "content", List.of(Map.of("type", "output_text", "text", "checking"))));
        assertThat(input.get(2)).isEqualTo(Map.of("type", "function_call", "call_id", "call_1",
                "name", "ExecuteSql", "arguments", "{\"sql\":\"SELECT 1\"}"));
        assertThat(input.get(3)).isEqualTo(Map.of("type", "function_call_output", "call_id", "call_1",
                "output", "rows"));
    }

    @Test
    void reasoningItemsFromTheResponseAreReplayedInPlaceOnTheNextRequest() throws Exception {
        // Given — 앞 turn 응답: reasoning → commentary message → reasoning → function_call 순서
        String body = """
                {"status":"completed","output":[
                  {"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"enc-1"},
                  {"type":"message","id":"msg_1","role":"assistant","status":"completed","phase":"commentary",
                   "content":[{"type":"output_text","text":"looking","annotations":[]}]},
                  {"type":"reasoning","id":"rs_2","summary":[{"type":"summary_text","text":"plan"}],
                   "encrypted_content":"enc-2"},
                  {"type":"function_call","id":"fc_1","call_id":"call_1","name":"ExecuteSql",
                   "arguments":"{\\"sql\\":\\"SELECT 1\\"}","status":"completed"}]}
                """;
        LlmResponse previous = parser.parse(objectMapper.readTree(body), body);

        // When — 그 응답을 이력에 싣고 다음 요청을 조립하면
        LlmRequest request = LlmRequest.builder()
                .messages(List.of(LlmMessage.user("q"), previous.toAssistantMessage(),
                        LlmMessage.toolResult("call_1", "rows")))
                .tools(List.of(tool("ExecuteSql")))
                .build();
        List<Map<String, Object>> input = listAt(builder.build(config("high"), request, false), "input");

        // Then — 받은 순서 그대로, reasoning 의 encrypted_content 와 message 의 phase 가 남는다
        assertThat(input).extracting(item -> item.get("type")).containsExactly(
                "message", "reasoning", "message", "reasoning", "function_call", "function_call_output");
        assertThat(input.get(1)).containsEntry("encrypted_content", "enc-1");
        assertThat(input.get(2)).containsEntry("phase", "commentary");
        assertThat(input.get(3)).containsEntry("id", "rs_2").containsEntry("encrypted_content", "enc-2");
        assertThat(input.get(4)).containsEntry("call_id", "call_1")
                .containsEntry("arguments", "{\"sql\":\"SELECT 1\"}");
    }

    @Test
    void replayDropsAFunctionCallTheHistoryNoLongerHas() throws Exception {
        String body = """
                {"status":"completed","output":[
                  {"type":"function_call","call_id":"call_1","name":"A","arguments":"{}"},
                  {"type":"function_call","call_id":"call_2","name":"B","arguments":"{}"}]}
                """;
        LlmMessage assistant = parser.parse(objectMapper.readTree(body), body).toAssistantMessage();
        assistant.setToolCalls(List.of(assistant.getToolCalls().get(1)));

        List<Map<String, Object>> input = listAt(builder.build(config(null),
                LlmRequest.builder().messages(List.of(assistant)).build(), false), "input");

        assertThat(input).extracting(item -> item.get("call_id")).containsExactly("call_2");
    }

    @Test
    void imagesBecomeInputImageDataUrls() {
        LlmMessage msg = LlmMessage.userMultimodal(List.<LlmContent>of(
                TextPart.of("what do you see"), ImagePart.ofBytes("image/png", PNG_BYTES)));

        List<Map<String, Object>> input = listAt(
                builder.build(config(null), LlmRequest.builder().messages(List.of(msg)).build(), false), "input");

        List<Map<String, Object>> content = listAt(input.get(0), "content");
        assertThat(content).containsExactly(
                Map.of("type", "input_text", "text", "what do you see"),
                Map.of("type", "input_image", "detail", "auto",
                        "image_url", "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG_BYTES)));
    }

    @Test
    void responseFormatBecomesStrictJsonSchemaTextFormat() {
        LlmRequest request = LlmRequest.ofUser("q");
        request.setResponseFormat(ResponseFormatDto.builder().name("out").schema(Map.of("type", "object")).build());

        Map<String, Object> text = mapAt(builder.build(config(null), request, false), "text");

        assertThat(text).isEqualTo(Map.of("format", Map.of("type", "json_schema", "name", "out",
                "schema", Map.of("type", "object"), "strict", true)));
    }

    @Test
    void verbosityIsSentOnlyWhenSet() {
        LlmConfig withVerbosity = LlmConfig.builder().url("https://api.openai.com/v1").modelName("m")
                .modelType("gpt").temperature(0.1).maxTokens(1024).verbosity("low").build();

        assertThat(mapAt(builder.build(withVerbosity, LlmRequest.ofUser("q"), false), "text"))
                .isEqualTo(Map.of("verbosity", "low"));
        assertThat(builder.build(config(null), LlmRequest.ofUser("q"), false)).doesNotContainKey("text");
    }

    @Test
    void toolsAreFlatNonStrictFunctions() {
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("q")))
                .tools(List.of(tool("ExecuteSql"))).parallelToolCalls(false).build();

        Map<String, Object> body = builder.build(config(null), request, false);

        assertThat(listAt(body, "tools")).containsExactly(Map.of("type", "function", "name", "ExecuteSql",
                "description", "run", "parameters", Map.of("type", "object"), "strict", false));
        assertThat(body).containsEntry("parallel_tool_calls", false).doesNotContainKey("tool_choice");
    }

    @Test
    void toolChoiceVariants() {
        assertThat(toolChoice(ToolChoice.AUTO)).isEqualTo("auto");
        assertThat(toolChoice(ToolChoice.REQUIRED)).isEqualTo("required");
        assertThat(toolChoice(ToolChoice.NONE)).isEqualTo("none");
        assertThat(toolChoice(ToolChoice.specific("ExecuteSql")))
                .isEqualTo(Map.of("type", "function", "name", "ExecuteSql"));
    }

    private Object toolChoice(ToolChoice choice) {
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("q")))
                .tools(List.of(tool("ExecuteSql"))).toolChoice(choice).build();
        return builder.build(config(null), request, false).get("tool_choice");
    }

    @Test
    void reasoningEffortReplacesTemperatureUnlessItIsNone() {
        Map<String, Object> noEffort = builder.build(config(null), LlmRequest.ofUser("q"), false);
        assertThat(noEffort).containsEntry("temperature", 0.1).doesNotContainKeys("reasoning", "include");

        Map<String, Object> high = builder.build(config("high"), LlmRequest.ofUser("q"), false);
        assertThat(high).doesNotContainKey("temperature");
        assertThat(mapAt(high, "reasoning")).isEqualTo(Map.of("effort", "high"));
        assertThat(high).containsEntry("include", List.of("reasoning.encrypted_content"));

        Map<String, Object> none = builder.build(config("none"), LlmRequest.ofUser("q"), false);
        assertThat(none).containsEntry("temperature", 0.1);
        assertThat(mapAt(none, "reasoning")).isEqualTo(Map.of("effort", "none"));
    }

    @Test
    void productDefaultTemperatureIsLeftToTheModel() {
        LlmConfig defaulted = config(null).toBuilder().temperatureDefaulted(true).build();
        assertThat(builder.build(defaulted, LlmRequest.ofUser("q"), false)).doesNotContainKey("temperature");

        LlmConfig defaultedNone = config("none").toBuilder().temperatureDefaulted(true).build();
        assertThat(builder.build(defaultedNone, LlmRequest.ofUser("q"), false)).doesNotContainKey("temperature");
    }

    @Test
    void topPAndTopKNeverGoOut() {
        LlmConfig cfg = config(null).toBuilder().topP(0.8).topK(20).build();

        assertThat(builder.build(cfg, LlmRequest.of("sys", "hi"), false)).doesNotContainKeys("top_p", "top_k");
    }

    /** incident 2026-12 (#11422): a blank output limit is not filled in — the field is absent and the model's own stands. */
    @Test
    void aBlankOutputLimitLeavesMaxOutputTokensOut() {
        LlmConfig blank = config(null).toBuilder().maxTokens(null).build();

        assertThat(builder.build(blank, LlmRequest.ofUser("hi"), false)).doesNotContainKey("max_output_tokens");
    }
}
