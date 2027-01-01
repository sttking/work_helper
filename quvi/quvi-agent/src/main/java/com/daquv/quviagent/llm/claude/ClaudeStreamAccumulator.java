package com.daquv.quviagent.llm.claude;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.daquv.quviagent.llm.common.LlmConnectionException;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmErrorTaxonomy;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

/**
 * Anthropic Claude Messages API 스트림 이벤트 누적기.
 *
 * <p>이벤트 타입별로 {@code message_start}, {@code content_block_start/delta/stop},
 * {@code message_delta}, {@code message_stop}, {@code ping}, {@code error} 를 처리한다.</p>
 *
 * <p>content_block_delta 의 서브타입:
 * <ul>
 *     <li>{@code text_delta} → TEXT 청크</li>
 *     <li>{@code thinking_delta} → REASONING 청크</li>
 *     <li>{@code signature_delta} → 그 블록의 thinking signature 에 누적</li>
 *     <li>{@code input_json_delta} → tool_use arguments 부분 → TOOL_USE_PARTIAL</li>
 * </ul>
 * {@code redacted_thinking} 블록은 delta 없이 content_block_start 의 {@code data} 로 받는다.
 * </p>
 *
 * <p>계약: {@code error} 이벤트를 받으면 {@link #feed} 가 던지고, {@code message_stop}·{@code stop_reason} 없이
 * 끝난 stream 은 {@link #finish} 가 던진다 — 받은 데까지를 정상 응답으로 돌려주지 않는다. 한 stream 전용이다.</p>
 */
@Slf4j
public class ClaudeStreamAccumulator {

    private static final String PROVIDER = "claude";

    private final ObjectMapper objectMapper;
    private final Consumer<StreamChunk> onChunk;

    private final StringBuilder contentBuffer = new StringBuilder();
    private final List<Block> blocks = new ArrayList<>();
    private final List<String> redactedThinking = new ArrayList<>();

    private String stopReason;
    private boolean messageStopSeen;
    private TokenUsage usage;
    private final StringBuilder rawBody = new StringBuilder();

    public ClaudeStreamAccumulator(ObjectMapper objectMapper, Consumer<StreamChunk> onChunk) {
        this.objectMapper = objectMapper;
        this.onChunk = onChunk != null ? onChunk : c -> {};
    }

    public void feed(String event, String json) {
        if (json == null || json.isEmpty()) {
            return;
        }
        if (rawBody.length() > 0) {
            rawBody.append('\n');
        }
        rawBody.append(json);

        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            // 예외 메시지는 파서가 프레임 조각을 되풀이할 수 있어 클래스 이름과 길이만 남긴다.
            log.warn("Claude stream: failed to parse JSON frame: {} (length={})",
                    e.getClass().getSimpleName(), bodyLength(json));
            return;
        }

        String type = event != null ? event : root.path("type").asText(null);
        if (type == null) {
            return;
        }

