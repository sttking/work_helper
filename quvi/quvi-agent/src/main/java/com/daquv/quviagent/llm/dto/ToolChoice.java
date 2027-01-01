package com.daquv.quviagent.llm.dto;

/**
 * Provider-agnostic tool_choice 표현. {@link LlmRequest#toolChoice} 필드의 타입.
 * <p>
 * 각 provider 의 RequestBuilder 가 자기 wire format 으로 변환:
 * <ul>
 *     <li>{@link Auto} → OpenAI {@code "auto"} / Claude {@code {type:"auto"}} / Gemini {@code mode:"AUTO"}</li>
 *     <li>{@link Required} → OpenAI {@code "required"} / Claude {@code {type:"any"}} / Gemini {@code mode:"ANY"}</li>
 *     <li>{@link None} → OpenAI {@code "none"} / Claude {@code {type:"none"}} / Gemini {@code mode:"NONE"}</li>
 *     <li>{@link Specific} → OpenAI {@code {type:"function", function:{name}}} /
 *         Claude {@code {type:"tool", name}} / Gemini {@code mode:"ANY" + allowedFunctionNames:[name]}</li>
 * </ul>
 * <p>
 * 호출 측은 상수 ({@link #AUTO}, {@link #REQUIRED}, {@link #NONE}) 또는 {@link #specific(String)} 사용.
 */
public sealed interface ToolChoice
        permits ToolChoice.Auto, ToolChoice.Required, ToolChoice.None, ToolChoice.Specific {

    /** 모델이 tool 호출 여부를 자율 결정 (provider 기본값). */
    record Auto() implements ToolChoice {
        @Override public String toString() { return "auto"; }
    }

    /** 모델이 반드시 하나의 tool 을 호출 (어느 것인지는 모델이 결정). */
    record Required() implements ToolChoice {
        @Override public String toString() { return "required"; }
    }

    /** tool 호출 금지 — 자연어 답변 강제. */
    record None() implements ToolChoice {
        @Override public String toString() { return "none"; }
    }

    /**
     * 모델이 반드시 지정된 이름의 tool 을 호출.
     * Gemini 는 {@code allowedFunctionNames} 한 원소 리스트로 매핑.
     */
    record Specific(String name) implements ToolChoice {
        public Specific {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Specific tool choice requires a non-blank name");
            }
        }
        @Override public String toString() { return "specific(" + name + ")"; }
    }

    ToolChoice AUTO = new Auto();
    ToolChoice REQUIRED = new Required();
    ToolChoice NONE = new None();

    static ToolChoice specific(String name) {
        return new Specific(name);
    }
}
