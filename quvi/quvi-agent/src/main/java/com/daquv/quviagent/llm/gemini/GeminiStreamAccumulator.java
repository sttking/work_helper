package com.daquv.quviagent.llm.gemini;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.daquv.quviagent.llm.common.LlmConnectionException;
import com.daquv.quviagent.llm.common.LlmResponseParseException;
import com.daquv.quviagent.llm.common.LlmErrorTaxonomy;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.Part;

import lombok.extern.slf4j.Slf4j;

import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

/**
 * Gemini (HTTP & SDK) 스트림 누적기.
 *
 * <p>HTTP 경로: {@link #feedHttpFrame(String)} 에 SSE data 페이로드(JSON) 를 그대로 공급.
 * 각 프레임은 {@code GenerateContentResponse} 구조 ({@code candidates[].content.parts[...]}) 를 갖는다.</p>
 *
 * <p>SDK 경로: SDK 가 {@code GenerateContentResponse} 객체를 이터레이션 하는 경우, 호출 측이
 * 객체를 JSON 으로 직렬화(또는 응답 필드를 추출)하여 동일하게 {@link #feedHttpFrame(String)} 로 넘긴다.
 * 단순성을 위해 본 구현은 JSON 기반의 단일 경로만 유지한다.</p>
 *
 * <p>계약: {@code error} frame 을 받으면 {@link #feedHttpFrame} 이 던지고, {@code finishReason} 없이 끝난 stream 은
 * {@link #finish} 가 던진다 — 받은 데까지를 정상 응답으로 돌려주지 않는다.</p>
 */
@Slf4j
public class GeminiStreamAccumulator {

    private static final String PROVIDER = "Gemini";

    private final ObjectMapper objectMapper;
    private final Consumer<StreamChunk> onChunk;
    private final RawContentFormat rawContentFormat;

    private final StringBuilder textBuffer = new StringBuilder();
    private final StringBuilder thinkingBuffer = new StringBuilder();
    private String thinkingSignature;
    // 함수 호출이 없는 응답의 서명은 마지막 글 조각에 온다
    private String textSignature;
    private final List<ToolAcc> toolAccs = new ArrayList<>();
    private String finishReasonRaw;
    private TokenUsage usage;
    private final StringBuilder rawBody = new StringBuilder();

    /**
     * 다음 turn 재전송용 {@code rawProviderContent} 의 형태.
     * HTTP(REST/JSON) 경로는 {@link GeminiRequestBuilder} 가 {@code instanceof Map} 으로 소비하고,
     * SDK 경로는 {@link GeminiSdkDelegate} 가 {@code instanceof Content} 로 소비한다.
     */
    public enum RawContentFormat {
        /** HTTP 와이어: rawProviderContent 를 Map 으로 (GeminiRequestBuilder 용). */
        HTTP_MAP,
        /** SDK: rawProviderContent 를 {@code com.google.genai.types.Content} 로 (GeminiSdkDelegate 용). */
        SDK_CONTENT
    }

    /** 형태를 명시하지 않으면 {@code SDK_CONTENT} (기존 동작 유지). */
    public GeminiStreamAccumulator(ObjectMapper objectMapper, Consumer<StreamChunk> onChunk) {
        this(objectMapper, onChunk, RawContentFormat.SDK_CONTENT);
    }

    public GeminiStreamAccumulator(ObjectMapper objectMapper, Consumer<StreamChunk> onChunk,
                                   RawContentFormat rawContentFormat) {
        this.objectMapper = objectMapper;
        this.onChunk = onChunk != null ? onChunk : c -> {};
        this.rawContentFormat = rawContentFormat != null ? rawContentFormat : RawContentFormat.SDK_CONTENT;
    }

    /**
     * 한 건의 Gemini 응답 JSON 프레임을 공급한다.
     */
    public void feedHttpFrame(String json) {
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
            log.warn("Gemini stream: failed to parse JSON frame: {} (length={})",
                    e.getClass().getSimpleName(), bodyLength(json));
            return;
        }

        JsonNode error = root.path("error");
        if (error.isObject()) {
            String message = "Gemini stream error: " + error.path("message").asText(error.path("status").asText(""));
            int code = error.path("code").asInt(0);
            throw code > 0
                    ? LlmErrorTaxonomy.fromStatus(message, PROVIDER, code, json, null)
                    : new LlmResponseParseException(message, PROVIDER);
        }

