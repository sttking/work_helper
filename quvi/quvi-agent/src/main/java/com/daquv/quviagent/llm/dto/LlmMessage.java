package com.daquv.quviagent.llm.dto;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.content.LlmContent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * LLM 대화 메시지 DTO
 * role: "system" | "user" | "assistant" | "tool"
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmMessage {

    /** 메시지 역할: system, user, assistant, tool */
    private String role;

    /** 텍스트 내용 */
    private String content;

    /**
     * 멀티모달 parts. null 또는 empty면 {@link #content}가 사용된다.
     * provider RequestBuilder는 parts가 비어있지 않을 때 멀티모달 wire 포맷으로 직렬화한다.
     */
    private List<LlmContent> parts;

    /** assistant 메시지일 때 tool call 목록 (nullable) */
    private List<ToolCall> toolCalls;

    /** tool 메시지일 때 매칭 ID (nullable) */
    private String toolCallId;

    /** Gemini thinking model 전용: 생각 내용 */
    private String thinking;
    /** Gemini thinking model 전용: 생각 서명 (Base64) */
    private String thinkingSignature;
    /**
     * Claude 응답의 {@code redacted_thinking} 블록 암호문 — 지금 도는 도구 루프의 다음 요청에 받은 순서 그대로 되돌린다.
     * null 이면 싣지 않는다.
     */
    private List<String> redactedThinking;
    /**
     * Chat Completions 응답이 {@link #thinking} 을 실어 온 field 이름 — 다음 요청은 같은 이름으로 되돌린다. null 이면
     * 되돌리지 않는다(다른 provider 의 thinking 이거나 생각이 없던 응답).
     */
    private String reasoningField;
    /**
     * OpenRouter 응답의 {@code reasoning_details} — 서명·암호문이 들어 있어 다음 요청에 손대지 않고 되돌린다. null 이면
     * 싣지 않는다.
     */
    private List<Map<String, Object>> reasoningDetails;

    /**
     * Provider-specific 원본 content 객체 (round-trip 보존용).
     * Gemini: com.google.genai.types.Content (thought signature 등 provider 고유 메타데이터 포함)
     */
    private transient Object rawProviderContent;

    public static LlmMessage system(String content) {
        return LlmMessage.builder().role("system").content(content).build();
    }

    public static LlmMessage user(String content) {
        return LlmMessage.builder().role("user").content(content).build();
    }

    /** 멀티모달 user 메시지 (text + image 등). */
    public static LlmMessage userMultimodal(List<LlmContent> parts) {
        return LlmMessage.builder().role("user").parts(parts).build();
    }

    /** parts에 image가 하나라도 있으면 멀티모달 경로로 처리해야 함. */
    public boolean hasMultimodalParts() {
        return parts != null && !parts.isEmpty();
    }

    public static LlmMessage assistant(String content) {
        return LlmMessage.builder().role("assistant").content(content).build();
    }

    public static LlmMessage assistantWithToolCalls(List<ToolCall> toolCalls) {
        return LlmMessage.builder().role("assistant").toolCalls(toolCalls).build();
    }

    public static LlmMessage assistantWithToolCalls(List<ToolCall> toolCalls, String content) {
        return LlmMessage.builder().role("assistant").content(content).toolCalls(toolCalls).build();
    }

    public static LlmMessage assistantWithThinking(List<ToolCall> toolCalls, String content, String thinking, String thinkingSignature) {
        return LlmMessage.builder()
                .role("assistant")
                .content(content)
                .thinking(thinking)
                .thinkingSignature(thinkingSignature)
                .toolCalls(toolCalls)
                .build();
    }

    public static LlmMessage toolResult(String toolCallId, String content) {
        return LlmMessage.builder().role("tool").toolCallId(toolCallId).content(content).build();
    }
}
