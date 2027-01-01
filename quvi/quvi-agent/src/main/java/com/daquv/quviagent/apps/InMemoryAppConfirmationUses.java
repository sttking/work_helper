package com.daquv.quviagent.apps;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 한 프로세스 안의 확인 표 쓰기 — 인스턴스를 넘어 보이지 않는다. 시험과 DB 없는 실행용이고, 이중화 배포는 {@link DbAppConfirmationUses} 를 쓴다. */
public final class InMemoryAppConfirmationUses implements AppConfirmationUses {

    private final Map<String, Instant> used = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryAppConfirmationUses(Clock clock) {
        this.clock = clock;
    }

    @Override
    public boolean claim(String confirmationId, Instant expiresAt) {
        Instant now = clock.instant();
        used.values().removeIf(exp -> exp.isBefore(now));
        return used.putIfAbsent(confirmationId, expiresAt) == null;
    }
}
