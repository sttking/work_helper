package com.daquv.quviagent.relay;

/**
 * 턴 토큰이 가리키는 (사람, 대화, 턴). 사람의 quvi 토큰은 {@code gate} 안의 upstream 클라이언트가 들고 있고 여기서
 * 꺼내 볼 수 없다.
 */
public record WorkflowBinding(String owner, String sessionId, String workflowId, ToolGate gate, GateWorkflow workflow,
                              BuiltinTools builtins) {

    public WorkflowBinding(String owner, String sessionId, String workflowId, ToolGate gate, GateWorkflow workflow) {
        this(owner, sessionId, workflowId, gate, workflow, BuiltinTools.NONE);
    }
}
