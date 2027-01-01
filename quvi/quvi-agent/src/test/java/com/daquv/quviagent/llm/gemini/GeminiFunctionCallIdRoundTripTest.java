package com.daquv.quviagent.llm.gemini;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.GeminiResponseDto;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;
import static com.daquv.quviagent.fixture.JsonMaps.mapAt;

/**
 * Purpose: boundary — Gemini 3 는 functionCall 마다 고유 id 를 주고, functionResponse 가 같은 id 를 들고
 * 와야 결과를 그 호출에 붙인다. 같은 tool 을 병렬로 두 번 부르면 이름만으로는 두 결과를 가를 수 없다.
 * 받은 id 는 tool 결과까지 이어지고, id 를 주지 않는 모델에는 wire 에 id 를 만들어 싣지 않는다.
 */
class GeminiFunctionCallIdRoundTripTest {

    private static final String PARALLEL_SAME_TOOL = """
            {"candidates":[{"content":{"role":"model","parts":[
            {"functionCall":{"id":"fc-a","name":"ExecuteSql","args":{"sql":"SELECT 1"}},"thoughtSignature":"c2ln"},
            {"functionCall":{"id":"fc-b","name":"ExecuteSql","args":{"sql":"SELECT 2"}}}
            ]},"finishReason":"STOP"}]}
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GeminiRequestBuilder builder = new GeminiRequestBuilder();

    private LlmConfig config() {
        return LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
                .modelName("gemini-3-flash").modelType("gemini").temperature(0.1).maxTokens(1024).build();
    }

    @Test
    void nonStreamIdsReachFunctionResponses() throws Exception {
        LlmResponse response = new GeminiResponseParser(objectMapper).parseStructuredHttp(
                objectMapper.readValue(PARALLEL_SAME_TOOL, GeminiResponseDto.class), PARALLEL_SAME_TOOL);

        assertThat(response.getToolCalls()).extracting(ToolCall::getId).containsExactly("fc-a", "fc-b");
        assertResponsesCarryIds(nextTurn(response));
    }

    @Test
    void streamIdsReachFunctionResponses() {
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, chunk -> { },
                GeminiStreamAccumulator.RawContentFormat.HTTP_MAP);
        acc.feedHttpFrame(PARALLEL_SAME_TOOL);
        LlmResponse response = acc.finish();

        assertThat(response.getToolCalls()).extracting(ToolCall::getId).containsExactly("fc-a", "fc-b");
        List<Map<String, Object>> contents = nextTurn(response);
        assertResponsesCarryIds(contents);
        List<Map<String, Object>> modelParts = listAt(contents.get(1), "parts");
        assertThat(mapAt(modelParts.get(0), "functionCall")).containsEntry("id", "fc-a");
    }

    @Test
    void historyWithoutProviderContentStillPairsByIdAndName() {
        // 저장된 대화에서 되살린 history 는 provider 원본(transient)이 없다
        LlmMessage assistant = LlmMessage.assistantWithToolCalls(List.of(
                ToolCall.builder().id("fc-a").name("ExecuteSql").arguments(Map.of("sql", "SELECT 1")).build(),
                ToolCall.builder().id("fc-b").name("ExecuteSql").arguments(Map.of("sql", "SELECT 2")).build()));

        List<Map<String, Object>> contents = contentsOf(List.of(LlmMessage.user("q"), assistant,
                LlmMessage.toolResult("fc-a", "r1"), LlmMessage.toolResult("fc-b", "r2")));

        List<Map<String, Object>> calls = listAt(contents.get(1), "parts");
        assertThat(mapAt(calls.get(0), "functionCall")).containsEntry("id", "fc-a").containsEntry("name", "ExecuteSql");
        assertResponsesCarryIds(contents);
    }

    @Test
    void modelWithoutIdsGetsNoIdOnTheWire() {
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, chunk -> { },
                GeminiStreamAccumulator.RawContentFormat.HTTP_MAP);
        acc.feedHttpFrame("""
                {"candidates":[{"content":{"role":"model","parts":[
                {"functionCall":{"name":"ExecuteSql","args":{"sql":"SELECT 1"}}}]},"finishReason":"STOP"}]}
                """);
        LlmResponse response = acc.finish();

        assertThat(response.getToolCalls().get(0).getId()).isEqualTo("ExecuteSql");
        List<Map<String, Object>> contents = contentsOf(List.of(LlmMessage.user("q"), response.toAssistantMessage(),
                LlmMessage.toolResult("ExecuteSql", "r1")));

        assertThat(mapAt(listAt(contents.get(1), "parts").get(0), "functionCall")).doesNotContainKey("id");
        Map<String, Object> fr = mapAt(listAt(contents.get(2), "parts").get(0), "functionResponse");
        assertThat(fr).containsEntry("name", "ExecuteSql").doesNotContainKey("id");
    }

    private List<Map<String, Object>> nextTurn(LlmResponse response) {
        List<LlmMessage> history = new ArrayList<>();
        history.add(LlmMessage.user("q"));
        history.add(response.toAssistantMessage());
        // 결과를 호출 순서와 반대로 돌려준다 — 짝은 순서가 아니라 id 로 맞는다
        history.add(LlmMessage.toolResult("fc-b", "r2"));
        history.add(LlmMessage.toolResult("fc-a", "r1"));
        return contentsOf(history);
    }

    private List<Map<String, Object>> contentsOf(List<LlmMessage> history) {
        return listAt(builder.buildStructuredRequest(config(), LlmRequest.builder().messages(history).build()),
                "contents");
    }

    @SuppressWarnings("unchecked")
    private static void assertResponsesCarryIds(List<Map<String, Object>> contents) {
        List<Map<String, Object>> parts = listAt(contents.get(2), "parts");
        assertThat(parts).hasSize(2);
        for (Map<String, Object> part : parts) {
            Map<String, Object> fr = mapAt(part, "functionResponse");
            assertThat(fr).containsEntry("name", "ExecuteSql");
            String expected = fr.get("id").equals("fc-a") ? "r1" : "r2";
            assertThat(((Map<String, Object>) fr.get("response")).get("result")).isEqualTo(expected);
        }
        assertThat(parts).extracting(p -> mapAt(p, "functionResponse").get("id"))
                .containsExactlyInAnyOrder("fc-a", "fc-b");
    }
}
