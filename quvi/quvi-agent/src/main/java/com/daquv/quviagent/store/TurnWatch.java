package com.daquv.quviagent.store;

/**
 * 턴이 한 사람을 부른 순간 — 그 사람의 결정을 기다리기 시작했고, 턴이 끝났다. 저장소가 사건을 기록한 뒤에 부른다.
 *
 * <p>계약: 턴을 막지 않는다 — 부르는 쪽은 여기서 난 예외를 삼키고 턴을 잇는다. 턴을 일으킨 사람을 모르는 턴에서는 부르지 않는다.
 * 턴의 스레드가 그 Workflow 의 기록 락을 쥔 채 부르므로, 오래 걸리는 일(LLM 호출 등)은 자기 스레드로 넘긴다.
 */
public interface TurnWatch {

    /**
     * @param entryKind {@code question | confirmation}
     * @param entryId   기다리는 질문·쓰기 확인의 스트림 id
     */
    default void waiting(String sessionId, String workflowId, String person, String entryKind, String entryId) {
    }

    /** @param status {@code completed | interrupted | failed | error} */
    default void ended(String sessionId, String workflowId, String person, String status) {
    }

    /** 제목이 비어 있던 대화에 첫 말로 임시 제목이 채워졌다. */
    default void titledProvisionally(String sessionId, String provisionalTitle) {
    }
}
