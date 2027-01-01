package com.daquv.quviagent.llm.common;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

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
 * OpenAI Chat Completions 호환 {@code /v1/chat/completions} 스트림 (vLLM·vertex, OpenRouter) delta 누적기.
 *
 * <p>한 번에 하나의 SSE {@code data:} JSON 프레임을 {@link #feed(String)} 로 넘겨주면
 * 내부 상태를 갱신하고 {@link StreamChunk} 를 {@code onChunk} 로 방출한다.
 * {@code [DONE]} 은 호출 측에서 판단하여 {@link #finish(boolean)} 를 호출하면 최종 {@link LlmResponse} 를 반환한다.</p>
 */
@Slf4j
public class OpenAiStreamAccumulator {

    private final ObjectMapper objectMapper;
    private final String provider;
    private final Consumer<StreamChunk> onChunk;

    private final StringBuilder contentBuffer = new StringBuilder();
    private final StringBuilder reasoningBuffer = new StringBuilder();
    private String reasoningField;
    private final List<Map<String, Object>> reasoningDetails = new ArrayList<>();
    private final List<ToolCallAccumulator> toolAcc = new ArrayList<>();
    private String finishReasonRaw;
    private TokenUsage usage;
    private final StringBuilder rawBody = new StringBuilder();

    public OpenAiStreamAccumulator(ObjectMapper objectMapper, String provider, Consumer<StreamChunk> onChunk) {
        this.objectMapper = objectMapper;
        this.provider = provider;
        this.onChunk = onChunk != null ? onChunk : c -> {};
    }

    /**
     * 한 건의 {@code data:} 페이로드 JSON 을 공급한다.
     *
     * @param json {@code data:} 뒤의 JSON 문자열 ({@code [DONE]} 은 호출 측에서 걸러낸 뒤 전달).
     */
    public void feed(String json) {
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
            log.warn("{} stream: failed to parse JSON frame: {} (length={})",
                    provider, e.getClass().getSimpleName(), bodyLength(json));
            return;
        }

        JsonNode error = root.path("error");
        if (error.isObject()) {
            throw streamFailure(error);
        }

        JsonNode choices = root.path("choices");
        if (choices.isArray() && choices.size() > 0) {
            JsonNode choice = choices.get(0);
            JsonNode delta = choice.path("delta");

            JsonNode contentNode = delta.path("content");
            if (contentNode.isTextual() && !contentNode.asText().isEmpty()) {
                String text = contentNode.asText();
                contentBuffer.append(text);
                onChunk.accept(StreamChunk.text(text));
            }

            // vLLM PR #27752: canonical streaming field migrated to `reasoning`; fall back to legacy `reasoning_content`.
            String field = "reasoning";
            JsonNode reasoningNode = delta.path(field);
            if (reasoningNode.isMissingNode() || !reasoningNode.isTextual() || reasoningNode.asText().isEmpty()) {
                field = "reasoning_content";
                reasoningNode = delta.path(field);
            }
            if (!reasoningNode.isMissingNode() && reasoningNode.isTextual() && !reasoningNode.asText().isEmpty()) {
                if (reasoningField == null) {
                    reasoningField = field;
                }
                String text = reasoningNode.asText();
                reasoningBuffer.append(text);
                onChunk.accept(StreamChunk.reasoning(text));
            }
            accumulateReasoningDetails(delta.path("reasoning_details"));

            JsonNode toolCalls = delta.path("tool_calls");
            if (toolCalls.isArray()) {
                for (JsonNode tc : toolCalls) {
                    int idx = tc.path("index").asInt(0);
                    while (toolAcc.size() <= idx) {
                        toolAcc.add(new ToolCallAccumulator());
                    }
                    ToolCallAccumulator acc = toolAcc.get(idx);

                    JsonNode idNode = tc.path("id");
                    if (idNode.isTextual() && acc.id == null) {
                        acc.id = idNode.asText();
                    }
                    // extra_content (게이트웨이가 싣는 Gemini thought signature 등) 는 delta 로
                    // 쪼개지지 않고 한 프레임에 통째로 온다. 먼저 온 것을 보존한다.
                    JsonNode extraNode = tc.path("extra_content");
                    if (extraNode.isObject() && acc.extraContent == null) {
                        try {
                            acc.extraContent = objectMapper.convertValue(
                                    extraNode, new TypeReference<Map<String, Object>>() {});
                        } catch (Exception e) {
                            log.warn("{} stream: failed to read tool_call extra_content: {}", provider, e.getClass().getSimpleName());
                        }
                    }
                    JsonNode fn = tc.path("function");
                    JsonNode nameNode = fn.path("name");
                    if (nameNode.isTextual() && acc.name == null) {
                        acc.name = nameNode.asText();
                    }
                    JsonNode argsNode = fn.path("arguments");
                    if (argsNode.isTextual() && !argsNode.asText().isEmpty()) {
                        String argDelta = argsNode.asText();
                        acc.arguments.append(argDelta);
                        Map<String, Object> meta = new HashMap<>();
                        if (acc.name != null) meta.put("name", acc.name);
                        if (acc.id != null) meta.put("id", acc.id);
                        onChunk.accept(StreamChunk.toolUsePartial(idx, argDelta, meta));
                    }
                }
            }

            JsonNode finishNode = choice.path("finish_reason");
            if (finishNode.isTextual() && !finishNode.asText().isEmpty()) {
                finishReasonRaw = finishNode.asText();
            }
        }

        JsonNode usageNode = root.path("usage");
        if (!usageNode.isMissingNode() && usageNode.isObject()) {
            int cached = usageNode.path("prompt_tokens_details").path("cached_tokens").asInt(0);
            int reasoning = usageNode.path("completion_tokens_details").path("reasoning_tokens").asInt(0);
            usage = TokenUsage.builder()
                    .inputTokens(usageNode.path("prompt_tokens").asInt(0))
                    .outputTokens(usageNode.path("completion_tokens").asInt(0))
                    .totalTokens(usageNode.path("total_tokens").asInt(0))
                    .cachedInputTokens(cached > 0 ? cached : null)
                    .reasoningTokens(reasoning > 0 ? reasoning : null)
                    .provider(provider)
                    .build();
            Map<String, Object> meta = new HashMap<>();
            meta.put("inputTokens", usage.getInputTokens());
            meta.put("outputTokens", usage.getOutputTokens());
            meta.put("totalTokens", usage.getTotalTokens());
            onChunk.accept(StreamChunk.usage(meta));
        }
    }

    // HTTP 200 stream 안의 실패라 status 가 없다 — 게이트웨이·vLLM 이 code 에 HTTP status 를 실어 오면 그 status 로
    // 옮겨 HTTP 경로와 같은 복구를 탄다. 컨텍스트 초과 문구는 LlmFailures#translateCall 이 가른다
    private LlmException streamFailure(JsonNode error) {
        String code = error.path("code").asText("");
        String text = provider + " stream error" + (code.isEmpty() || "null".equals(code) ? "" : " (" + code + ")")
                + ": " + error.path("message").asText("error frame");
        int status = error.path("code").asInt(0);
        if (status >= 400 && status < 600) {
            return LlmErrorTaxonomy.fromStatus(text, provider, status, error.toString(), null);
        }
        return new LlmResponseParseException(text, provider);
    }

    // OpenRouter 는 한 생각 항목을 여러 delta 로 쪼개 보낸다 — 같은 index·type 이면 글을 이어 붙이고 서명 등 나머지
    // field 는 온 대로 채운다. 이어 붙인 결과가 모델이 낸 원래 항목이어야 서명이 맞는다.
    private void accumulateReasoningDetails(JsonNode items) {
        if (!items.isArray()) {
            return;
        }
        for (JsonNode item : items) {
            if (!item.isObject()) {
                continue;
            }
            Map<String, Object> piece;
            try {
                piece = objectMapper.convertValue(item, new TypeReference<Map<String, Object>>() {});
            } catch (Exception e) {
                log.warn("{} stream: failed to read reasoning_details item: {}", provider, e.getClass().getSimpleName());
                continue;
            }
            Map<String, Object> last = reasoningDetails.isEmpty() ? null : reasoningDetails.get(reasoningDetails.size() - 1);
            if (last == null || !samePiece(last, piece)) {
                reasoningDetails.add(new LinkedHashMap<>(piece));
                continue;
            }
            piece.forEach((key, value) -> {
                if (value instanceof String text && APPENDED_KEYS.contains(key) && last.get(key) instanceof String prev) {
                    last.put(key, prev + text);
                } else if (value != null) {
                    last.put(key, value);
                }
            });
        }
    }

    private static final Set<String> APPENDED_KEYS = Set.of("text", "summary", "data");

    private static boolean samePiece(Map<String, Object> last, Map<String, Object> piece) {
        return Objects.equals(last.get("type"), piece.get("type"))
                && Objects.equals(last.get("index"), piece.get("index"));
    }

    private List<Map<String, Object>> reasoningDetailsOrNull() {
        return reasoningDetails.isEmpty() ? null : reasoningDetails;
    }

    /**
     * 스트림 종료 시 최종 {@link LlmResponse} 를 생성한다. {@link StreamChunk#done()} 도 함께 방출한다.
     *
     * @param doneSeen 호출 측이 {@code data: [DONE]} 을 받았는가
     * @throws LlmConnectionException finish_reason 도 {@code [DONE]} 도 오지 않은 채 끝난 stream — 중간에 끊긴 응답이다
     */
    public LlmResponse finish(boolean doneSeen) {
        // finish_reason 은 마지막 delta 에, [DONE] 은 맨 끝에 온다 — 둘 다 없으면 잘린 답변·깨진 tool 인자를 STOP 으로 내게 된다
        if (finishReasonRaw == null && !doneSeen) {
            throw new LlmConnectionException(provider + " stream ended without finish_reason or [DONE]", provider, null);
        }
        onChunk.accept(StreamChunk.done());

        String content = contentBuffer.toString();
        String thinking = reasoningBuffer.length() > 0 ? reasoningBuffer.toString() : null;
        FinishReason finishReason = FinishReason.fromOpenAi(finishReasonRaw);
        String raw = rawBody.toString();

        if (!toolAcc.isEmpty()) {
            List<ToolCall> toolCalls = new ArrayList<>(toolAcc.size());
            for (ToolCallAccumulator acc : toolAcc) {
                if (acc.name == null && acc.arguments.length() == 0) {
                    continue;
                }
                Map<String, Object> args;
                String argsStr = acc.arguments.toString();
                try {
                    args = argsStr.isEmpty()
                            ? new HashMap<>()
                            : objectMapper.readValue(argsStr, new TypeReference<Map<String, Object>>() {});
                } catch (Exception e) {
                    log.warn("{} stream: failed to parse tool arguments JSON, keeping raw: {} (length={})",
                            provider, e.getClass().getSimpleName(), bodyLength(argsStr));
                    args = ToolCall.unparsedArguments(argsStr);
                }
                toolCalls.add(ToolCall.builder()
                        .id(acc.id)
                        .name(acc.name)
                        .arguments(args)
                        .extraContent(acc.extraContent)
                        .build());
            }
            LlmResponse result = LlmResponse.ofToolCalls(toolCalls, content, thinking, raw);
            result.setReasoningField(reasoningField);
            result.setReasoningDetails(reasoningDetailsOrNull());
            result.setUsage(usage);
            return result;
        }

        LlmResponse result = LlmResponse.ofText(content, thinking, raw, finishReason);
        result.setReasoningField(reasoningField);
        result.setReasoningDetails(reasoningDetailsOrNull());
        result.setUsage(usage);
        return result;
    }

    private static class ToolCallAccumulator {
        String id;
        String name;
        Map<String, Object> extraContent;
        final StringBuilder arguments = new StringBuilder();
    }
}
