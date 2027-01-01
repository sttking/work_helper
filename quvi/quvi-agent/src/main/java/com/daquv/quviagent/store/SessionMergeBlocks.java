package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 머지 차단을 켠 대화 — 켜진 대화의 샌드박스에서 나간 머지와 기본 브랜치 쓰기는 quring 옆의 GitHub relay 가 거절한다
 * ({@code GET /internal/sessions/{id}} 의 {@code mergeBlocked}). 켠 적이 없으면 꺼져 있다.
 *
 * <p>불변식: 사람의 확인 없이 끄는 길을 만들지 않는다. 다른 대화나 트리거에 번지는 것은 켜는 쪽뿐이다.
 */
@Component
public class SessionMergeBlocks {

    private final QuringSessionRepository sessions;

    SessionMergeBlocks(QuringSessionRepository sessions) {
        this.sessions = sessions;
    }

    public boolean isOn(String sessionId) {
        return sessions.countMergeBlocked(sessionId) > 0;
    }

    /** @throws IllegalStateException 켤 대화의 줄이 없을 때 — 차단되지 않은 채 턴이 열리지 않게 */
    @Transactional
    public void set(String sessionId, boolean on) {
        if (!on) {
            sessions.unblockMerge(sessionId);
        } else if (sessions.blockMerge(sessionId, LocalDateTime.now(ZoneOffset.UTC)) == 0 && !isOn(sessionId)) {
            throw new IllegalStateException("no conversation to block merges in: " + sessionId);
        }
    }
}
