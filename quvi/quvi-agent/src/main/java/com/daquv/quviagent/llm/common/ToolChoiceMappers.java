package com.daquv.quviagent.llm.common;

import java.util.HashMap;
import java.util.Map;
import java.util.List;

import com.daquv.quviagent.llm.dto.ToolChoice;

/**
 * Provider-agnostic {@link ToolChoice} → provider wire format 변환 헬퍼.
 * 각 RequestBuilder 가 호출.
 */
public final class ToolChoiceMappers {

    private ToolChoiceMappers() {}

    /**
     * OpenAI Chat Completions 호환 (vLLM / OpenRouter) wire 값으로 변환.
     * <ul>
     *     <li>{@link ToolChoice.Auto} → {@code "auto"}</li>
     *     <li>{@link ToolChoice.Required} → {@code "required"}</li>
     *     <li>{@link ToolChoice.None} → {@code "none"}</li>
     *     <li>{@link ToolChoice.Specific} → {@code {type:"function", function:{name}}}</li>
     * </ul>
     *
     * @return wire 값 (String 또는 Map). null 입력 → null 반환 (호출 측이 필드 자체를 생략).
     */
    public static Object toOpenAi(ToolChoice choice) {
        if (choice == null) return null;
        if (choice instanceof ToolChoice.Auto) return "auto";
        if (choice instanceof ToolChoice.Required) return "required";
        if (choice instanceof ToolChoice.None) return "none";
        if (choice instanceof ToolChoice.Specific s) {
            Map<String, Object> map = new HashMap<>();
            map.put("type", "function");
            Map<String, Object> func = new HashMap<>();
            func.put("name", s.name());
            map.put("function", func);
            return map;
        }
        throw new IllegalStateException("Unknown ToolChoice subtype: " + choice.getClass());
    }

    /**
     * OpenAI Responses API (GPT) wire 값. Chat Completions 와 문자열 값은 같고, 특정 tool 지정만
     * {@code {type:"function", name}} 로 평평하다.
     *
     * @return wire 값 (String 또는 Map). null 입력 → null 반환 (호출 측이 필드 자체를 생략).
     */
    public static Object toOpenAiResponses(ToolChoice choice) {
        if (choice instanceof ToolChoice.Specific s) {
            Map<String, Object> map = new HashMap<>();
            map.put("type", "function");
            map.put("name", s.name());
            return map;
        }
        return toOpenAi(choice);
    }

    /**
     * Anthropic Claude Messages API wire 값 (Map) 으로 변환.
     * <ul>
     *     <li>{@link ToolChoice.Auto} → {@code {type:"auto"}}</li>
     *     <li>{@link ToolChoice.Required} → {@code {type:"any"}}</li>
     *     <li>{@link ToolChoice.None} → {@code {type:"none"}}</li>
     *     <li>{@link ToolChoice.Specific} → {@code {type:"tool", name}}</li>
     * </ul>
     * <p>
     * {@code disable_parallel_tool_use} 토글은 호출 측이 결과 Map 에 직접 추가 (이 메서드는 base 만 만듦).
     *
     * @return base wire Map. null 입력 → null 반환.
     */
    public static Map<String, Object> toClaude(ToolChoice choice) {
        if (choice == null) return null;
        Map<String, Object> map = new HashMap<>();
        if (choice instanceof ToolChoice.Auto) {
            map.put("type", "auto");
        } else if (choice instanceof ToolChoice.Required) {
            map.put("type", "any");
        } else if (choice instanceof ToolChoice.None) {
            map.put("type", "none");
        } else if (choice instanceof ToolChoice.Specific s) {
            map.put("type", "tool");
            map.put("name", s.name());
        } else {
            throw new IllegalStateException("Unknown ToolChoice subtype: " + choice.getClass());
        }
        return map;
    }

    /**
     * Gemini {@code toolConfig.functionCallingConfig} wire 값으로 변환.
     * <ul>
     *     <li>{@link ToolChoice.Auto} → {@code {mode:"AUTO"}}</li>
     *     <li>{@link ToolChoice.Required} → {@code {mode:"ANY"}}</li>
     *     <li>{@link ToolChoice.None} → {@code {mode:"NONE"}}</li>
     *     <li>{@link ToolChoice.Specific} → {@code {mode:"ANY", allowedFunctionNames:[name]}}</li>
     * </ul>
     *
     * @return {@code functionCallingConfig} wire Map. null 입력 → null 반환.
     */
    public static Map<String, Object> toGeminiFunctionCallingConfig(ToolChoice choice) {
        if (choice == null) return null;
        Map<String, Object> config = new HashMap<>();
        if (choice instanceof ToolChoice.Auto) {
            config.put("mode", "AUTO");
        } else if (choice instanceof ToolChoice.Required) {
            config.put("mode", "ANY");
        } else if (choice instanceof ToolChoice.None) {
            config.put("mode", "NONE");
        } else if (choice instanceof ToolChoice.Specific s) {
            config.put("mode", "ANY");
            config.put("allowedFunctionNames", List.of(s.name()));
        } else {
            throw new IllegalStateException("Unknown ToolChoice subtype: " + choice.getClass());
        }
        return config;
    }
}
