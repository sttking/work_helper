package com.daquv.quviagent.relay;

import com.daquv.quviagent.adapter.StopCause;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;

/**
 * 게이트를 지나는 호출이 속한 턴 — 이벤트를 내는 곳과 취소 여부, 그 호출 앞에 모델이 쓴 글.
 *
 * <p>계약: {@link #emit} 은 던지지 않는다. {@link #modelNote} 는 모델이 쓴 글이라 확정 문구가 아니다 — 쓰기 확인의
 * {@code summary} 에 섞지 않고 따로 싣는다.
 */
public interface GateWorkflow {

    String workflowId();

    boolean isCancelled();

    /** 취소된 까닭. 취소되지 않았거나 모르면 {@link StopCause#UNKNOWN}. */
    default StopCause stopCause() {
        return StopCause.UNKNOWN;
    }

    void emit(OrchestratorEvent event);

    /**
     * 웹 검색이 계정 연결을 기다린다 — 오케스트레이터가 스스로 도는 턴은 {@code notice} 를 답으로 끝난다. 호출의 결과를 돌려주기 전에 부른다.
     */
    default void needsAccountLink(String notice) {
    }

    /**
     * 그 사람이 붙은 서버에 동의하지 않았다 — 오케스트레이터가 스스로 도는 턴은 {@code notice} 를 답으로 끝난다. 턴이 서기 전에도 부른다: 그 턴이
     * 서면 끝난다. 끝낼 턴이 없는 자리에서는 경고로 남는다.
     */
    default void needsConsent(String notice) {
        emit(new OrchestratorEvent.Notice(workflowId(), "warn", notice));
    }

    /** 이 도구 호출 앞에 모델이 쓴 글. 없으면 null. */
    String modelNote(String toolCallId);
}
