package com.daquv.quviagent.relay;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 쓰기가 낸 값(발급한 비밀번호·코드)을 결정 요청의 답으로 건너 주는 메모리 자리 — 결정을 받은 스레드가 쓰기가 끝나기를 기다렸다가 값을
 * 들고 간다.
 *
 * <p>계약: 값은 어디에도 쓰이지 않는다. 한 번 가져가면 없다. 값을 만드는 카드의 확인 id 는 {@link #PREFIX} 로 시작해, 쓰기를 돌리는
 * 프로세스가 아닌 쪽이 DB 줄만 보고도 알아볼 수 있다.
 */
final class IssuedHandoff {

    static final String PREFIX = "conf-issuing-";
    private static final long WAIT_SECONDS = 60;

    private final Map<String, CompletableFuture<Map<String, String>>> waits = new ConcurrentHashMap<>();

    static boolean issuing(String confirmationId) {
        return confirmationId != null && confirmationId.startsWith(PREFIX);
    }

    void expect(String id) {
        waits.put(id, new CompletableFuture<>());
    }

    boolean expects(String id) {
        return waits.containsKey(id);
    }

    void deliver(String id, Map<String, String> values) {
        CompletableFuture<Map<String, String>> wait = waits.get(id);
        if (wait != null) {
            wait.complete(values == null ? Map.of() : Map.copyOf(values));
        }
    }

    /** 쓰기가 끝나기를 기다려 값을 가져간다. 끝나지 않으면 빈 값 — 쓰기는 이미 일어났을 수 있다. */
    Map<String, String> take(String id) {
        CompletableFuture<Map<String, String>> wait = waits.get(id);
        if (wait == null) {
            return Map.of();
        }
        try {
            return wait.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Map.of();
        } catch (Exception e) {
            return Map.of();
        } finally {
            waits.remove(id);
        }
    }

    void forget(String id) {
        waits.remove(id);
    }
}
