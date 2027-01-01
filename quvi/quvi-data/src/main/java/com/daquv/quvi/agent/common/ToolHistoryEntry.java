package com.daquv.quvi.agent.common;

import java.util.Map;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Tool 호출 한 건의 기록 (reasoning + toolCall JSON + 응답).
 * AbstractToolCallingNode 루프에서 매 tool 실행마다 한 entry가 누적된다.
 * toolCall JSON 은 {@code {"tool": ..., "arguments": {...}}} 이다 — 읽을 때는 {@link #toolName()}·{@link #arguments()} 로 읽는다.
 */
@Slf4j
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ToolHistoryEntry {
    private static final TypeReference<Map<String, Object>> TOOL_CALL_TYPE = new TypeReference<>() {};

    private String reasoning;
    private String toolCall;
    private String toolResponse;

    // get 접두가 없는 이름이라 Jackson 이 property 로 잡지 않는다 — getToolName 으로 바꾸면 저장되는 state 에 칸이 늘어난다.
    /** 비었거나 깨졌거나 {@code tool} 이 문자열이 아니면 null. */
    public String toolName() {
        Map<String, Object> call = readToolCall();
        return call != null && call.get("tool") instanceof String tool ? tool : null;
    }

    /** 비었거나 깨졌거나 {@code arguments} 가 객체가 아니면 null. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> arguments() {
        Map<String, Object> call = readToolCall();
        return call != null && call.get("arguments") instanceof Map<?, ?> arguments
                ? (Map<String, Object>) arguments : null;
    }

    private Map<String, Object> readToolCall() {
        if (toolCall == null || toolCall.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readValue(toolCall, TOOL_CALL_TYPE);
        } catch (JsonProcessingException e) {
            log.warn("toolCall JSON 파싱 실패: {}", e.toString());
            return null;
        }
    }
}
