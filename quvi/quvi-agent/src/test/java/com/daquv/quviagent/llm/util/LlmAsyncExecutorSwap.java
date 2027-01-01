package com.daquv.quviagent.llm.util;

import java.util.concurrent.Executor;

/**
 * {@link LlmAsync} 의 executor 를 잠시 바꿔 끼우고 {@link #close()} 에서 되돌린다 — 테스트 소스에만 있다.
 *
 * <p>executor 는 JVM 에 하나뿐인 static 이고 앞서 뜬 Spring context 가 자기 llmExecutor 를 남겨 둔다. 그래서
 * {@code LlmAsync} 를 직접 부르는 테스트는 이것으로 executor 를 고정하고, 그 클래스는 {@code @Isolated} 여야 한다.
 */
public final class LlmAsyncExecutorSwap implements AutoCloseable {

    private final Executor previous;

    private LlmAsyncExecutorSwap(Executor previous) {
        this.previous = previous;
    }

    public static LlmAsyncExecutorSwap use(Executor executor) {
        LlmAsyncExecutorSwap swap = new LlmAsyncExecutorSwap(LlmAsync.executor());
        LlmAsync.setExecutor(executor);
        return swap;
    }

    @Override
    public void close() {
        LlmAsync.setExecutor(previous);
    }
}
