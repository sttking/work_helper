package com.daquv.quviagent.mcp;

import java.util.Map;

/**
 * 서버가 낸 물음에 대한 사람의 답 — 같은 {@code tools/call} 을 다시 보낼 때 싣는다.
 *
 * @param action  {@code accept} · {@code decline} · {@code cancel}
 * @param content {@code accept} 일 때의 입력 값. 아니면 빈 맵
 */
public record McpAnswer(String inputKey, String requestState, String action, Map<String, Object> content) {

    public static final String ACCEPT = "accept";
    public static final String DECLINE = "decline";

    public McpAnswer {
        content = content == null ? Map.of() : content;
    }

    public static McpAnswer accept(McpCallResult.InputRequired ask, Map<String, Object> content) {
        return new McpAnswer(ask.inputKey(), ask.requestState(), ACCEPT, content);
    }

    public static McpAnswer decline(McpCallResult.InputRequired ask) {
        return new McpAnswer(ask.inputKey(), ask.requestState(), DECLINE, Map.of());
    }

    @Override
    public String toString() {
        return "McpAnswer[action=" + action + "]";
    }
}
