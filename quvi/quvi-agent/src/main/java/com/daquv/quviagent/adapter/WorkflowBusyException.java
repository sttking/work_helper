package com.daquv.quviagent.adapter;

/**
 * 다른 사람이 일으킨 턴이 도는 중이라 이 말은 그 턴에 합류할 수 없다 — 합류하면 그 사람의 권한으로 이 사람의 말이 일하게 된다. 도는 턴이
 * 끝난 뒤에 다시 말한다.
 */
public final class WorkflowBusyException extends RuntimeException {

    public WorkflowBusyException() {
        super("a workflow started by another person is running");
    }
}
