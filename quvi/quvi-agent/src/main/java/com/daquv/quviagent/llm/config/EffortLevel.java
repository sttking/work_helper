package com.daquv.quviagent.llm.config;

import java.util.Locale;

/**
 * LLM thinking/reasoning effort level.
 * 프로바이더별로 다른 파라미터에 매핑된다.
 * <ul>
 *   <li>GPT·OpenRouter: {@code reasoning.effort}/{@code reasoning_effort} (none/low/medium/high)</li>
 *   <li>Gemini 3: {@code thinkingLevel} (LOW/MEDIUM/HIGH, NONE은 thinkingBudget으로 폴백)</li>
 *   <li>Claude: {@code output_config.effort} (low/medium/high, NONE은 생략 → 기본 high)</li>
 *   <li>vLLM: 모델 계열마다 다르다 — {@code VllmReasoningFamily}</li>
 * </ul>
 */
public enum EffortLevel {
    NONE, LOW, MEDIUM, HIGH;

    /**
     * DB/설정의 String → enum. null/빈값이면 null 반환.
     *
     * @throws IllegalArgumentException 허용하지 않는 값 — 메시지에 그 값을 싣는다
     */
    public static EffortLevel fromString(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            // 요청을 조립하는 모든 provider 에서 이 예외가 나므로, 맨 "No enum constant" 로는 어느 설정이 원인인지 알 수 없다
            throw new IllegalArgumentException("Unsupported effort: '" + value
                    + "'. Supported values: none, low, medium, high", e);
        }
    }

    /**
     * GPT reasoning.effort 값.
     */
    public String toGptEffort() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Gemini 3 thinkingLevel 값.
     * NONE이면 null 반환 (thinkingBudget으로 폴백).
     */
    public String toGeminiThinkingLevel() {
        return this == NONE ? null : name();
    }

    /**
     * Claude adaptive thinking output_config.effort 값.
     * NONE이면 null 반환 (effort 파라미터 생략 → 기본값 high).
     */
    public String toClaudeEffort() {
        return this == NONE ? null : name().toLowerCase(Locale.ROOT);
    }
}
