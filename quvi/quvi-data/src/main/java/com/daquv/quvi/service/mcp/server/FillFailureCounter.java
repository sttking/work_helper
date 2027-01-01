package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 같은 사람이 같은 표로 {@code MakeDataResponse} 를 연속으로 못 채운 횟수. 세션 없는 MCP revision 에서는 호출자를 세션으로
 * 가를 수 없어 (사람, 대상 표)를 열쇠로 쓴다.
 *
 * <p>in-process(단일 인스턴스; multi-instance 공유는 범위 밖) — 다른 인스턴스가 받은 호출은 세지 못해 출구가 늦게 나올 뿐
 * 틀린 동작은 아니다. 성공하면 지우고, {@code ttl} 동안 실패가 없으면 만료한다.
 */
final class FillFailureCounter {

    private static final int MAX_KEYS = 1000;

    private final Clock clock;
    private final long ttlMs;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    private record Entry(int failures, long lastAt) {
    }

    FillFailureCounter(Clock clock, long ttlMs) {
        this.clock = clock;
        this.ttlMs = ttlMs;
    }

    /** 이 실패까지 포함한 연속 실패 횟수. */
    synchronized int failed(String key) {
        long now = clock.millis();
        evict(now);
        Entry previous = entries.remove(key);
        int failures = (previous == null ? 0 : previous.failures()) + 1;
        entries.put(key, new Entry(failures, now));
        return failures;
    }

    synchronized void succeeded(String key) {
        entries.remove(key);
    }

    // 접근 순서로 다시 넣으므로 맨 앞이 가장 오래 잠잠했던 열쇠다.
    private void evict(long now) {
        var it = entries.entrySet().iterator();
        while (it.hasNext() && (now - it.next().getValue().lastAt() > ttlMs || entries.size() > MAX_KEYS)) {
            it.remove();
        }
    }
}
