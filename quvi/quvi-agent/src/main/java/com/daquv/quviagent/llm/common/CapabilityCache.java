package com.daquv.quviagent.llm.common;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;

/**
 * 모델 서버에 한 번 물어 정한 '이 모델이 이것을 하는가' 의 답 — 프로세스 전역으로 쓰려고 호출 측이 static 으로 하나씩 든다.
 *
 * <p>답은 {@code YES}·{@code NO} 만 기록한다. {@code UNKNOWN}(아무것도 말하지 않은 실패)은 기록하지 않고 {@link #RETRY_BACKOFF}
 * 동안 쉰 뒤 다시 묻는다. key 당 확인은 하나만 돌고, 그 사이 오는 읽기는 같은 확인에 붙는다.
 */
@Slf4j
final class CapabilityCache {

    enum Answer { YES, NO, UNKNOWN }

    // 확인 요청이 이 상태로 거부되면 그 경로로는 능력이 닿지 않는다(그림을 받는 endpoint 가 없는 OpenRouter 404, completions 가 없는
    // 서버 404, vllm_xargs 를 모르는 gateway 400·422). 401·403·408·429·5xx 는 능력과 무관하다
    private static final Set<Integer> REFUSAL_STATUSES = Set.of(400, 404, 413, 415, 422);

    // 답이 없는 모델 서버를 호출·화면마다 묻지 않는다 — 아무 말도 하지 않은 실패 뒤에는 이만큼 쉰다
    static final Duration RETRY_BACKOFF = Duration.ofMinutes(1);

    private final String label;
    private final String yesName;
    private final String noName;
    private final Map<String, Boolean> known = new ConcurrentHashMap<>();
    private final Map<String, Instant> retryAt = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Answer>> inFlight = new ConcurrentHashMap<>();

    CapabilityCache(String label, String yesName, String noName) {
        this.label = label;
        this.yesName = yesName;
        this.noName = noName;
    }

    /**
     * 확인 요청의 실패를 답으로 옮긴다. {@code own} 은 그 능력만 아는 원인을 먼저 읽고(모르면 {@code null}), 나머지는 인증 실패는
     * {@code UNKNOWN}, HTTP status 는 거부 목록으로 정한다.
     */
    static Answer answerOf(Throwable failure, Function<Throwable, Answer> own) {
        for (Throwable cur = failure; cur != null; cur = cur.getCause() == cur ? null : cur.getCause()) {
            Answer special = own.apply(cur);
            if (special != null) {
                return special;
            }
            if (cur instanceof LlmAuthenticationException) {
                // Entra ID 토큰 endpoint 의 400 도 이 type 으로 온다 — status 만 보면 거부로 읽힌다
                return Answer.UNKNOWN;
            }
            if (cur instanceof LlmHttpException http) {
                return REFUSAL_STATUSES.contains(http.getStatusCode()) ? Answer.NO : Answer.UNKNOWN;
            }
        }
        return Answer.UNKNOWN;
    }

    /** 기록된 답. 없으면 {@code UNKNOWN}. */
    Answer recorded(String key) {
        Boolean answer = known.get(key);
        if (answer == null) {
            return Answer.UNKNOWN;
        }
        return answer ? Answer.YES : Answer.NO;
    }

    boolean resting(String key, Instant now) {
        Instant until = retryAt.get(key);
        return until != null && now.isBefore(until);
    }

    /** 도는 확인이 있으면 거기에 붙고, 없으면 {@code probe} 로 하나 건다. {@code probe} 는 논블로킹이어야 한다. */
    CompletableFuture<Answer> joinOrStart(String key, Supplier<CompletableFuture<Answer>> probe) {
        CompletableFuture<Answer> slot = new CompletableFuture<>();
        CompletableFuture<Answer> running = inFlight.putIfAbsent(key, slot);
        if (running != null) {
            return running;
        }
        CompletableFuture<Answer> asked;
        try {
            asked = probe.get();
        } catch (RuntimeException e) {
            asked = null;
        }
        if (asked == null) {
            asked = CompletableFuture.completedFuture(Answer.UNKNOWN);
        }
        asked.whenComplete((answer, failure) ->
                settle(key, slot, failure == null && answer != null ? answer : Answer.UNKNOWN));
        return slot;
    }

    /**
     * 쉬는 중이어도 지금 묻고 답을 심는다 — 있던 답을 덮어쓴다. 아무것도 말하지 않은 실패면 있던 답을 두고 쉼을 건다. {@code probe}
     * 는 블로킹 호출이다.
     */
    Answer probeAndRecord(String key, Supplier<Answer> probe) {
        CompletableFuture<Answer> slot = new CompletableFuture<>();
        // 이미 도는 확인이 있으면 자리를 빼앗지 않는다 — 이쪽이 먼저 끝나도 그쪽이 아직 돈다는 표시는 남아야 한다
        CompletableFuture<Answer> own = inFlight.putIfAbsent(key, slot) == null ? slot : null;
        Answer answer = Answer.UNKNOWN;
        try {
            Answer probed = probe.get();
            if (probed != null) {
                answer = probed;
            }
        } finally {
            settle(key, own, answer);
        }
        return answer;
    }

    void forget(String key) {
        known.remove(key);
        retryAt.remove(key);
    }

    // 기록을 먼저 하고 자리를 비운다 — 거꾸로면 그 사이 온 읽기가 답도 확인도 없다고 보고 한 번 더 묻는다
    private void settle(String key, CompletableFuture<Answer> slot, Answer outcome) {
        try {
            if (outcome == Answer.UNKNOWN) {
                retryAt.put(key, Instant.now().plus(RETRY_BACKOFF));
            } else {
                retryAt.remove(key);
                boolean yes = outcome == Answer.YES;
                Boolean previous = known.put(key, yes);
                if (previous == null || previous != yes) {
                    log.info("{} — {} → {}", label, key, yes ? yesName : noName);
                }
            }
        } finally {
            if (slot != null) {
                inFlight.remove(key, slot);
                slot.complete(outcome);
            }
        }
    }
}
