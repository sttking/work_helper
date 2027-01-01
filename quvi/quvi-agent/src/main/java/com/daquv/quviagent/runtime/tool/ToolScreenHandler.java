package com.daquv.quviagent.runtime.tool;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.toolscreen.ToolResultStore;

import lombok.extern.slf4j.Slf4j;

/**
 * Tool Screen 이 붙은 도구의 결과를 화면이 그리도록 둔다 — 화면은 도구를 다시 부르지 않고 여기 둔 것을 받는다. 두지 못한 결과(실패한 호출,
 * 너무 큰 결과, 서브에이전트의 호출)는 붙지 않은 도구와 같다.
 *
 * <p>계약: 한 인스턴스는 한 턴의 것이다 — 붙은 화면의 목록은 턴이 시작할 때의 것이다. 도구가 스스로 밝힌 화면이 있어도 이것이 앞선다.
 */
@Slf4j
public final class ToolScreenHandler implements ToolHandler {

    private static final String NOTICE = "\n[The person sees this result drawn on a screen under your answer. Do not "
            + "list its items again or rebuild it as a table; write what matters in it and what to do next.]";

    /** 등록한 서버 이름과 그 서버가 스스로 붙인 도구 이름. */
    public record Target(String server, String tool) {
    }

    private final ToolGate gate;
    private final ToolResultStore results;
    private final String sessionId;
    private final String person;
    private final Map<String, Target> attached;
    private final Map<String, String> declared;
    private final ToolImages images;
    private final Set<String> kept = ConcurrentHashMap.newKeySet();
    private final Map<String, String> declaredOfCall = new ConcurrentHashMap<>();

    /**
     * @param person   이 턴을 시작한 사람 — 둔 결과는 그 사람의 것이다
     * @param attached 모델이 보는 도구 이름 → 화면이 붙은 도구
     * @param declared 모델이 보는 도구 이름 → 서버가 밝힌 화면의 주소. 붙은 화면이 없어지면 이것이 선다
     */
    public ToolScreenHandler(ToolGate gate, ToolResultStore results, String sessionId, String person,
                             Map<String, Target> attached, Map<String, String> declared, ToolImages images) {
        this.gate = gate;
        this.results = results;
        this.sessionId = sessionId;
        this.person = person;
        this.attached = Map.copyOf(attached);
        this.declared = Map.copyOf(declared);
        this.images = images;
    }

    // 붙은 서버의 도구다 — 무엇을 받는지는 그 서버가 정하고 스스로 거절한다.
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
        return attached.containsKey(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        ToolGate.Called result = gate.callStructured(control, toolCallId, toolName, arguments);
        McpCallResult.Done served = result.served();
        String text = images.show(control, toolName, result, result.text());
        if (served == null) {
            return text;
        }
        String own = declared.get(toolName);
        if (own != null) {
            declaredOfCall.put(toolCallId, own);
        }
        if (control.isChild() || !keep(control.workflowId(), toolCallId, attached.get(toolName), arguments, served)) {
            return text;
        }
        kept.add(toolCallId);
        return text + NOTICE;
    }

    // 도구는 이미 끝났다 — 두지 못한 것이 그 호출을 실패로 만들지 않는다.
    private boolean keep(String workflowId, String toolCallId, Target target, Map<String, Object> arguments,
                         McpCallResult.Done served) {
        try {
            return results.keep(new ToolResultStore.Call(sessionId, workflowId, toolCallId, person, target.server(),
                    target.tool()), arguments, served.content(), served.structured());
        } catch (RuntimeException e) {
            log.warn("the result of {} could not be kept for its Tool Screen: {}", target.tool(),
                    e.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public boolean keptResult(String toolCallId) {
        return kept.contains(toolCallId);
    }

    @Override
    public String screenOf(String toolCallId) {
        return declaredOfCall.get(toolCallId);
    }
}
