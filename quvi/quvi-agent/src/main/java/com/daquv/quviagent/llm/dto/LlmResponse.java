package com.daquv.quviagent.llm.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmResponse {

    /** 텍스트 응답 (nullable) */
    private String content;

    /** tool 호출 목록 (nullable) */
    private List<ToolCall> toolCalls;

    /** 종료 사유 (provider-agnostic enum) */
    private FinishReason finishReason;

    /** thinking/reasoning 텍스트 (nullable) */
    private String thinking;

    /** thinking signature (Gemini thinking model 필수, Base64 string) */
    private String thinkingSignature;

    /** Claude 응답의 {@code redacted_thinking} 블록 암호문 — 받은 순서 그대로이며 그 밖의 provider 는 null. */
    private List<String> redactedThinking;

    /** Chat Completions 응답이 thinking 을 실어 온 field 이름({@code reasoning} | {@code reasoning_content}). 그 밖의 provider 는 null. */
    private String reasoningField;

    /** OpenRouter 응답의 {@code reasoning_details} — 받은 그대로이며 그 밖의 provider 는 null. */
    private List<Map<String, Object>> reasoningDetails;

    /** 토큰 사용량 (nullable) */
    private TokenUsage usage;

    /** 원본 응답 (디버깅용) */
    private String rawResponse;

    /**
     * Provider-specific 원본 content 객체 (round-trip 보존용).
     * Gemini: com.google.genai.types.Content (thought signature 등 provider 고유 메타데이터 포함)
     */
    private transient Object rawProviderContent;

    /**
     * tool call 응답인지 확인
     */
    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }

    /**
     * thinking 응답이 있는지 확인
     */
    public boolean hasThinking() {
        return thinking != null && !thinking.isEmpty();
    }

    /**
     * 텍스트 응답만 있는 LlmResponse 생성
     */
    public static LlmResponse ofText(String content, String rawResponse) {
        return ofText(content, null, rawResponse, FinishReason.STOP);
    }

    /**
     * 텍스트 + thinking 응답 LlmResponse 생성
     */
    public static LlmResponse ofText(String content, String thinking, String rawResponse) {
        return ofText(content, thinking, rawResponse, FinishReason.STOP);
    }

    /**
     * 텍스트 + thinking 응답 LlmResponse 생성 (finishReason 지정)
     */
    public static LlmResponse ofText(String content, String thinking, String rawResponse, FinishReason finishReason) {
        return LlmResponse.builder()
                .content(content)
                .thinking(thinking)
                .finishReason(finishReason != null ? finishReason : FinishReason.STOP)
                .rawResponse(rawResponse)
                .build();
    }

    /**
     * tool call 응답 LlmResponse 생성
     */
    public static LlmResponse ofToolCalls(List<ToolCall> toolCalls, String content, String rawResponse) {
        return LlmResponse.builder()
                .toolCalls(toolCalls)
                .content(content)
                .finishReason(FinishReason.TOOL_CALLS)
                .rawResponse(rawResponse)
                .build();
    }

    /**
     * tool call + thinking 응답 LlmResponse 생성
     */
    public static LlmResponse ofToolCalls(List<ToolCall> toolCalls, String content, String thinking, String thinkingSignature, String rawResponse) {
        return LlmResponse.builder()
                .toolCalls(toolCalls)
                .content(content)
                .thinking(thinking)
                .thinkingSignature(thinkingSignature)
                .finishReason(FinishReason.TOOL_CALLS)
                .rawResponse(rawResponse)
                .build();
    }

    /**
     * tool call + thinking 응답 LlmResponse 생성 (signature 없음)
     */
    public static LlmResponse ofToolCalls(List<ToolCall> toolCalls, String content, String thinking, String rawResponse) {
        return LlmResponse.builder()
                .toolCalls(toolCalls)
                .content(content)
                .thinking(thinking)
                .finishReason(FinishReason.TOOL_CALLS)
                .rawResponse(rawResponse)
                .build();
    }

    /**
     * 이 응답을 assistant LlmMessage로 변환한다.
     * rawProviderContent 등 provider 고유 메타데이터를 자동으로 보존하므로,
     * 호출자가 provider별 round-trip 세부사항을 알 필요가 없다.
     */
    public LlmMessage toAssistantMessage() {
        LlmMessage msg;
        if (thinking != null && !thinking.isBlank()) {
            msg = LlmMessage.assistantWithThinking(toolCalls, content, thinking, thinkingSignature);
        } else if (toolCalls != null && !toolCalls.isEmpty()) {
            // thinking 표시를 생략한 응답은 글이 비어도 서명은 온다 — 서명을 버리면 다음 tool loop 요청이 사고 블록 없이 나간다
            msg = LlmMessage.assistantWithThinking(toolCalls, content, thinking, thinkingSignature);
        } else {
            msg = LlmMessage.assistant(content != null ? content : "");
        }
        msg.setRawProviderContent(rawProviderContent);
        msg.setReasoningField(reasoningField);
        msg.setReasoningDetails(reasoningDetails);
        msg.setRedactedThinking(redactedThinking);
        return msg;
    }

}
