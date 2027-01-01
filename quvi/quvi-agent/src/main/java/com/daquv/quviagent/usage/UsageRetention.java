package com.daquv.quviagent.usage;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.coordination.Sweeper;

/** 보관 기간이 지난 사용량 이력을 지운다. 기간이 0 이면 아무것도 지우지 않는다. 하루치씩 커밋하고, 남은 것은 다음 주기가 거둔다. */
public final class UsageRetention implements Sweeper {

    /** 보관 일수 — 부르는 때마다 읽는다. */
    @FunctionalInterface
    public interface Days {
        int days();
    }

    /** 보관 기간을 함께 쓰는 이력 표 하나. */
    record Rows(Supplier<LocalDateTime> firstBucket, ToIntFunction<LocalDateTime> deleteBefore) {
    }

    // agent-sweep 의 Lease(기본 120초)를 다른 정리와 나눠 쓴다.
    private static final Duration WORK_BUDGET = Duration.ofSeconds(20);

    private final List<Rows> rows;
    private final Days settings;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration interval;
    private volatile Instant nextRunAt;

    UsageRetention(List<Rows> rows, Days settings,
                   PlatformTransactionManager transactionManager, Clock clock, Duration interval, Duration initialDelay) {
        this.rows = rows;
        this.settings = settings;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.interval = interval;
        this.nextRunAt = clock.instant().plus(initialDelay);
    }

    @Override
    public String name() {
        return "usage-retention";
    }

    @Override
    public int order() {
        return 32;
    }

    @Override
    public int sweep() {
        Instant now = clock.instant();
        if (now.isBefore(nextRunAt)) {
            return 0;
        }
        nextRunAt = now.plus(interval);
        int days = settings.days();
        if (days <= 0) {
            return 0;
        }
        LocalDateTime cutoff = LocalDateTime.ofInstant(now.minus(Duration.ofDays(days)), ZoneOffset.UTC);
        long deadline = System.nanoTime() + WORK_BUDGET.toNanos();
        return rows.stream().mapToInt(r -> purgeBefore(r, cutoff, deadline)).sum();
    }

    private int purgeBefore(Rows table, LocalDateTime cutoff, long deadline) {
        int purged = 0;
        while (System.nanoTime() - deadline < 0) {
            LocalDateTime first = tx.execute(status -> table.firstBucket().get());
            if (first == null || !first.isBefore(cutoff)) {
                break;
            }
            LocalDateTime day = first.plusDays(1);
            purged += tx.execute(status -> table.deleteBefore().applyAsInt(day.isBefore(cutoff) ? day : cutoff));
        }
        return purged;
    }
}
