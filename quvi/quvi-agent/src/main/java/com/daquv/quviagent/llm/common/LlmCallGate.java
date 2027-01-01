package com.daquv.quviagent.llm.common;

import java.util.concurrent.Semaphore;
import java.util.function.IntSupplier;

/**
 * provider 로 동시에 나가는 LLM 호출 수의 상한. 넘는 호출은 실패하지 않고 자리가 날 때까지 기다린다.
 * 상한은 {@link #enter()} 마다 다시 읽어 그 자리에서 늘이고 줄인다 — 재기동 없이 화면의 값이 먹는다.
 *
 * <p>계약: {@link #enter()} 로 얻은 자리는 반드시 {@link Permit#close()} 로 돌려준다(try-with-resources).
 * 기다리는 동안 인터럽트되면 {@link InterruptedException} — 취소·종료가 대기를 끊는다. 상한 {@code <= 0} 은
 * 제한 없음이다.
 *
 * <p>함정: 자리는 HTTP 교환 하나 동안만 쥔다. 재시도 대기(backoff) 중에 쥐고 있으면 기다리는 호출이 자리를 막아
 * 처리량이 오히려 준다.
 */
public final class LlmCallGate {

    public static final int DEFAULT_MAX_CONCURRENT_CALLS = 32;

    // 제한 없음도 같은 semaphore 의 큰 수로 센다 — 따로 두면 상한을 다시 걸 때 이미 나간 호출을 셀 수 없다.
    static final int UNLIMITED_PERMITS = Integer.MAX_VALUE / 2;

    private final ResizableSemaphore permits;
    private final IntSupplier limitSource;
    private int limit;

    public LlmCallGate(int maxConcurrentCalls) {
        this(maxConcurrentCalls, () -> maxConcurrentCalls);
    }

    /**
     * @param limitSource 매 {@link #enter()} 마다 부른다 — 싸야 한다(값을 잠깐 들고 있는 쪽이 준다). 만들 때는 부르지 않는다:
     *                    저장된 값을 읽는 source 는 bean 이 서는 동안 아직 DB 를 못 볼 수 있다
     */
    public LlmCallGate(IntSupplier limitSource) {
        this(DEFAULT_MAX_CONCURRENT_CALLS, limitSource);
    }

    private LlmCallGate(int initial, IntSupplier limitSource) {
        this.limitSource = limitSource;
        this.limit = Math.max(0, initial);
        this.permits = new ResizableSemaphore(permitsFor(limit));
    }

    public synchronized int limit() {
        return limit;
    }

    public Permit enter() throws InterruptedException {
        resize(limitSource.getAsInt());
        permits.acquire();
        return new Held(permits);
    }

    /**
     * 같은 semaphore 의 자리 수를 차이만큼 더하고 뺀다. 줄일 때 이미 나간 호출은 그대로 끝나고, 새 호출이 그만큼 더
     * 기다린다 — semaphore 를 갈아 끼우면 옛 것에 나간 호출이 새 상한에 안 세여 잠깐 두 상한의 합까지 나간다.
     */
    synchronized void resize(int maxConcurrentCalls) {
        int next = Math.max(0, maxConcurrentCalls);
        if (next == limit) return;
        int delta = permitsFor(next) - permitsFor(limit);
        if (delta > 0) {
            permits.release(delta);
        } else {
            permits.shrink(-delta);
        }
        limit = next;
    }

    private static int permitsFor(int limit) {
        return limit > 0 ? limit : UNLIMITED_PERMITS;
    }

    @FunctionalInterface
    public interface Permit extends AutoCloseable {
        @Override
        void close();
    }

    private static final class Held implements Permit {
        private final Semaphore permits;
        private boolean released;

        Held(Semaphore permits) {
            this.permits = permits;
        }

        @Override
        public synchronized void close() {
            if (!released) {
                released = true;
                permits.release();
            }
        }
    }

    private static final class ResizableSemaphore extends Semaphore {
        ResizableSemaphore(int permits) {
            super(permits, true);
        }

        void shrink(int reduction) {
            reducePermits(reduction);
        }
    }
}
