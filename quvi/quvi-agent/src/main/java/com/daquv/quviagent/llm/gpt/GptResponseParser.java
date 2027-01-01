package com.daquv.quviagent.llm.gpt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmResponseParseException;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Responses API 의 response 객체 → {@link LlmResponse}. 비스트림 본문과 스트림의 종료 event 가 같은 객체를 싣는다. */
class GptResponseParser {

    static final String PROVIDER = "GPT";

    private final ObjectMapper objectMapper;

    GptResponseParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    LlmResponse parse(JsonNode response, String rawBody) {
        String status = response.path("status").asText("");
        if ("failed".equals(status) || "cancelled".equals(status)) {
            JsonNode error = response.path("error");
            throw failure(textOrNull(error.path("code")),
                    error.path("message").asText("response status " + status));
        }

        StringBuilder content = new StringBuilder();
        StringBuilder refusal = new StringBuilder();
        StringBuilder thinking = new StringBuilder();
        List<ToolCall> toolCalls = new ArrayList<>();
        List<Map<String, Object>> items = new ArrayList<>();

        for (JsonNode item : response.path("output")) {
            items.add(objectMapper.convertValue(item, new TypeReference<Map<String, Object>>() {}));
            switch (item.path("type").asText("")) {
                case "message" -> {
                    for (JsonNode part : item.path("content")) {
                        String partType = part.path("type").asText("");
                        if ("output_text".equals(partType)) {
                            appendParagraph(content, part.path("text").asText(""));
                        } else if ("refusal".equals(partType)) {
                            appendParagraph(refusal, part.path("refusal").asText(""));
                        }
                    }
                }
                case "function_call" -> {
                    // 잘린 응답의 마지막 호출은 인자가 미완성이다 — 실행하지 않는다
                    if (!"incomplete".equals(item.path("status").asText(""))) {
                        toolCalls.add(toolCall(item));
                    }
                }
                case "reasoning" -> {
                    for (JsonNode summary : item.path("summary")) {
                        appendParagraph(thinking, summary.path("text").asText(""));
                    }
                }
                default -> {
                    // quvi-data 는 내장 도구를 싣지 않으므로 다른 item 은 오지 않는다
                }
            }
        }

        String thinkingText = thinking.length() > 0 ? thinking.toString() : null;
        FinishReason incompleteReason = "incomplete".equals(status)
                ? FinishReason.fromOpenAiIncomplete(textOrNull(response.path("incomplete_details").path("reason")))
                : null;
        LlmResponse result;
        if (!toolCalls.isEmpty()) {
            result = LlmResponse.ofToolCalls(toolCalls, content.length() > 0 ? content.toString() : null,
                    thinkingText, rawBody);
            // 완성된 호출은 실행하되, 출력이 잘렸다는 사실은 종료 사유로 남긴다 — TOOL_CALLS 면 잘린 응답이 끝난 응답으로 읽힌다
            if (incompleteReason != null) {
                result.setFinishReason(incompleteReason);
            }
        } else if (refusal.length() > 0) {
            // 빈 STOP 으로 내려보내면 호출 측은 "할 말 없음" 으로 재시도한다 — 거부 문구를 답으로 싣는다
            result = LlmResponse.ofText(refusal.toString(), thinkingText, rawBody, FinishReason.CONTENT_FILTER);
        } else {
            FinishReason finishReason = incompleteReason != null ? incompleteReason : FinishReason.STOP;
            result = LlmResponse.ofText(content.toString().trim(), thinkingText, rawBody, finishReason);
        }
        if (!items.isEmpty()) {
            result.setRawProviderContent(new ResponsesOutputItems(items));
        }
        result.setUsage(usage(response.path("usage")));
        return result;
    }

    /** 응답 status·error event 로 온 실패. 컨텍스트 초과면 압축 후 재시도 경로를 타도록 그 타입으로 올린다. */
    static LlmException failure(String code, String message) {
        String text = "GPT response failed" + (code != null ? " (" + code + ")" : "") + ": " + message;
        LlmResponseParseException failure = new LlmResponseParseException(text, PROVIDER);
        if (ContextOverflowException.indicatesOverflow(failure)) {
            return new ContextOverflowException("Context overflow: " + text, PROVIDER, failure);
        }
        return failure;
    }

    private ToolCall toolCall(JsonNode item) {
        String arguments = item.path("arguments").asText("");
        Map<String, Object> args;
        try {
            args = arguments.isEmpty()
                    ? new HashMap<>()
                    : objectMapper.readValue(arguments, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            args = ToolCall.unparsedArguments(arguments);
        }
        return ToolCall.builder()
                .id(textOrNull(item.path("call_id")))
                .name(textOrNull(item.path("name")))
                .arguments(args)
                .build();
    }

    private static TokenUsage usage(JsonNode usage) {
        if (!usage.isObject()) {
            return null;
        }
        return TokenUsage.builder()
                .inputTokens(usage.path("input_tokens").asInt(0))
                .outputTokens(usage.path("output_tokens").asInt(0))
                .totalTokens(usage.path("total_tokens").asInt(0))
                .cachedInputTokens(positiveOrNull(usage.path("input_tokens_details").path("cached_tokens")))
                .cacheWriteTokens(positiveOrNull(usage.path("input_tokens_details").path("cache_write_tokens")))
                .reasoningTokens(positiveOrNull(usage.path("output_tokens_details").path("reasoning_tokens")))
                .provider("gpt")
                .build();
    }

    private static Integer positiveOrNull(JsonNode node) {
        int value = node.asInt(0);
        return value > 0 ? value : null;
    }

    private static String textOrNull(JsonNode node) {
        return node.isTextual() ? node.asText() : null;
    }

    private static void appendParagraph(StringBuilder sb, String text) {
        if (text.isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append("\n\n");
        }
        sb.append(text);
    }
}
