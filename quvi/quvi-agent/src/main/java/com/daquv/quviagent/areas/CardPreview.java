package com.daquv.quviagent.areas;

/** 확인 카드에 함께 설 화면 — 카드가 기다리는 동안만 두고, 그 턴을 연 사람만 받는다. */
public interface CardPreview {

    /** @param callId 화면이 이 미리 보기를 달라고 할 때 대는 이름 */
    record Place(String sessionId, String workflowId, String callId, String person) {
    }

    /** @return 두었는가 */
    boolean put(Place place);

    void drop(Place place);
}
