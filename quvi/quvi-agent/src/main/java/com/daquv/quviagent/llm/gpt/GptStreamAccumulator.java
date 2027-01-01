package com.daquv.quviagent.llm.gpt;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.common.LlmConnectionException;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

/**
 * Responses API SSE event 누적기. delta event 는 화면에 흘려보낼 {@link StreamChunk} 로만 쓰고, 최종
 * {@link LlmResponse} 는 종료 event({@code response.completed}·{@code response.incomplete})가 싣는 response
 * 객체를 비스트림과 같은 parser 로 읽어 만든다 — 두 경로의 결과가 갈리지 않게 한다.
 *
 * <p>계약: 실패 event({@code response.failed}·{@code error})를 받으면 {@link #feed} 가 던지고, 종료 event 없이
 * 끝난 stream 은 {@link #finish} 가 던진다 — 받은 데까지를 정상 응답으로 돌려주지 않는다. 한 stream 전용이다.
 */
@Slf4j
class GptStreamAccumulator {

    private final ObjectMapper objectMapper;
    private final GptResponseParser parser;
    private final Consumer<StreamChunk> onChunk;

    /** output_index → {@code response.output_item.done} 의 완성된 item. 종료 event 의 output 이 비었을 때 쓴다. */
    private final Map<Integer, JsonNode> doneItems = new TreeMap<>();
    /** item_id → 이 응답 안에서 몇 번째 function_call 인가 (TOOL_USE_PARTIAL 의 index). */
    private final Map<String, Integer> toolIndexByItem = new HashMap<>();
    private final Map<String, Map<String, Object>> toolMetaByItem = new HashMap<>();
    private String lastSummaryKey;
    private JsonNode terminal;

    GptStreamAccumulator(ObjectMapper objectMapper, GptResponseParser parser, Consumer<StreamChunk> onChunk) {
        this.objectMapper = objectMapper;
        this.parser = parser;
        this.onChunk = onChunk != null ? onChunk : c -> { };
    }

    /** SSE {@code data:} 한 건. event 종류는 본문의 {@code type} 으로 가른다. */
    void feed(String json) {
        if (json == null || json.isEmpty()) {
            return;
        }
        JsonNode event;
        try {
            event = objectMapper.readTree(json);
        } catch (Exception e) {
            // 예외 메시지는 파서가 프레임 조각을 되풀이할 수 있어 클래스 이름과 길이만 남긴다.
            log.warn("GPT stream: failed to parse event JSON: {} (length={})",
                    e.getClass().getSimpleName(), bodyLength(json));
            return;
        }

        switch (event.path("type").asText("")) {
            case "response.output_text.delta", "response.refusal.delta" -> emitText(event.path("delta").asText(""));
            case "response.reasoning_summary_text.delta" -> emitReasoning(event);
            case "response.output_item.added" -> registerToolCall(event.path("item"));
            case "response.function_call_arguments.delta" -> emitToolArguments(event);
            case "response.output_item.done" -> doneItems.put(event.path("output_index").asInt(), event.path("item"));
            case "response.completed", "response.incomplete" -> terminal = event.path("response");
            case "response.failed" -> {
                JsonNode error = event.path("response").path("error");
                throw GptResponseParser.failure(textOrNull(error.path("code")),
                        error.path("message").asText("response.failed"));
            }
            case "error" -> throw GptResponseParser.failure(textOrNull(event.path("code")),
                    event.path("message").asText("error event"));
            default -> {
                // created·in_progress·content_part·*.done 등 — 최종값은 종료 event 가 다시 싣는다
            }
        }
    }

    LlmResponse finish() {
        if (terminal == null || !terminal.isObject()) {
            // 종료 event 가 없으면 응답 도중 끊긴 것이다 — 연결 오류로 올려 connection 횟수만큼 다시 하게 한다
            throw new LlmConnectionException(
                    "GPT stream ended without response.completed", GptResponseParser.PROVIDER, null);
        }
        ObjectNode response = ((ObjectNode) terminal).deepCopy();
        JsonNode output = response.path("output");
        if ((!output.isArray() || output.isEmpty()) && !doneItems.isEmpty()) {
            ArrayNode items = response.putArray("output");
            doneItems.values().forEach(items::add);
        }

        String raw;
        try {
            raw = objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            raw = null;
        }
        LlmResponse result = parser.parse(response, raw);
        emitUsage(result.getUsage());
        onChunk.accept(StreamChunk.done());
        return result;
    }

    private void emitText(String delta) {
        if (!delta.isEmpty()) {
            onChunk.accept(StreamChunk.text(delta));
        }
    }

    private void emitReasoning(JsonNode event) {
        String delta = event.path("delta").asText("");
        if (delta.isEmpty()) {
            return;
        }
        // parser 가 summary 조각을 빈 줄로 잇는다 — 흘려보내는 쪽도 같은 자리에서 끊는다
        String key = event.path("item_id").asText("") + "#" + event.path("summary_index").asInt();
        if (lastSummaryKey != null && !lastSummaryKey.equals(key)) {
            onChunk.accept(StreamChunk.reasoning("\n\n"));
        }
        lastSummaryKey = key;
        onChunk.accept(StreamChunk.reasoning(delta));
    }

    private void registerToolCall(JsonNode item) {
        if (!"function_call".equals(item.path("type").asText(""))) {
            return;
        }
        String itemId = item.path("id").asText("");
        toolIndexByItem.put(itemId, toolIndexByItem.size());
        Map<String, Object> meta = new HashMap<>();
        if (item.path("name").isTextual()) {
            meta.put("name", item.path("name").asText());
        }
        if (item.path("call_id").isTextual()) {
            meta.put("id", item.path("call_id").asText());
        }
        toolMetaByItem.put(itemId, meta);
    }

    private void emitToolArguments(JsonNode event) {
        String delta = event.path("delta").asText("");
        if (delta.isEmpty()) {
            return;
        }
        String itemId = event.path("item_id").asText("");
        Integer index = toolIndexByItem.get(itemId);
        onChunk.accept(StreamChunk.toolUsePartial(index != null ? index : 0, delta,
                toolMetaByItem.getOrDefault(itemId, Map.of())));
    }

    private void emitUsage(TokenUsage usage) {
        if (usage == null) {
            return;
        }
        Map<String, Object> meta = new HashMap<>();
        meta.put("inputTokens", usage.getInputTokens());
        meta.put("outputTokens", usage.getOutputTokens());
        meta.put("totalTokens", usage.getTotalTokens());
        onChunk.accept(StreamChunk.usage(meta));
    }

    private static String textOrNull(JsonNode node) {
        return node.isTextual() ? node.asText() : null;
    }
}
