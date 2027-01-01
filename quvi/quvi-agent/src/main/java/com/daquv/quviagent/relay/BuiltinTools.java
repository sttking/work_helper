package com.daquv.quviagent.relay;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpToolSpec;

/**
 * quring 에만 있는 도구 — 오케스트레이터가 자기 도구로 하지 못하는 것(Canvas·앱·context·트리거·감사·운영·설정)을 릴레이가 붙은 MCP
 * 서버의 도구와 함께 낸다. 어느 도구를 내는지는 그 턴의 사람과 대화가 정한다.
 *
 * <p>계약: {@link #call} 은 던지지 않고 {@link com.daquv.quviagent.runtime.tool.ToolResponse} 봉투를 돌려준다. 같은 이름의 MCP 도구보다
 * 앞선다 — 자체 루프와 같다.
 */
public interface BuiltinTools {

    BuiltinTools NONE = new BuiltinTools() {
        @Override
        public List<McpToolSpec> specs() {
            return List.of();
        }

        @Override
        public boolean offers(String name) {
            return false;
        }

        @Override
        public String call(String toolCallId, String name, Map<String, Object> arguments) {
            throw new IllegalStateException("no built-in tool " + name);
        }
    };

    /** 이 턴의 사람에게 주는 일하는 규칙과 custom context — 릴레이에 실리면 MCP {@code initialize} 의 {@code instructions} 로 간다. 없으면 빈 글이다. */
    default String instructions() {
        return "";
    }

    /** 이 턴에만 맞는 것 — 턴을 연 말 앞에 싣는다. 부를 때마다 읽는다. 없으면 빈 글이다. */
    default String preamble() {
        return "";
    }

    /** 이 턴의 사람에게 그림이 열렸는가 — 닫혔으면 붙은 서버의 결과에 온 그림을 오케스트레이터에게 넘기지 않는다. */
    default boolean showsImages() {
        return false;
    }

    /** {@code toolCallId} 의 결과에 붙는 그림 — 한 번 꺼내면 없다. */
    default List<McpCallResult.Image> takeImages(String toolCallId) {
        return List.of();
    }

    /** 이 턴에 오케스트레이터 자신의 도구로도 하지 못하는 일 — quring 의 도구 이름과 {@code view} 다({@code WorkflowToken#ownToolsOff}). */
    default Set<String> ownToolsOff() {
        return Set.of();
    }

    /** 붙은 서버의 이 도구를 오케스트레이터에게 내지도 부르게 하지도 않는가 — quring 의 도구가 대신 부르는 것이다. */
    default boolean hides(String servedTool) {
        return false;
    }

    /** 지금 내는 도구들. 부를 때마다 읽는다 — 그 사람의 역할이 그새 바뀌었으면 다른 목록이다. */
    List<McpToolSpec> specs();

    boolean offers(String name);

    String call(String toolCallId, String name, Map<String, Object> arguments);
}
