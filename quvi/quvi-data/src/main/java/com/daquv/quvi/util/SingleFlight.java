package com.daquv.quvi.util;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/**
 * 같은 key 의 계산이 이미 돌고 있으면 새로 돌리지 않고 그 결과를 함께 받는다.
 *
 * <p>계약: 결과가 key 만으로 정해지는 계산에만 쓴다 — 기다린 호출자는 먼저 온 호출자의 스레드
 * (SecurityContext·ThreadLocal) 에서 나온 값을 받는다. 결과를 남겨 두지 않으므로 계산이 끝난 뒤의
 * 호출은 새로 계산한다. JVM 하나 안에서만 접힌다.
 */
public final class SingleFlight<K, V> {

    private final ConcurrentMap<K, CompletableFuture<V>> inFlight = new ConcurrentHashMap<>();

    public V run(K key, Supplier<V> compute) {
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            return await(running);
        }
        try {
            V value = compute.get();
            mine.complete(value);
            return value;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(key, mine);
        }
    }

    private static <V> V await(CompletableFuture<V> running) {
        try {
            return running.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            if (e.getCause() instanceof Error err) throw err;
            throw e;
        }
    }
}
