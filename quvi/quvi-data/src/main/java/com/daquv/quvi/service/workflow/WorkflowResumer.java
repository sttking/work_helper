package com.daquv.quvi.service.workflow;

import java.util.function.BooleanSupplier;

/**
 * 한 workflow 종류가 자기 실행을 다시 돌리는 방법 — {@code InterruptedWorkflowSweeper} 가 가져갈 workflow 를 종류별로 넘긴다.
 *
 * <p>계약: 종류마다 하나이고, workflow 를 이 인스턴스에 가져오는 일(pending 선점 또는 죽은 owner 의 인수)은 {@link #resume}
 * 에 넘긴 {@code take} 가 한다. 이 SPI 를 두지 않은 종류는 이어 가지 않는다.
 */
public interface WorkflowResumer {

    /** {@link com.daquv.quvi.entity.WorkflowType} 값. */
    String workflowType();

    /** 이 인스턴스가 이 workflow 를 돌리고 있거나 돌리려고 줄 세워 뒀는가 — 그러면 죽은 것으로 보지 않는다. */
    boolean runsHere(String workflowId);

    /**
     * workflow 를 마지막으로 저장된 대화부터(없으면 처음부터) 돈다. 호출 스레드를 붙들지 않는다.
     *
     * <p>함정: {@code take} 는 실제로 돌기 바로 전에 부르고, false 면 돌지 않는다. 줄 세우기 전에 부르면 가져간 시각이 시작으로
     * 적힌 뒤 줄에서 기다리는 동안 아무것도 저장하지 않아, 다른 인스턴스가 죽은 것으로 읽고 가져가 같은 workflow 가 두 번 돈다.
     */
    void resume(String workflowId, BooleanSupplier take);

    /**
     * 이어 가지 않고 끝낸 workflow 의 사유를 그 일을 맡긴 사람에게 남긴다. 호출 전에 workflow 는 이미 {@code error} 다.
     *
     * @param reason 사람이 읽는 사유
     */
    void giveUp(String workflowId, String reason);
}
