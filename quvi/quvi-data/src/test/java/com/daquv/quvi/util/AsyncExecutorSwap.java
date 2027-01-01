package com.daquv.quvi.util;

import java.util.concurrent.Executor;

/**
 * {@link Async} 의 공용 executor 를 잠시 바꿔 끼우고 {@link #close()} 에서 되돌린다 — 테스트 소스에만 있다.
 *
 * <p>executor 는 JVM 에 하나뿐인 static 이라, 이것을 쓰는 테스트 클래스는 {@code @Isolated} 여야 한다.
 */
public final class AsyncExecutorSwap implements AutoCloseable {

    private final Executor previous;

    private AsyncExecutorSwap(Executor previous) {
        this.previous = previous;
    }

    public static AsyncExecutorSwap use(Executor executor) {
        AsyncExecutorSwap swap = new AsyncExecutorSwap(Async.executor());
        Async.setExecutor(executor);
        return swap;
    }

    @Override
    public void close() {
        Async.setExecutor(previous);
    }
}
