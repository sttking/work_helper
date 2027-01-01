package com.daquv.quvi.service.sl;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * versionId 단위 process 캐시의 무효화 세대. build 는 입력을 읽기 전에 {@link #of} 를 잡아 두고, 넣기 직전에 같은
 * 값인지 본다 — 다르면 그 사이 무효화가 있었으니 그 결과는 바뀌기 전 입력으로 만든 것이다. 무효화가 지울 entry 가
 * 아직 없던 구간(build 중)에도 이 값은 남는다.
 *
 * <p>계약: 무효화는 {@link #bump}/{@link #bumpAll} 을 entry 를 지우기 <b>전에</b> 부른다. 넣는 쪽은 세대 확인과 put 을
 * 그 key 의 {@code ConcurrentHashMap.compute} 안에서 한다 — 그래야 확인 직후 끼어든 무효화의 remove 가 put 뒤로 줄을 선다.
 */
public final class VersionCacheGeneration {

    private final AtomicLong seq = new AtomicLong();
    private final ConcurrentHashMap<Long, Long> byVersion = new ConcurrentHashMap<>();
    private volatile long allAt;

    public long of(Long versionId) {
        // bumpAll 은 allAt 을 먼저 올리고 byVersion 을 비운다 — 둘 중 큰 값이라 그 사이에 읽어도 줄지 않는다.
        return Math.max(allAt, byVersion.getOrDefault(versionId, 0L));
    }

    public void bump(Long versionId) {
        byVersion.put(versionId, seq.incrementAndGet());
    }

    public void bumpAll() {
        allAt = seq.incrementAndGet();
        byVersion.clear();
    }
}