        switch (type) {
            case "message_start":
                handleMessageStart(root);
                break;
            case "content_block_start":
                handleContentBlockStart(root);
                break;
            case "content_block_delta":
                handleContentBlockDelta(root);
                break;
            case "content_block_stop":
                // no-op
                break;
            case "message_delta":
                handleMessageDelta(root);
                break;
            case "message_stop":
                messageStopSeen = true;
                break;
            case "ping":
                break;
            case "error":
                throw streamFailure(root.path("error"));
            default:
                break;
        }
    }

    // HTTP 200 stream 안의 실패라 status 가 없다 — error type 을 대응하는 status 로 옮겨 HTTP 경로와 같은 복구를 탄다
    private LlmException streamFailure(JsonNode error) {
        String errorType = error.path("type").asText("");
        String text = "Claude stream error" + (errorType.isEmpty() ? "" : " (" + errorType + ")")
                + ": " + error.path("message").asText("error event");
        return LlmErrorTaxonomy.fromStatus(text, PROVIDER, statusOfErrorType(errorType), error.toString(), null);
    }

    private static int statusOfErrorType(String errorType) {
        return switch (errorType) {
            case "overloaded_error" -> 529;
            case "rate_limit_error" -> 429;
            case "authentication_error" -> 401;
            case "permission_error" -> 403;
            case "not_found_error" -> 404;
            case "request_too_large" -> 413;
            case "invalid_request_error" -> 400;
            default -> 500;
        };
    }

    private void handleMessageStart(JsonNode root) {
        JsonNode usageNode = root.path("message").path("usage");
        if (!usageNode.isMissingNode()) {
            mergeUsage(usageNode);
        }
    }

    private void handleContentBlockStart(JsonNode root) {
        int idx = root.path("index").asInt(0);
        JsonNode blockNode = root.path("content_block");
        String blockType = blockNode.path("type").asText("");
        Block block = new Block();
        block.type = blockType;
        if ("tool_use".equals(blockType)) {
            block.toolId = blockNode.path("id").asText(null);
            block.toolName = blockNode.path("name").asText(null);
        } else if ("redacted_thinking".equals(blockType)) {
            // 암호문은 delta 없이 시작 이벤트에 통째로 온다
            redactedThinking.add(blockNode.path("data").asText(null));
        }
        while (blocks.size() <= idx) {
            blocks.add(null);
        }
        blocks.set(idx, block);
    }

    private void handleContentBlockDelta(JsonNode root) {
        int idx = root.path("index").asInt(0);
        JsonNode delta = root.path("delta");
        String deltaType = delta.path("type").asText("");
        Block block = idx < blocks.size() ? blocks.get(idx) : null;

        switch (deltaType) {
            case "text_delta": {
                String text = delta.path("text").asText("");
                if (!text.isEmpty()) {
                    contentBuffer.append(text);
                    onChunk.accept(StreamChunk.text(text));
                }
                break;
            }
            case "thinking_delta": {
                String text = delta.path("thinking").asText("");
                if (!text.isEmpty()) {
                    if (block != null) {
                        block.thinking.append(text);
                    }
                    onChunk.accept(StreamChunk.reasoning(text));
                }
                break;
            }
            case "signature_delta": {
                String sig = delta.path("signature").asText("");
                if (block != null && !sig.isEmpty()) {
                    block.signature.append(sig);
                }
                break;
            }
            case "input_json_delta": {
                String partial = delta.path("partial_json").asText("");
                if (block != null && "tool_use".equals(block.type) && !partial.isEmpty()) {
                    block.argumentsJson.append(partial);
                    Map<String, Object> meta = new HashMap<>();
                    if (block.toolName != null) meta.put("name", block.toolName);
                    if (block.toolId != null) meta.put("id", block.toolId);
                    onChunk.accept(StreamChunk.toolUsePartial(idx, partial, meta));
                }
                break;
            }
            default:
                break;
        }
    }

    private void handleMessageDelta(JsonNode root) {
        JsonNode delta = root.path("delta");
        JsonNode stopNode = delta.path("stop_reason");
        if (stopNode.isTextual() && !stopNode.asText().isEmpty()) {
            stopReason = stopNode.asText();
        }
        JsonNode usageNode = root.path("usage");
        if (!usageNode.isMissingNode()) {
            mergeUsage(usageNode);
        }
    }

    private void mergeUsage(JsonNode usageNode) {
        // 입력 계열은 message_start 에만 실리고 message_delta 는 output_tokens 만 보낸다 — 없으면 직전 값을 이어받는다
        boolean hasInput = usageNode.hasNonNull("input_tokens");
        int cacheRead = hasInput ? usageNode.path("cache_read_input_tokens").asInt(0)
                : (usage != null && usage.getCachedInputTokens() != null ? usage.getCachedInputTokens() : 0);
        int cacheWrite = hasInput ? usageNode.path("cache_creation_input_tokens").asInt(0)
                : (usage != null && usage.getCacheWriteTokens() != null ? usage.getCacheWriteTokens() : 0);
        // Claude 의 input_tokens 는 캐시를 뺀 잔여라 TokenUsage 의 "총 입력" 의미로 맞추려면 캐시분을 더해야 한다
        int input = hasInput
                ? usageNode.path("input_tokens").asInt(0) + cacheRead + cacheWrite
                : (usage != null ? usage.getInputTokens() : 0);
        int output = usageNode.path("output_tokens").asInt(usage != null ? usage.getOutputTokens() : 0);
        int total = input + output;
        usage = TokenUsage.builder()
                .inputTokens(input)
                .outputTokens(output)
                .totalTokens(total)
                .cachedInputTokens(cacheRead > 0 ? cacheRead : null)
                .cacheWriteTokens(cacheWrite > 0 ? cacheWrite : null)
                .provider(PROVIDER)
                .build();
        Map<String, Object> meta = new HashMap<>();
        meta.put("inputTokens", input);
        meta.put("outputTokens", output);
        meta.put("totalTokens", total);
        onChunk.accept(StreamChunk.usage(meta));
    }

    public LlmResponse finish() {
        // stop_reason 은 마지막 content block 뒤에 오므로, 둘 다 없으면 중간에 끊긴 stream 이다 — 연결 오류로 올린다
        if (stopReason == null && !messageStopSeen) {
            throw new LlmConnectionException("Claude stream ended without message_stop", PROVIDER, null);
        }
        onChunk.accept(StreamChunk.done());

        String content = contentBuffer.toString();
        // thinking 은 마지막 thinking 블록의 (글, 서명) 쌍만 남긴다 — 여러 블록을 이은 서명은 어느 블록의 서명도 아니라
        // 되돌리면 400 이다. ClaudeResponseParser 와 같은 블록을 골라야 streaming 여부로 답이 갈리지 않는다
        Block lastThinking = null;
        for (Block block : blocks) {
            if (block != null && "thinking".equals(block.type)) {
                lastThinking = block;
            }
        }
        String thinking = lastThinking != null && lastThinking.thinking.length() > 0
                ? lastThinking.thinking.toString() : null;
        String signature = lastThinking != null && lastThinking.signature.length() > 0
                ? lastThinking.signature.toString() : null;
        String raw = rawBody.toString();

        List<ToolCall> toolCalls = new ArrayList<>();
        for (Block block : blocks) {
            if (block == null || !"tool_use".equals(block.type)) continue;
            Map<String, Object> args;
            String argsStr = block.argumentsJson.toString();
            try {
                args = argsStr.isEmpty()
                        ? new HashMap<>()
                        : objectMapper.readValue(argsStr, new TypeReference<Map<String, Object>>() {});
            } catch (Exception e) {
                log.warn("Claude stream: failed to parse tool input JSON, keeping raw: {} (length={})",
                        e.getClass().getSimpleName(), bodyLength(argsStr));
                args = ToolCall.unparsedArguments(argsStr);
            }
            toolCalls.add(ToolCall.builder()
                    .id(block.toolId)
                    .name(block.toolName)
                    .arguments(args)
                    .build());
        }

        LlmResponse result;
        if (!toolCalls.isEmpty()) {
            result = LlmResponse.ofToolCalls(toolCalls, content, thinking, signature, raw);
        } else {
            FinishReason finishReason = mapStopReason(stopReason);
            result = LlmResponse.ofText(content, thinking, raw, finishReason);
            result.setThinkingSignature(signature);
        }
        result.setRedactedThinking(redactedThinking.isEmpty() ? null : redactedThinking);
        result.setUsage(usage);
        return result;
    }

    private static FinishReason mapStopReason(String stopReason) {
        return FinishReason.fromClaude(stopReason);
    }

    private static class Block {
        String type;
        String toolId;
        String toolName;
        final StringBuilder argumentsJson = new StringBuilder();
        final StringBuilder thinking = new StringBuilder();
        final StringBuilder signature = new StringBuilder();
    }
}
