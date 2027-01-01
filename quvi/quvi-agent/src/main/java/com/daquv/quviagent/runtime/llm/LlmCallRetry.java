package com.daquv.quviagent.runtime.llm;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.llm.common.LlmCancelledException;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.LlmRetryOverride;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.daquv.quviagent.support.ThreadContextSnapshot;

import lombok.extern.slf4j.Slf4j;

/**
 * LLM 호출 한 번을 {@link LlmRetryPolicy} 대로 다시 시도하는 래퍼. 소진되면 마지막 실패를 그대로 전파한다(상위
 * {@code handleLlmException} 이 사용자 문구로 바꾼다).
 *
 * <p>계약: {@code attempt} 는 매번 새 호출을 내는 supplier 다. {@code safeToRepeat} 는 실패한 뒤에 평가한다 —
 * 스트리밍 도중 끊겨 이미 화면으로 조각을 흘렸다면 같은 요청을 다시 내면 조각이 겹쳐 보이므로 false 를 돌려준다.
 * {@code abortScope} 는 workflow 의 취소 handle 이고 null 이면 대기 중 취소를 보지 않는다.
 */
@Slf4j
public final class LlmCallRetry {

    private LlmCallRetry() {
    }

    /**
     * 이 호출에 걸 정책 — 배포의 지금 정책 위에 version·node 의 override 를 얹는다. 호출 하나를 시작할 때 한 번 푼다: 재시도
     * 도중에 화면에서 정책이 바뀌어도 그 호출은 처음 정책으로 끝난다.
     */
    public static LlmRetryPolicy policyFor(LlmClient client, LlmRetryOverride override) {
        LlmHttpTransport transport = client == null ? null : client.getTransport();
        LlmRetryPolicy deployment = transport != null ? transport.callPolicy().retry() : LlmRetryPolicy.DEFAULT;
        return deployment.overriddenBy(override);
    }

    public static <T> CompletableFuture<T> run(Supplier<CompletableFuture<T>> attempt, LlmRetryPolicy policy,
                                               BooleanSupplier safeToRepeat, LlmAbortScope abortScope,
                                               String label) {
        // 메서드 참조(current()::nextDouble)로 바꾸지 말 것 — random 은 실패한 future 를 끝낸 다른 스레드에서 불리고,
        // current() 를 거치지 않은 스레드의 seed 는 초기화되지 않아 jitter 가 스레드 번호로 정해진다.
        return run(attempt, policy, safeToRepeat, abortScope, label,
                () -> ThreadLocalRandom.current().nextDouble(), 0);
    }

    static <T> CompletableFuture<T> run(Supplier<CompletableFuture<T>> attempt, LlmRetryPolicy policy,
                                        BooleanSupplier safeToRepeat, LlmAbortScope abortScope, String label,
                                        DoubleSupplier random, int retriesDone) {
        return attempt.get().exceptionallyCompose(throwable -> {
            // 횟수는 이번 실패의 키로 정하고, 지금까지 다시 한 수와 견준다 — 429 다음 503 이 오면 503 의 횟수가 남은 몫이다.
            int maxRetries = policy.retriesFor(throwable);
            if (retriesDone >= maxRetries || !safeToRepeat.getAsBoolean()) {
                throw throwable instanceof CompletionException ce ? ce : new CompletionException(throwable);
            }
            if (abortScope != null && abortScope.isAborted()) {
                throw new CompletionException(cancelled(throwable));
            }
            Duration delay = policy.delayBeforeRetry(retriesDone + 1, throwable, random);
            log.warn("LLM 호출 실패({}) — {}ms 후 재시도 {}/{} ({})",
                    describe(throwable), delay.toMillis(), retriesDone + 1, maxRetries, label);
            // 지연 실행은 commonPool 에서 깨어나므로 제출 스레드의 문맥을 들고 가지 않는다 — 여기서 옮기지
            // 않으면 재시도 뒤의 tool 실행이 "사람이 없는 경로" 가 된다.
            ThreadContextSnapshot caller = ThreadContextSnapshot.capture();
            return waitUnlessAborted(delay, abortScope, throwable)
                    .thenCompose(ignored -> {
                        try (ThreadContextSnapshot.Binding bound = caller.bind()) {
                            return run(attempt, policy, safeToRepeat, abortScope, label, random, retriesDone + 1);
                        }
                    });
        });
    }

    // 대기 중에는 HTTP 를 쥔 스레드가 없어 abort 의 인터럽트가 닿지 않는다 — 깨우지 않으면 취소가 대기 하나만큼 늦게
    // 받아들여지고, node future 를 기다리는 실행기도 그동안 묶인다.
    private static CompletableFuture<Void> waitUnlessAborted(Duration delay, LlmAbortScope abortScope,
                                                             Throwable lastFailure) {
        CompletableFuture<Void> wait = new CompletableFuture<>();
        CompletableFuture.delayedExecutor(delay.toMillis(), TimeUnit.MILLISECONDS).execute(() -> wait.complete(null));
        if (abortScope == null) {
            return wait;
        }
        // 실패 처리를 abort 한 스레드(취소 요청)에서 돌리지 않는다 — 실패 전파는 commonPool 로 넘긴다.
        LlmAbortScope.Binding listening = abortScope.onAbort(
                () -> CompletableFuture.runAsync(() -> wait.completeExceptionally(cancelled(lastFailure))));
        wait.whenComplete((ignored, error) -> listening.close());
        return wait;
    }

    private static LlmCancelledException cancelled(Throwable lastFailure) {
        String provider = null;
        for (Throwable t = lastFailure; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof LlmException llm) {
                provider = llm.getProvider();
                break;
            }
        }
        return new LlmCancelledException("LLM 호출 재시도 대기 중 취소되어 중단되었습니다", provider, lastFailure);
    }

    // 로그에는 분류만 남긴다 — provider 응답 본문은 trace 소관이다
    private static String describe(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof LlmHttpException http) {
                return "HTTP " + http.getStatusCode();
            }
            if (t instanceof LlmException) {
                return t.getClass().getSimpleName();
            }
        }
        return throwable.getClass().getSimpleName();
    }
}
