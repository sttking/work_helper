package com.daquv.quviagent.relay;

import java.util.Map;

/** 서버가 물음과 함께 낸 화면(HTML)을 확인 카드가 기다리는 동안 두는 곳 — 그 턴을 연 사람만 받는다. */
public interface CardScreens {

    /**
     * @param callId 화면이 이것을 달라고 할 때 대는 이름
     * @param server 등록된 서버 이름. 붙은 서버가 하나뿐이면 {@code -}
     */
    record Place(String sessionId, String workflowId, String callId, String person, String server, String tool) {
    }

    /** @return 두었는가 */
    boolean put(Place place, Map<String, Object> arguments, String html);

    void drop(Place place);
}
