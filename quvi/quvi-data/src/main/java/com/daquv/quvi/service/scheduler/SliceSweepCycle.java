package com.daquv.quvi.service.scheduler;

import java.time.Duration;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * 큰 것을 조각마다 커밋하며 지우는 정리의 한 주기 — 시간 상한과, 조각이 느려지면 물러서는 판정을 한 곳에 둔다.
 * 마감은 만들 때 정해지므로 주기마다 새로 만든다.
 */
public final class SliceSweepCycle {

    // 한 주기에 일하는 시간의 상한. 스케줄러가 주기 사이를 쉬므로, 정리가 밀려 있어도 DB 를 계속 쥐지 않는다.
    public static final Duration WORK_BUDGET = Duration.ofSeconds(20);

    // 조각 하나가 이보다 오래 걸리면 DB 가 바쁜 것으로 보고 그 주기를 접는다. 다른 작업이 도는지는 이 서버에서
    // 알 수 없지만(서버가 여럿일 수 있다) 자기 조각이 느려지는 것으로는 보인다 — 남을 기다리게 하기 전에 물러선다.
    public static final Duration SLOW_SLICE = Duration.ofSeconds(1);

    public enum Stop {
        DONE, OUT_OF_TIME, DB_BUSY;

        public String logSuffix() {
            return switch (this) {
                case DONE -> "";
                case OUT_OF_TIME -> " (시간 상한 — 나머지는 다음 주기)";
                case DB_BUSY -> " (조각이 " + SLOW_SLICE.toMillis() + "ms 를 넘어 물러섬 — 나머지는 다음 주기)";
            };
        }
    }

    private final long deadline;
    private final long slowSliceNanos;
    private final LongSupplier nanoClock;

    public SliceSweepCycle(long slowSliceNanos) {
        this(slowSliceNanos, WORK_BUDGET, System::nanoTime);
    }

    /** {@code nanoClock} 은 {@link System#nanoTime()} 처럼 단조 증가하는 나노초다 — 벽시계를 넣으면 시각 조정에 마감이 흔들린다. */
    public SliceSweepCycle(long slowSliceNanos, Duration workBudget, LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
        this.deadline = nanoClock.getAsLong() + workBudget.toNanos();
        this.slowSliceNanos = slowSliceNanos;
    }

    /**
     * {@code slice} 가 지운 수를 돌려주는 동안 되풀이한다. 0 을 돌려주면 다 비운 것이다. DONE 이 아니면 그 대상은
     * 덜 비운 채이므로 호출자는 대상의 표시(결과 메타, 거둘 표시 등)를 남겨 다음 주기에 다시 잡히게 해야 한다.
     */
    public Stop empty(IntSupplier slice) {
        while (true) {
            long started = nanoClock.getAsLong();
            if (slice.getAsInt() == 0) {
                return Stop.DONE;
            }
            long finished = nanoClock.getAsLong();
            if (finished - started > slowSliceNanos) {
                return Stop.DB_BUSY;
            }
            if (finished - deadline > 0) {
                return Stop.OUT_OF_TIME;
            }
        }
    }
}
