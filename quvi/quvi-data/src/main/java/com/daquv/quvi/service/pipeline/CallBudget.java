package com.daquv.quvi.service.pipeline;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 한 실행이 HTTP 원천으로 내보낼 수 있는 부름의 남은 수 — 실행의 모든 Stream·조각·다시 부르기가 하나를 나눠 쓴다(DP-I28).
 * thread 사이에 안전하다.
 */
final class CallBudget {

    private final long limit;
    private final AtomicLong used = new AtomicLong();

    CallBudget(long limit) {
        this.limit = Math.max(0, limit);
    }

    long limit() {
        return limit;
    }

    /** @return 부름 하나를 내보낼 수 있으면 true — 그러면 하나가 쓰인 것으로 센다 */
    boolean take() {
        long n = used.incrementAndGet();
        if (n <= limit) return true;
        used.decrementAndGet();
        return false;
    }

    long used() {
        return used.get();
    }
}
