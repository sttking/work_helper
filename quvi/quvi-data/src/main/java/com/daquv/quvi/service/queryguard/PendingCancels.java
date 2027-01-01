package com.daquv.quvi.service.queryguard;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 짝(실행 시작)보다 먼저 도착한 취소 요청의 예약 — Query Guard 의 인스턴스 로컬 레지스트리들이 같은 규칙으로 쓴다.
 * thread-safe. runId 는 null 이 아니어야 한다(검사는 호출자 몫).
 */
final class PendingCancels {

    // 시각을 함께 두는 이유는 누수다: 다른 인스턴스에서 도는 실행을 취소하면 짝이 이 프로세스에 영영 오지 않는다.
    // 예약은 몇 초짜리 의미라 이보다 오래된 것은 짝이 오지 않은 것으로 보고 reserve 때 버린다.
    private static final long TTL_MS = 60_000L;

    private final Map<String, Long> reservedAt = new ConcurrentHashMap<>();
    private final LongSupplier nowMillis;

    PendingCancels() {
        this(System::currentTimeMillis);
    }

    PendingCancels(LongSupplier nowMillis) {
        this.nowMillis = nowMillis;
    }

    void reserve(String runId) {
        long now = nowMillis.getAsLong();
        reservedAt.entrySet().removeIf(e -> now - e.getValue() > TTL_MS);
        reservedAt.put(runId, now);
    }

    /** 예약을 지운다. 예약이 있었으면 true — 호출자는 그때 바로 끊는다. */
    boolean consume(String runId) {
        return reservedAt.remove(runId) != null;
    }
}
