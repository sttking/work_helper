package com.daquv.quvi.config.observability;

import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

/**
 * 한 HTTP 요청이 DB 에 쓴 시간의 누적기. "요청이 느리다"가 나왔을 때 <b>총 시간 중 DB 가 얼마인가</b>
 * 와 <b>쿼리를 몇 번 했는가</b> 두 숫자가 원인을 가른다 — db 가 대부분이면 DB 쪽, 쿼리 수가 수백이면
 * N+1, 둘 다 아닌데 총 시간이 크면 앱 쪽이다.
 *
 * <p>계약: 누적기는 스레드 안전하므로 <b>객체 참조만 넘기면 어느 스레드에서 누적해도 된다.</b>
 * ThreadLocal 바인딩은 "지금 이 스레드가 어느 요청을 위해 일하는가"만 나타내고, 비동기로 넘어간
 * 작업에는 {@code ThreadContextTaskDecorator} 가 제출 시점 참조를 옮겨 심는다.
 *
 * <p>함정: 바인딩이 없는 스레드(스케줄러, {@code ForkJoinPool.commonPool()})의 DB 작업은 어느
 * 요청에도 잡히지 않는다. 개별 slow query 로그로는 남지만 요청 누적에서는 빠진다.
 */
public final class RequestDbStats {

    private static final ThreadLocal<RequestDbStats> CURRENT = new ThreadLocal<>();

    private final LongAdder queryCount = new LongAdder();
    private final LongAdder queryNanos = new LongAdder();
    private final LongAdder acquireNanos = new LongAdder();
    private final LongAccumulator maxQueryNanos = new LongAccumulator(Math::max, 0L);

    /** 바인딩 해제 핸들. 되돌리는 것 외의 일은 하지 않으며 예외를 던지지 않는다. */
    @FunctionalInterface
    public interface Binding extends AutoCloseable {
        @Override
        void close();
    }

    /** 이 스레드에 바인딩된 누적기 (없으면 {@code null}). */
    public static RequestDbStats current() {
        return CURRENT.get();
    }

    /**
     * 이 스레드에 누적기를 바인딩한다 — {@code null} 이면 바인딩 해제(계측 없이 동작).
     * 반환된 핸들을 닫으면 직전 값으로 복원되므로 중첩해도 안전하다.
     */
    public static Binding bind(RequestDbStats stats) {
        RequestDbStats previous = CURRENT.get();
        if (stats == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(stats);
        }
        return () -> {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    public void addQuery(long nanos) {
        queryCount.increment();
        queryNanos.add(nanos);
        maxQueryNanos.accumulate(nanos);
    }

    public void addAcquire(long nanos) {
        acquireNanos.add(nanos);
    }

    /** 바인딩이 없으면 아무것도 하지 않는다 — 호출자가 null 검사를 반복하지 않게 한다. */
    static void recordQuery(long nanos) {
        RequestDbStats stats = CURRENT.get();
        if (stats != null) {
            stats.addQuery(nanos);
        }
    }

    static void recordAcquire(long nanos) {
        RequestDbStats stats = CURRENT.get();
        if (stats != null) {
            stats.addAcquire(nanos);
        }
    }

    public long queryCount() {
        return queryCount.sum();
    }

    public long queryMillis() {
        return queryNanos.sum() / 1_000_000L;
    }

    public long maxQueryMillis() {
        return maxQueryNanos.get() / 1_000_000L;
    }

    public long acquireMillis() {
        return acquireNanos.sum() / 1_000_000L;
    }
}
