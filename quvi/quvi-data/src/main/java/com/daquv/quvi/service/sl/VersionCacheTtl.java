package com.daquv.quvi.service.sl;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * versionId 단위 process 캐시의 수명 시계. 캐시는 무효화 event 로 비워지지만 event 는 publish 한 JVM 에만 닿는다 —
 * 다중 instance 에서 다른 instance 의 쓰기는 이 TTL 안에 따라온다.
 *
 * <p>계약: 캐시를 읽는 모든 진입점이 먼저 {@link #renew} 를 부르고, {@code true} 면 그 version 의 entry 를 전부 버린다.
 * stamp 는 build 보다 먼저 찍힌다 — build 도중에 바뀐 값은 다음 TTL 에 따라온다.
 */
public final class VersionCacheTtl {

    /** 값을 바꾼 instance 가 아닌 쪽이 옛 값을 쓰는 최대 시간. 길수록 rebuild 가 드물고, 짧을수록 화면 변경이 빨리 먹는다. */
    public static final long DEFAULT_MILLIS = 60_000;

    private final long ttlMillis;
    private final LongSupplier clock;
    private final ConcurrentHashMap<Long, Long> stampedAt = new ConcurrentHashMap<>();

    public VersionCacheTtl() {
        this(DEFAULT_MILLIS, System::currentTimeMillis);
    }

    public VersionCacheTtl(long ttlMillis, LongSupplier clock) {
        this.ttlMillis = ttlMillis;
        this.clock = clock;
    }

    /**
     * @return 그 version 의 stamp 가 TTL 을 넘겨 새로 찍혔으면 true — 동시에 부른 thread 중 하나만 true 를 받는다.
     *         stamp 가 없던 첫 호출은 false.
     */
    public boolean renew(Long versionId) {
        long now = clock.getAsLong();
        Long at = stampedAt.putIfAbsent(versionId, now);
        if (at == null || now - at < ttlMillis) {
            return false;
        }
        return stampedAt.replace(versionId, at, now);
    }

    /** entry 를 build 한 쪽이 직접 넣을 때(eager load) 지금을 stamp 로 찍는다. */
    public void stamp(Long versionId) {
        stampedAt.put(versionId, clock.getAsLong());
    }

    public void forget(Long versionId) {
        stampedAt.remove(versionId);
    }

    public void clear() {
        stampedAt.clear();
    }
}
