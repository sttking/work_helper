package com.daquv.quviagent.llm.claude;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import com.daquv.quviagent.llm.dto.ClaudeResponseDto;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.common.LlmEmptyResponseException;
import com.daquv.quviagent.llm.common.LlmResponseParseException;

class ClaudeResponseParser {

    LlmResponse parseStructured(ClaudeResponseDto responseDto, String rawBody) {
        if (responseDto == null) {
            throw new LlmEmptyResponseException("Claude API response is empty", "Claude");
        }

        if (responseDto.hasError()) {
            ClaudeResponseDto.Error error = responseDto.getError();
            String errorMessage = "Claude API error";
            if (error.getError() != null) {
                errorMessage += ": " + error.getError().getMessage();
            }
            throw new LlmResponseParseException(errorMessage, "Claude");
        }

        if (!responseDto.isSuccessful()) {
            throw new LlmEmptyResponseException("Claude API response failed", "Claude");
        }

        // text 는 블록마다 이어 붙인다 — ClaudeStreamAccumulator 가 delta 를 한 버퍼에 쌓는 것과 같아야 streaming 여부로 답이 갈리지 않는다
        StringBuilder text = null;
        // thinking 은 한 블록의 (글, 서명) 쌍만 남긴다 — 여러 블록을 이은 서명은 어느 블록의 서명도 아니라 되돌리면 400 이다
        String thinkingContent = null;
        String thinkingSignature = null;
        List<String> redactedThinking = new ArrayList<>();
        List<ToolCall> toolCalls = new ArrayList<>();

        for (ClaudeResponseDto.Content contentItem : responseDto.getContent()) {
            if ("thinking".equals(contentItem.getType())) {
                thinkingContent = contentItem.getThinking();
                thinkingSignature = contentItem.getSignature();
            } else if ("redacted_thinking".equals(contentItem.getType())) {
                redactedThinking.add(contentItem.getData());
            } else if ("text".equals(contentItem.getType())) {
                text = append(text, contentItem.getText());
            } else if ("tool_use".equals(contentItem.getType())) {
                toolCalls.add(ToolCall.builder()
                        .id(contentItem.getId())
                        .name(contentItem.getName())
                        .arguments(contentItem.getInput() != null ? contentItem.getInput() : new HashMap<>())
                        .build());
            }
        }

        String textContent = text != null ? text.toString() : null;

        LlmResponse result;
        if (!toolCalls.isEmpty()) {
            result = LlmResponse.ofToolCalls(toolCalls, textContent, thinkingContent, thinkingSignature, rawBody);
        } else {
            FinishReason finishReason = FinishReason.fromClaude(responseDto.getStopReason());
            result = LlmResponse.ofText(
                    textContent != null ? textContent.trim() : "",
                    thinkingContent,
                    rawBody,
                    finishReason);
            result.setThinkingSignature(thinkingSignature);
        }
        result.setRedactedThinking(redactedThinking.isEmpty() ? null : redactedThinking);

        if (responseDto.getUsage() != null) {
            ClaudeResponseDto.Usage u = responseDto.getUsage();
            // Claude 의 input_tokens 는 캐시를 뺀 잔여라 TokenUsage 의 "총 입력" 의미로 맞추려면 캐시분을 더해야 한다
            int totalInput = u.getInputTokens() + u.getCacheReadInputTokens() + u.getCacheCreationInputTokens();
            result.setUsage(TokenUsage.builder()
                    .inputTokens(totalInput)
                    .outputTokens(u.getOutputTokens())
                    .totalTokens(totalInput + u.getOutputTokens())
                    .cachedInputTokens(u.getCacheReadInputTokens() > 0 ? u.getCacheReadInputTokens() : null)
                    .cacheWriteTokens(u.getCacheCreationInputTokens() > 0 ? u.getCacheCreationInputTokens() : null)
                    .provider("claude")
                    .build());
        }
        return result;
    }

    private static StringBuilder append(StringBuilder buffer, String part) {
        StringBuilder out = buffer != null ? buffer : new StringBuilder();
        if (part != null) {
            out.append(part);
        }
        return out;
    }
}
