package com.daquv.quviagent.llm.gemini;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.ToolCall;

/**
 * {@code functionCall.id} ↔ tool 메시지의 {@code toolCallId} 짝 맞추기.
 *
 * <p>Gemini 3 는 functionCall 마다 고유 id 를 주고, functionResponse 가 같은 id 를 들고 와야 결과를
 * 그 호출에 붙인다. id 를 주지 않는 모델에서는 함수 이름이 ToolCall id 를 대신한다 — 그 경우 wire 에는
 * id 를 싣지 않는다(받지 않은 id 를 만들어 보내지 않는다).
 */
final class GeminiCallIds {

    private final Map<String, String> nameById = new HashMap<>();

    static String idOrName(String id, String name) {
        return id != null && !id.isBlank() ? id : name;
    }

    /** {@code null} 이면 wire 에 id 를 싣지 않는다. */
    static String wireId(ToolCall call) {
        String id = call.getId();
        return id != null && !id.isBlank() && !id.equals(call.getName()) ? id : null;
    }

    void register(List<ToolCall> calls) {
        if (calls == null) {
            return;
        }
        for (ToolCall call : calls) {
            if (call.getId() != null && call.getName() != null) {
                nameById.put(call.getId(), call.getName());
            }
        }
    }

    // 짝이 되는 호출을 못 찾으면 옛 규약(id 자리에 함수 이름)으로 읽는다.
    String nameFor(String toolCallId) {
        return nameById.getOrDefault(toolCallId, toolCallId);
    }

    String wireIdFor(String toolCallId) {
        String name = nameById.get(toolCallId);
        return name != null && !name.equals(toolCallId) ? toolCallId : null;
    }
}
