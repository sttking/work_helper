package com.daquv.quviagent.areas;

import java.util.Map;

import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;

/**
 * 화면의 도구에 그 화면의 영역을 얹는다 — {@code area} 를 단 호출은 영역으로, 없는 호출은 본래 도구로 간다. Memory·Skill 화면처럼 화면마다 제
 * 도구가 이미 있는 곳이라 영역이 새 도구 없이 그 도구의 인자가 된다.
 *
 * <p>트랩: 본래 도구의 인자에 {@code area} 칸이 생기면 이 갈림이 그 칸을 가로챈다 — 본래 도구는 {@code area} 를 쓰지 않는다.
 */
final class AreaMount implements ToolHandler {

    private final ToolHandler host;
    private final ToolHandler areas;

    AreaMount(ToolHandler host, ToolHandler areas) {
        this.host = host;
        this.areas = areas;
    }

    static boolean onArea(Map<String, Object> arguments) {
        return arguments != null && arguments.get("area") instanceof String s && !s.isBlank();
    }

    @Override
    public boolean canHandle(String toolName) {
        return host.canHandle(toolName);
    }

    private boolean routesToAreas(String toolName, Map<String, Object> arguments) {
        return areas.canHandle(toolName) && onArea(arguments);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments)
            throws Exception {
        return routesToAreas(toolName, arguments) ? areas.execute(control, toolCallId, toolName, arguments)
                : host.execute(control, toolCallId, toolName, arguments);
    }

    @Override
    public boolean leavesNothingToRead(String toolName, Map<String, Object> arguments) {
        return !routesToAreas(toolName, arguments) && host.leavesNothingToRead(toolName, arguments);
    }
}
