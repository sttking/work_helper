package com.daquv.quvi.agent.common.tool;

import java.util.Map;

/**
 * 도구 호출 하나의 인자와 결과를 검사하는 관문(Guardrail) — {@link ToolDispatcher} 가 Tool Policy 다음, 핸들러 앞에서 감싼다.
 *
 * <p>계약: 인자를 막으면 {@code call} 을 부르지 않고 거절 봉투를 돌려준다. 결과를 막으면 {@code call} 은 이미 돌았고 그 대신 거절
 * 봉투를 돌려준다. {@code call} 이 던진 예외는 그대로 위로 간다.
 */
@FunctionalInterface
public interface ToolCallGuard {

    /** 검사하지 않는다 — test 와, 호출이 dispatcher 에 닿기 전에 표면에서 이미 검사받은 자리(MCP 표면)의 것. */
    ToolCallGuard NONE = (actingUserId, auditActor, tool, arguments, call) -> call.run(arguments);

    /**
     * @param actingUserId 인증된 행위자 — 그 사람의 Universe 규칙이 함께 걸린다. 없으면 null
     * @param auditActor   이벤트와 거절 줄에 남는 행위자
     * @param call         (가려졌을 수 있는) 인자로 도구를 부르는 일
     */
    String guard(String actingUserId, String auditActor, String tool, Map<String, Object> arguments, Call call)
            throws Exception;

    @FunctionalInterface
    interface Call {
        String run(Map<String, Object> arguments) throws Exception;
    }
}
