package com.daquv.quviagent.store;

/**
 * 사람이 대화에서 나가면 그 대화의 그 사람 것을 끝내는 기능 — 나감을 적는 것과 같은 트랜잭션에서 불린다. 다시 들어올 때도 그 전에 한 번 더
 * 불린다 — 나간 뒤에 늦게 적힌 것이 되살아나지 않게.
 */
public interface SessionDepartures {

    /** 사람이 한 일이 아닐 때의 Actor — 공지방이 Group 을 따라 내보냈거나, 다시 들어올 때 남은 것을 끝냈다. */
    String ACTOR = "conversation-left";

    /** @param actor 나간 사람, 내보낸 사람, 또는 {@link #ACTOR} */
    void left(String sessionId, String person, String actor);
}