        JsonNode candidates = root.path("candidates");
        if (candidates.isArray() && candidates.size() > 0) {
            JsonNode candidate = candidates.get(0);
            JsonNode content = candidate.path("content");
            JsonNode parts = content.path("parts");
            if (parts.isArray()) {
                for (JsonNode part : parts) {
                    boolean thought = part.path("thought").asBoolean(false);
                    JsonNode textNode = part.path("text");
                    if (textNode.isTextual() && !textNode.asText().isEmpty()) {
                        String text = textNode.asText();
                        if (thought) {
                            thinkingBuffer.append(text);
                            onChunk.accept(StreamChunk.reasoning(text));
                        } else {
                            textBuffer.append(text);
                            onChunk.accept(StreamChunk.text(text));
                        }
                    }
                    // Extract per-part thoughtSignature (Gemini thinking + function calling)
                    String partSig = null;
                    JsonNode sigNode = part.path("thoughtSignature");
                    if (sigNode.isTextual() && !sigNode.asText().isEmpty()) {
                        partSig = sigNode.asText();
                        if (thought) {
                            thinkingSignature = partSig;
                        } else if (!part.path("functionCall").isObject()) {
                            textSignature = partSig;
                        }
                    }
                    JsonNode fcNode = part.path("functionCall");
                    if (fcNode.isObject()) {
                        String name = fcNode.path("name").asText(null);
                        JsonNode argsNode = fcNode.path("args");
                        Map<String, Object> args = new HashMap<>();
                        if (argsNode.isObject()) {
                            try {
                                args = objectMapper.convertValue(argsNode, new TypeReference<Map<String, Object>>() {});
                            } catch (Exception e) {
                                log.warn("Gemini stream: failed to convert functionCall args: {}", e.getClass().getSimpleName());
                            }
                        }
                        ToolAcc acc = new ToolAcc();
                        JsonNode idNode = fcNode.path("id");
                        acc.id = idNode.isTextual() && !idNode.asText().isBlank() ? idNode.asText() : null;
                        acc.name = name;
                        acc.arguments.putAll(args);
                        acc.thoughtSignature = partSig;
                        toolAccs.add(acc);
                        // Gemini 는 functionCall 을 한 번에 온전한 JSON 으로 전달하므로 partial 대신 완성된 delta 로 emit
                        Map<String, Object> meta = new HashMap<>();
                        if (name != null) meta.put("name", name);
                        try {
                            onChunk.accept(StreamChunk.toolUsePartial(toolAccs.size() - 1,
                                    objectMapper.writeValueAsString(args), meta));
                        } catch (Exception ignored) {
                            // no-op
                        }
                    }
                }
            }
            JsonNode finishNode = candidate.path("finishReason");
            if (finishNode.isTextual() && !finishNode.asText().isEmpty()) {
                finishReasonRaw = finishNode.asText();
            }
        }

