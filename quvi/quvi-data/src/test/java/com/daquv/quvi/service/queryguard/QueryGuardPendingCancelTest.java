package com.daquv.quvi.service.queryguard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 실행 시작(open)보다 먼저 도착한 취소가 trial-run·Bench 적재 두 레지스트리에서 같은 결과를 낸다:
 * 예약으로 답하고, 시작하는 순간(trial-run 은 open 이 아니라 bind) 끊기며, 종료(release)한 실행의 예약은 다음 시작으로 넘어가지 않는다.
 * 짝이 오지 않은 예약은 60초가 지나면 다음 예약 때 버려진다(누수 방지).
 * 취소가 "실행 중 아님"을 본 직후 예약하기 전에 시작이 끝나도 취소는 유실되지 않는다(#2551).
 */
class QueryGuardPendingCancelTest {

    @Test
    @DisplayName("trial-run: bind 전에 온 취소는 예약으로 답하고 bind 순간 문장을 끊는다")
    void trialRunCancelBeforeBindCutsAtBind() {
        QueryGuardTrialRunRegistry registry = new QueryGuardTrialRunRegistry();
        AtomicInteger cancels = new AtomicInteger();

        registry.open(1L, "run-1");
        QueryGuardTrialRunRegistry.CancelResult early = registry.cancel(1L, "run-1");
        registry.bind(1L, "run-1", cancels::incrementAndGet);

        assertThat(early).isEqualTo(new QueryGuardTrialRunRegistry.CancelResult(false, "unknown-run"));
        assertThat(cancels.get()).isEqualTo(1);
        assertThat(registry.wasCancelled(1L, "run-1")).isTrue();
    }

    @Test
    @DisplayName("trial-run: open 전에 온 취소도 예약으로 남아 bind 순간 문장을 끊는다")
    void trialRunCancelBeforeOpenCutsAtBind() {
        QueryGuardTrialRunRegistry registry = new QueryGuardTrialRunRegistry();
        AtomicInteger cancels = new AtomicInteger();

        QueryGuardTrialRunRegistry.CancelResult early = registry.cancel(1L, "run-0");
        registry.open(1L, "run-0");
        registry.bind(1L, "run-0", cancels::incrementAndGet);

        assertThat(early).isEqualTo(new QueryGuardTrialRunRegistry.CancelResult(false, "unknown-run"));
        assertThat(cancels.get()).isEqualTo(1);
        assertThat(registry.wasCancelled(1L, "run-0")).isTrue();
    }

    @Test
    @DisplayName("trial-run: release 된 실행의 예약은 같은 runId 의 다음 bind 를 끊지 않는다")
    void trialRunReleaseDropsReservation() {
        QueryGuardTrialRunRegistry registry = new QueryGuardTrialRunRegistry();
        AtomicInteger cancels = new AtomicInteger();

        registry.cancel(1L, "run-2");
        registry.release(1L, "run-2");
        registry.bind(1L, "run-2", cancels::incrementAndGet);

        assertThat(cancels.get()).isZero();
        assertThat(registry.wasCancelled(1L, "run-2")).isFalse();
    }

    @Test
    @DisplayName("trial-run: 취소가 실행 중 목록을 본 직후 예약 전에 bind 가 끝나도 문장을 한 번 끊는다")
    void trialRunBindBetweenLookupAndReserveStillCuts() {
        AtomicInteger cancels = new AtomicInteger();
        AtomicReference<QueryGuardTrialRunRegistry> ref = new AtomicReference<>();
        AtomicBoolean bound = new AtomicBoolean();
        // 예약이 시계를 읽는 순간 = running.get 이 null 을 본 뒤, 예약을 넣기 전. 그 틈에 bind 를 끝낸다.
        QueryGuardTrialRunRegistry registry = new QueryGuardTrialRunRegistry(() -> {
            if (bound.compareAndSet(false, true)) {
                ref.get().bind(1L, "run-3", cancels::incrementAndGet);
            }
            return 1_000_000L;
        });
        ref.set(registry);

        registry.open(1L, "run-3");
        QueryGuardTrialRunRegistry.CancelResult result = registry.cancel(1L, "run-3");

        assertThat(result).isEqualTo(new QueryGuardTrialRunRegistry.CancelResult(true, "cancelled"));
        assertThat(cancels.get()).isEqualTo(1);
        assertThat(registry.wasCancelled(1L, "run-3")).isTrue();
    }

    @Test
    @DisplayName("Bench 적재: 중단이 적재 목록을 본 직후 예약 전에 open 이 끝나도 중단 상태가 된다")
    void benchLoadOpenBetweenLookupAndReserveStillCancels() {
        AtomicReference<QueryGuardBenchLoadRegistry> ref = new AtomicReference<>();
        AtomicBoolean opened = new AtomicBoolean();
        QueryGuardBenchLoadRegistry registry = new QueryGuardBenchLoadRegistry(() -> {
            if (opened.compareAndSet(false, true)) {
                ref.get().open(1L, "load-3", 3);
            }
            return 1_000_000L;
        });
        ref.set(registry);

        boolean known = registry.cancel(1L, "load-3");

        assertThat(known).isTrue();
        assertThat(registry.isCancelled(1L, "load-3")).isTrue();
    }

    @Test
    @DisplayName("Bench 적재: open 전에 온 중단은 예약으로 답하고 open 순간 중단 상태로 시작한다")
    void benchLoadCancelBeforeOpenStartsCancelled() {
        QueryGuardBenchLoadRegistry registry = new QueryGuardBenchLoadRegistry();

        boolean known = registry.cancel(1L, "load-1");
        registry.open(1L, "load-1", 3);

        assertThat(known).isFalse();
        assertThat(registry.isCancelled(1L, "load-1")).isTrue();
    }

    @Test
    @DisplayName("Bench 적재: release 된 적재의 예약은 같은 runId 의 다음 open 으로 넘어가지 않는다")
    void benchLoadReleaseDropsReservation() {
        QueryGuardBenchLoadRegistry registry = new QueryGuardBenchLoadRegistry();

        registry.cancel(1L, "load-2");
        registry.release(1L, "load-2");
        registry.open(1L, "load-2", 3);

        assertThat(registry.isCancelled(1L, "load-2")).isFalse();
    }

    @Test
    @DisplayName("Bench 적재: 60초 넘게 짝이 오지 않은 예약은 다음 예약 때 버려지고, 그 안의 예약은 open 을 중단 상태로 시작시킨다")
    void benchLoadStaleReservationIsDroppedFreshOneStillCancels() {
        AtomicLong now = new AtomicLong(1_000_000L);
        QueryGuardBenchLoadRegistry registry = new QueryGuardBenchLoadRegistry(now::get);

        registry.cancel(1L, "stale");
        now.addAndGet(60_001L);
        registry.cancel(1L, "fresh-1");
        now.addAndGet(59_000L);
        registry.cancel(1L, "fresh-2");

        registry.open(1L, "stale", 3);
        registry.open(1L, "fresh-1", 3);
        registry.open(1L, "fresh-2", 3);

        assertThat(registry.isCancelled(1L, "stale")).isFalse();
        assertThat(registry.isCancelled(1L, "fresh-1")).isTrue();
        assertThat(registry.isCancelled(1L, "fresh-2")).isTrue();
    }
}
