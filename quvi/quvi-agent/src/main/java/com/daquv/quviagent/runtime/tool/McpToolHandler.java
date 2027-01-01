package com.daquv.quviagent.runtime.tool;

import java.util.Map;
import java.util.Set;

import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;

/**
 * MCP 서버가 광고한 도구를 릴레이의 {@link ToolGate} 로 부른다 — 이 핸들러는 게이트 말고는 서버로 가는 길이 없다. 신원은
 * 게이트의 upstream 토큰이 싣고, 도구 인자에는 아무것도 더하지 않는다.
 */
public final class McpToolHandler implements ToolHandler {

    private final ToolGate gate;
    private final Set<String> names;
    private final ToolImages images;

    public McpToolHandler(ToolGate gate, Set<String> names) {
        this(gate, names, ToolImages.NONE);
    }

    public McpToolHandler(ToolGate gate, Set<String> names, ToolImages images) {
        this.images = images;
        this.gate = gate;
        this.names = Set.copyOf(names);
    }

    // 다른 서버의 도구다 — 무엇을 받는지는 그 서버가 정하고 스스로 거절한다.
    @Override
    public boolean judgesUndeclaredArguments(String toolName) {
        return true;
    }

    @Override
    public boolean asksAtGate() {
        return true;
    }

    @Override
    public boolean canHandle(String toolName) {
        return names.contains(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        ToolGate.Called result = gate.callStructured(control, toolCallId, toolName, arguments);
        return images.show(control, toolName, result, result.text());
    }
}