        JsonNode usageMeta = root.path("usageMetadata");
        if (!usageMeta.isMissingNode() && usageMeta.isObject()) {
            int prompt = usageMeta.path("promptTokenCount").asInt(usage != null ? usage.getInputTokens() : 0);
            int output = usageMeta.path("candidatesTokenCount").asInt(usage != null ? usage.getOutputTokens() : 0);
            int total = usageMeta.path("totalTokenCount").asInt(prompt + output);
            // thoughtsTokenCount(추론 토큰)는 totalTokenCount에는 포함되지만 candidatesTokenCount에는
            // 빠져 있어 input+output != total 의 차이를 만든다. non-streaming(GeminiResponseParser)과
            // 동일하게 0 초과일 때만 채운다.
            int thoughts = usageMeta.path("thoughtsTokenCount").asInt(0);
            int cached = usageMeta.path("cachedContentTokenCount").asInt(0);
            usage = TokenUsage.builder()
                    .inputTokens(prompt)
                    .outputTokens(output)
                    .totalTokens(total)
                    .thinkingTokens(thoughts > 0 ? thoughts : null)
                    .cachedInputTokens(cached > 0 ? cached : null)
                    .provider("gemini")
                    .build();
            Map<String, Object> meta = new HashMap<>();
            meta.put("inputTokens", prompt);
            meta.put("outputTokens", output);
            meta.put("totalTokens", total);
            if (thoughts > 0) {
                meta.put("thinkingTokens", thoughts);
            }
            onChunk.accept(StreamChunk.usage(meta));
        }
    }

    public LlmResponse finish() {
        // fromGemini(null) 은 STOP 이라 그대로 두면 잘린 stream 이 정상 끝으로 보인다 — 중간에 끊긴 것이니 연결 오류로 올린다
        if (finishReasonRaw == null) {
            throw new LlmConnectionException("Gemini stream ended without finishReason", PROVIDER, null);
        }
        onChunk.accept(StreamChunk.done());

        String content = textBuffer.toString();
        String thinking = thinkingBuffer.length() > 0 ? thinkingBuffer.toString() : null;
        String raw = rawBody.toString();

        LlmResponse result;
        if (!toolAccs.isEmpty()) {
            List<ToolCall> toolCalls = new ArrayList<>();
            for (ToolAcc acc : toolAccs) {
                toolCalls.add(ToolCall.builder()
                        .id(GeminiCallIds.idOrName(acc.id, acc.name))
                        .name(acc.name)
                        .arguments(acc.arguments)
                        .build());
            }
            result = LlmResponse.ofToolCalls(toolCalls, content, thinking, thinkingSignature, raw);
        } else {
            FinishReason finishReason = FinishReason.fromGemini(finishReasonRaw);
            result = LlmResponse.ofText(content, thinking, raw, finishReason);
            result.setThinkingSignature(thinkingSignature);
        }
        // Preserve per-part thought signatures for next-turn round-trip — a text-only turn too, or it is rebuilt
        // from its text alone. HTTP wire → Map (GeminiRequestBuilder consumes rawProviderContent instanceof Map);
        // SDK → Content (GeminiSdkDelegate consumes instanceof Content).
        // Vertex AI 는 functionCall 파트에 thought_signature 가 없으면 400.
        // parts 가 빈 content 는 되돌리면 400 이라 남기지 않는다.
        if (thinking != null || !content.isEmpty() || !toolAccs.isEmpty()) {
            if (rawContentFormat == RawContentFormat.HTTP_MAP) {
                result.setRawProviderContent(buildModelContentMap(thinking, content));
            } else {
                result.setRawProviderContent(buildModelContent(thinking, content));
            }
        }
        result.setUsage(usage);
        return result;
    }

    /**
     * 누적된 part 데이터로 SDK Content 객체를 빌드한다.
     * thought signature를 part별로 보존하여 다음 turn에 그대로 전달할 수 있도록 한다.
     */
    private Content buildModelContent(String thinking, String text) {
        List<Part> parts = new ArrayList<>();

        // Thinking part
        if (thinking != null && !thinking.isEmpty()) {
            Part.Builder builder = Part.builder().text(thinking).thought(true);
            if (thinkingSignature != null) {
                try {
                    builder.thoughtSignature(Base64.getDecoder().decode(thinkingSignature));
                } catch (IllegalArgumentException e) {
                    log.warn("Failed to decode thinking signature for Content build: {}", e.toString());
                }
            }
            parts.add(builder.build());
        }

        // Text part
        if (text != null && !text.isEmpty()) {
            Part.Builder builder = Part.builder().text(text);
            if (textSignature != null) {
                try {
                    builder.thoughtSignature(Base64.getDecoder().decode(textSignature));
                } catch (IllegalArgumentException e) {
                    log.warn("Failed to decode text signature for Content build: {}", e.toString());
                }
            }
            parts.add(builder.build());
        }

        // Function call parts with per-tool thought signatures
        for (ToolAcc tool : toolAccs) {
            FunctionCall.Builder call = FunctionCall.builder()
                .name(tool.name)
                .args(tool.arguments);
            if (tool.id != null) {
                call.id(tool.id);
            }
            Part.Builder builder = Part.builder().functionCall(call.build());
            if (tool.thoughtSignature != null) {
                try {
                    builder.thoughtSignature(Base64.getDecoder().decode(tool.thoughtSignature));
                } catch (IllegalArgumentException e) {
                    log.warn("Failed to decode tool thought signature for Content build: {}", e.toString());
                }
            }
            parts.add(builder.build());
        }

        return Content.builder().role("model").parts(parts).build();
    }

    /**
     * 누적된 part 데이터로 HTTP 와이어 포맷(REST/JSON)의 model content Map 을 빌드한다.
     * {@link GeminiResponseParser} 의 rawContentMap 과 동일 구조로, thought signature 를 base64
     * 문자열 그대로 보존해 다음 turn 요청에 verbatim 재전송({@link GeminiRequestBuilder} 의
     * {@code rawProviderContent instanceof Map} 경로)되게 한다.
     */
    private Map<String, Object> buildModelContentMap(String thinking, String text) {
        List<Map<String, Object>> parts = new ArrayList<>();

        // Thinking part
        if (thinking != null && !thinking.isEmpty()) {
            Map<String, Object> thinkingPart = new HashMap<>();
            thinkingPart.put("text", thinking);
            thinkingPart.put("thought", true);
            if (thinkingSignature != null) {
                thinkingPart.put("thoughtSignature", thinkingSignature);
            }
            parts.add(thinkingPart);
        }

        // Text part
        if (text != null && !text.isEmpty()) {
            Map<String, Object> textPart = new HashMap<>();
            textPart.put("text", text);
            if (textSignature != null) {
                textPart.put("thoughtSignature", textSignature);
            }
            parts.add(textPart);
        }

        // Function call parts with per-tool thought signatures
        for (ToolAcc tool : toolAccs) {
            Map<String, Object> funcCall = new HashMap<>();
            funcCall.put("name", tool.name);
            funcCall.put("args", tool.arguments);
            if (tool.id != null) {
                funcCall.put("id", tool.id);
            }
            Map<String, Object> fcPart = new HashMap<>();
            fcPart.put("functionCall", funcCall);
            if (tool.thoughtSignature != null) {
                fcPart.put("thoughtSignature", tool.thoughtSignature);
            }
            parts.add(fcPart);
        }

        Map<String, Object> content = new HashMap<>();
        content.put("role", "model");
        content.put("parts", parts);
        return content;
    }

    private static class ToolAcc {
        String id;
        String name;
        final Map<String, Object> arguments = new HashMap<>();
        String thoughtSignature;
    }
}
