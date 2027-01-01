package com.daquv.quvi.service.pipeline;

import java.util.ArrayDeque;
import java.util.function.LongSupplier;

/**
 * 한 HTTP 원천으로 가는 부름의 차례 — 부를 때마다 앞 부름에서 최소 간격 뒤, 그리고 창 안의 부름 수가 한도를 넘지 않는 자리를 하나
 * 받는다. 같은 원천을 부르는 받기(나란한 Stream·조각, 다시 부르기)가 하나를 나눠 쓴다(DP-I8). thread 사이에 안전하다.
 */
final class CallPacer {

    private final LongSupplier clock;
    private long next;
    // 받은 자리들 — 창이 지켜야 할 마지막 windowCalls 개만 둔다. 자리는 늘어나는 차례로 받으므로 맨 앞이 가장 오래된 부름이다.
    private final ArrayDeque<Long> slots = new ArrayDeque<>();

    CallPacer() {
        this(System::currentTimeMillis);
    }

    CallPacer(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * 자리를 잡는다 — 잡은 자리는 그 부름의 것이라, 기다리는 동안 다른 thread 는 그 뒤의 자리를 받는다.
     *
     * @return 이 부름이 나가기 전에 기다릴 ms(0 이상)
     */
    long reserve(long minIntervalMs) {
        return reserve(minIntervalMs, 0, 0);
    }

    /**
     * @param windowCalls 창 안의 부름 상한. 0 이하면 창을 걸지 않는다
     * @param windowMs    창의 길이(ms) — 어느 순간에서 거슬러 이만큼 안에 {@code windowCalls} 번을 넘게 나가지 않는다
     */
    synchronized long reserve(long minIntervalMs, int windowCalls, long windowMs) {
        long now = clock.getAsLong();
        long at = Math.max(now, next);
        if (windowCalls > 0 && windowMs > 0) {
            while (slots.size() > windowCalls) slots.pollFirst();
            // 가장 오래된 windowCalls 번째 앞 부름이 창 밖으로 나간 뒤에야 한 번이 더 나갈 수 있다.
            if (slots.size() == windowCalls) at = Math.max(at, slots.peekFirst() + windowMs);
            slots.addLast(at);
            while (slots.size() > windowCalls) slots.pollFirst();
        } else {
            slots.clear();
        }
        next = at + Math.max(0, minIntervalMs);
        return at - now;
    }
}
