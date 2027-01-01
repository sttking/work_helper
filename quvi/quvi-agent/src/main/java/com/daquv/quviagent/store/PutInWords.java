package com.daquv.quviagent.store;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 바깥 에이전트가 사람의 이름으로 보냈고 아직 대화에 서지 않은 말. 그 말에는 사람이 친 글과 가를 표시가 없어, 보낼 때 적어 두고 되돌아올 때
 * 꺼낸다 — 같은 글을 나중에 사람이 치면 그것은 사람의 말이다.
 */
final class PutInWords {

    private static final int KEPT = 500;

    private record Sent(String sessionId, String person, String text) {
    }

    private final Deque<Sent> sent = new ArrayDeque<>();

    synchronized void add(String sessionId, String person, String text) {
        if (sent.size() >= KEPT) {
            sent.removeFirst();
        }
        sent.addLast(new Sent(sessionId, person, text.strip()));
    }

    /** @return 적어 둔 말이었으면 true */
    synchronized boolean take(String sessionId, String person, String text) {
        return sent.removeFirstOccurrence(new Sent(sessionId, person, text.strip()));
    }
}
