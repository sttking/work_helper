package com.daquv.quvi.agent.event;

/**
 * node 라이프사이클 트리거 이벤트.
 * 데이터는 실어 나르지 않는다 — 리스너가 nodeId로 직접 조회해서 필요한 상태를 가져가도록 설계.
 */
public record NodeLifecycleEvent(
        String nodeId,
        EventType type
) {
    public enum EventType {
        STARTED, COMPLETED, ERROR
    }
}
