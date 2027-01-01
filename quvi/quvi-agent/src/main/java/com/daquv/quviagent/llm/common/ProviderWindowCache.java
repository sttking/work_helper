package com.daquv.quviagent.llm.common;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * provider 가 알려준 모델 context window 캐시 — key 는 {@code modelType|urlSpec|modelName}. 출력 상한
 * ({@link ModelTokenCalibration})과 {@code ContextWindowResolver} 가 {@link #shared()} 하나를 같이 써서 한 창을
 * 한 실패 규칙으로 본다. 성공값은 JVM 수명 동안, 조회 실패(empty)는 {@link #FAILURE_TTL_NANOS} 동안만 보관한다.
 */
@Slf4j
public final class ProviderWindowCache {

    public static final long FAILURE_TTL_NANOS = TimeUnit.MINUTES.toNanos(1);

    // static 인 이유: LlmClient 는 bean 이 아니라 호출 측마다 조립되는데, 출력 상한도 resolver 와 같은 캐시를 봐야 한다
    private static final ProviderWindowCache SHARED = new ProviderWindowCache(System::nanoTime);

    /** {@code expiresAtNanos} 는 실패(empty) entry 에만 의미가 있다 — 성공값은 만료되지 않는다. */
    private record Entry(Optional<Integer> value, long expiresAtNanos) {
        boolean live(long now) {
            return value.isPresent() || now - expiresAtNanos < 0;
        }
    }

    /** 만료된 실패 entry 도 남겨 둔다 — 다음 실패가 "처음" 인지(WARN) 반복인지(DEBUG) 가르는 표지. */
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    private final LongSupplier nanoClock;

    /** 운영 경로는 {@link #shared()} 만 쓴다 — 따로 만든 instance 는 출력 상한과 창이 갈린다(테스트용). */
    public ProviderWindowCache(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    public static ProviderWindowCache shared() {
        return SHARED;
    }

    /**
     * 캐시된 창, 없거나 실패가 만료됐으면 {@code fetch} 로 조회해 담는다. {@code fetch} 는 블로킹이고 실패를 empty 로
     * 돌려야 한다.
     */
    public Optional<Integer> get(LlmConfig config, Supplier<Optional<Integer>> fetch) {
        String key = config.modelKey();
        Entry cached = cache.get(key);
        if (cached != null && cached.live(nanoClock.getAsLong())) {
            return cached.value();
        }
        // 블로킹 조회는 맵 밖에서 — computeIfAbsent 안이면 응답을 기다리는 동안 그 bin 이 잠긴다.
        // 동시 miss 는 같은 key 를 두 번 조회할 수 있다 — 그 대가
        Optional<Integer> fetched = fetch.get().filter(w -> w > 0);
        cache.put(key, entry(fetched));
        if (fetched.isPresent()) {
            log.info("모델 context window 자동 조회 — {} → {} tokens", key, fetched.get());
        } else if (cached == null) {
            log.warn("모델 context window 자동 조회 불가 — {} (fallback 창 적용, {}초 뒤 재조회)",
                    key, TimeUnit.NANOSECONDS.toSeconds(FAILURE_TTL_NANOS));
        } else {
            log.debug("모델 context window 재조회도 실패 — {} (fallback 창 적용)", key);
        }
        return fetched;
    }

    /**
     * 이미 받아온 조회 결과를 심는다. 가져온 창은 늘 새 값으로 바꾼다 — 조금 전 대화가 남긴 실패나 옛 창이 방금 읽은 창을
     * 가리지 않게. 실패는 살아 있는 entry 를 덮어쓰지 않는다.
     *
     * @return 심었으면 true
     */
    public boolean prime(LlmConfig config, Optional<Integer> fetched) {
        boolean[] stored = new boolean[1];
        cache.compute(config.modelKey(), (k, old) -> {
            if (fetched.isEmpty() && old != null && old.live(nanoClock.getAsLong())) {
                return old;
            }
            stored[0] = true;
            return entry(fetched);
        });
        return stored[0];
    }

    /** 이 모델의 창 조회가 지금까지 어떻게 됐는가 — 조회한 적이 없으면 empty. 설정 화면이 읽는다(조회하지 않는다). */
    public Optional<Lookup> lookup(LlmConfig config) {
        Entry cached = cache.get(config.modelKey());
        if (cached == null) {
            return Optional.empty();
        }
        return Optional.of(cached.value().map(Lookup::fetched).orElse(Lookup.FAILED));
    }

    /** @param window 가져온 창. 가져오지 못했으면 null */
    public record Lookup(Integer window) {
        static final Lookup FAILED = new Lookup(null);

        static Lookup fetched(int window) {
            return new Lookup(window);
        }

        public boolean failed() {
            return window == null;
        }
    }

    public void invalidate(LlmConfig config) {
        cache.remove(config.modelKey());
    }

    private Entry entry(Optional<Integer> fetched) {
        return new Entry(fetched, fetched.isPresent() ? 0 : nanoClock.getAsLong() + FAILURE_TTL_NANOS);
    }
}
