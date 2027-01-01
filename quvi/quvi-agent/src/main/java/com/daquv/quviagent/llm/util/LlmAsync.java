package com.daquv.quviagent.llm.util;

import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.support.ThreadContextSnapshot;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * LLM 호출 제출 지점 — 제출 스레드의 문맥({@link ThreadContextSnapshot})을 worker 스레드로 옮긴다. 그중 취소용
 * {@link LlmAbortScope} 는 여기서 건너뛰지 않으면 취소 신호가 소켓을 쥔 스레드에 닿지 않는다.
 */
public final class LlmAsync {

    private LlmAsync() {}

    private static volatile Executor customExecutor;

    public static synchronized void setExecutor(Executor executor) {
        customExecutor = executor;
    }

    /** 지금 executor 가 {@code owner} 일 때만 비운다 — 그 사이 다른 context 가 넣은 executor 는 그대로 둔다. */
    public static synchronized void clearExecutor(Executor owner) {
        if (customExecutor == owner) {
            customExecutor = null;
        }
    }

    static Executor executor() {
        return customExecutor;
    }

    public static <T> CompletableFuture<T> supplyAsync(Supplier<T> supplier) {
        ThreadContextSnapshot caller = ThreadContextSnapshot.capture();
        Supplier<T> wrappedSupplier = () -> {
            try (ThreadContextSnapshot.Binding bound = caller.bind()) {
                return supplier.get();
            }
        };

        return (customExecutor != null)
                ? CompletableFuture.supplyAsync(wrappedSupplier, customExecutor)
                : CompletableFuture.supplyAsync(wrappedSupplier);
    }
}
