package com.daquv.quvi.util;

import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

public final class Async {

    private Async() {}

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

    /**
     * 제출한 스레드의 문맥({@link ThreadContextSnapshot})을 실어 보낸다. 여기 대신 {@code CompletableFuture.supplyAsync} 를
     * 직접 쓰면 워커 스레드에 인증 컨텍스트가 없어 userId 에 의존하는 해석(DbSource)이 조용히 실패한다.
     */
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

    /**
     * 지금 스레드가 공용 executor 의 워커인가. 워커가 같은 풀에 일을 내고 그 결과를 기다리면, 풀이 그런 워커로 다 차는 순간 낸 일이
     * 돌 스레드가 없어 멈춘다 — 그런 자리는 이것으로 확인해 낸 일을 제 스레드에서 돈다.
     */
    public static boolean onSharedPoolThread() {
        return customExecutor instanceof ThreadPoolTaskExecutor taskExecutor
                && Thread.currentThread().getName().startsWith(taskExecutor.getThreadNamePrefix());
    }
}
