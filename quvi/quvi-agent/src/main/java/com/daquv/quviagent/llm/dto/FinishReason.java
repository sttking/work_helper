package com.daquv.quviagent.llm.dto;

/**
 * 여러 LLM provider(Claude/GPT/Gemini/VLLM/OpenRouter)의 종료 사유를 통일한 enum.
 * provider별 raw finish_reason/stop_reason 문자열은 각 Parser에서 이 enum으로 정규화된다.
 */
public enum FinishReason {
    /** 모델이 tool 호출 없이 정상 종료 (직접 답변 제출) */
    STOP,
    /** 모델이 tool 호출로 종료 */
    TOOL_CALLS,
    /** max_tokens 도달 */
    LENGTH,
    /** safety / content filter로 종료 */
    CONTENT_FILTER,
    /** 그 외 정의되지 않은 종료 사유 */
    OTHER;

    /**
     * OpenAI Chat Completions 호환 (VLLM/OpenRouter) finish_reason 문자열을 enum으로 매핑.
     */
    public static FinishReason fromOpenAi(String raw) {
        if (raw == null) return STOP;
        switch (raw) {
            case "stop": return STOP;
            case "tool_calls":
            case "function_call": return TOOL_CALLS;
            case "length":
            case "max_completion_tokens": return LENGTH;
            case "content_filter": return CONTENT_FILTER;
            default: return OTHER;
        }
    }

    /**
     * OpenAI Responses API 의 {@code status:"incomplete"} 응답 {@code incomplete_details.reason} 을 enum으로 매핑.
     */
    public static FinishReason fromOpenAiIncomplete(String reason) {
        if (reason == null) return OTHER;
        switch (reason) {
            case "max_output_tokens": return LENGTH;
            case "content_filter": return CONTENT_FILTER;
            default: return OTHER;
        }
    }

    /**
     * Anthropic Claude stop_reason 문자열을 enum으로 매핑.
     */
    public static FinishReason fromClaude(String raw) {
        if (raw == null) return STOP;
        switch (raw) {
            case "end_turn":
            case "stop_sequence": return STOP;
            case "tool_use": return TOOL_CALLS;
            // context window 가 차서 멈춘 것도 출력이 끊긴 답이다 — OTHER 로 보내면 같은 요청을 그대로 되풀이한다.
            case "max_tokens":
            case "model_context_window_exceeded": return LENGTH;
            case "refusal": return CONTENT_FILTER;
            default: return OTHER;
        }
    }

    /**
     * Gemini finishReason 문자열을 enum으로 매핑.
     */
    public static FinishReason fromGemini(String raw) {
        if (raw == null) return STOP;
        switch (raw) {
            case "STOP": return STOP;
            case "MAX_TOKENS": return LENGTH;
            case "SAFETY":
            case "RECITATION":
            case "LANGUAGE":
            case "BLOCKLIST":
            case "PROHIBITED_CONTENT":
            case "SPII":
            case "ESCALATION":
            case "IMAGE_SAFETY":
            case "IMAGE_PROHIBITED_CONTENT":
            case "IMAGE_RECITATION": return CONTENT_FILTER;
            // tool 호출이 깨져 끝난 것이지 tool 호출로 끝난 것이 아니다 — TOOL_CALLS 로 보내면 호출 측이
            // "tool_calls 없는 TOOL_CALLS" 를 재시도 없는 치명 오류로 다룬다.
            case "MALFORMED_FUNCTION_CALL":
            case "UNEXPECTED_TOOL_CALL":
            case "TOO_MANY_TOOL_CALLS":
            case "MISSING_THOUGHT_SIGNATURE":
            case "MALFORMED_RESPONSE":
            case "IMAGE_OTHER":
            case "NO_IMAGE":
            case "PUP_LIMITED_DISABLED":
            case "OTHER":
            default: return OTHER;
        }
    }
}
