package com.daquv.quvi.config.observability;

import java.util.ArrayList;
import java.util.List;

/**
 * 한 작업을 단계로 나눠 단계마다 걸린 시간과 그 사이의 DB 시간·쿼리 수를 잰다. SLOW REQUEST 한 줄은 요청 전체가
 * 느렸다는 것만 말하므로, 어느 단계가 시간을 썼는지 가르는 데 쓴다.
 *
 * <p>DB 몫은 만든 스레드에 바인딩된 {@link RequestDbStats} 의 차이로 잰다 — 바인딩이 없으면(slow log 꺼짐,
 * 스케줄러 스레드) 시간만 남는다. 같은 누적기를 넘겨받은 비동기 작업이 그 사이 돌면 그 쿼리도 그 단계에 섞인다.
 *
 * <p>스레드 안전하지 않다 — 한 메서드의 지역 변수로 쓴다.
 */
public final class StepTimings {

    private final RequestDbStats stats = RequestDbStats.current();
    private final long startNanos = System.nanoTime();
    private final long startQueries = queries();
    private final long startDbMillis = dbMillis();
    private final List<String> steps = new ArrayList<>();

    private long stepNanos = startNanos;
    private long stepQueries = startQueries;
    private long stepDbMillis = startDbMillis;

    /** 직전 표시(또는 시작)부터 지금까지를 {@code name} 단계로 닫는다. */
    public void mark(String name) {
        long now = System.nanoTime();
        long queries = queries();
        long dbMillis = dbMillis();
        steps.add(name + " " + format((now - stepNanos) / 1_000_000L, dbMillis - stepDbMillis, queries - stepQueries));
        stepNanos = now;
        stepQueries = queries;
        stepDbMillis = dbMillis;
    }

    /** {@code total 8781ms(db 6469ms/1633q) | copy 4914ms(db 4100ms/60q) | ...} */
    public String summary() {
        String total = "total " + format((System.nanoTime() - startNanos) / 1_000_000L,
                dbMillis() - startDbMillis, queries() - startQueries);
        return steps.isEmpty() ? total : total + " | " + String.join(" | ", steps);
    }

    private String format(long millis, long dbMillis, long queries) {
        return stats == null ? millis + "ms" : millis + "ms(db " + dbMillis + "ms/" + queries + "q)";
    }

    private long queries() {
        return stats == null ? 0 : stats.queryCount();
    }

    private long dbMillis() {
        return stats == null ? 0 : stats.queryMillis();
    }
}
