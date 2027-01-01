package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.LocalTime;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.service.audit.AuditLogService;

/**
 * Purpose: incident — 2026-08-05. (1) cycle row 는 커밋됐는데 async dispatch 가 거부되면(executor
 * queueCapacity=0 + AbortPolicy) 진행 스레드 없이 RUNNING row 만 남아 그 밤의 남은 tick 이 전부 NONE 이
 * 되던 건. (2) stale sweep 임계가 야간 창보다 짧아 진행 중인 cycle 을 매일 밤 좀비로 마감하던 건.
 * (3) 기동 후 고아 RUNNING 정리의 DB 오류가 ApplicationReadyEvent listener 밖으로 던져져 앱 기동을 막던 건(#2758).
 *
 * Rule: YJ-Q033
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardScheduleDispatcherRecoveryTest {

    private static final long HOUR_MS = 3_600_000L;

    @Mock
    private QueryGuardRunService runService;

    @Mock
    private QueryGuardScheduleService scheduleService;

    @Mock
    private QueryGuardSafePoolResyncService poolResync;

    @Mock
    private QueryGuardSettingsResolver settingsResolver;

    private QueryGuardScheduleDispatcher dispatcher(long staleRunningTimeoutMs) {
        lenient().when(settingsResolver.nightlyWindow()).thenReturn(Optional.of(
                new QueryGuardSettingsResolver.NightlyWindow(LocalTime.of(2, 0), LocalTime.of(6, 0))));
        return new QueryGuardScheduleDispatcher(runService, scheduleService, poolResync, mock(AuditLogService.class),
                settingsResolver, staleRunningTimeoutMs, 2 * HOUR_MS, Clock.systemUTC());
    }

    @Test
    @DisplayName("dispatch 가 거부되면 cycle 을 PAUSED 로 되돌려 다음 tick 이 재개할 수 있게 한다")
    void rejectedDispatchLeavesResumableCycle() {
        doThrow(new RejectedExecutionException("executor busy"))
                .when(scheduleService).continueCycleAsync(eq("run-1"), any(), any());

        dispatcher(0L).dispatch("resume", "run-1", LocalTime.of(2, 0), LocalTime.of(6, 0));

        // FAILED 가 아니라 PAUSED 여야 한다 — FAILED 면 같은 날 새 cycle 이 서지 않아 그 밤이 통째로 죽는다.
        verify(runService).endCycle(eq("run-1"), eq(QueryGuardRunStatus.PAUSED), contains("dispatch 실패"));
    }

    @Test
    @DisplayName("stale 임계는 야간 창(4h)보다 짧을 수 없다 — 명시값이 짧으면 창+여유로 올려 적용")
    void thresholdNeverShorterThanNightWindow() {
        dispatcher(2 * HOUR_MS).sweepStaleRuns(); // 창보다 짧다

        assertThat(capturedThreshold()).isEqualTo(6 * HOUR_MS);
    }

    @Test
    @DisplayName("임계 미지정(0)이면 야간 창에서 파생한다 — 손으로 맞추게 두지 않는다")
    void thresholdDerivedWhenUnset() {
        dispatcher(0L).sweepStaleRuns();

        assertThat(capturedThreshold()).isEqualTo(6 * HOUR_MS);
    }

    @Test
    @DisplayName("창보다 긴 명시값은 그대로 존중한다")
    void explicitLongerThresholdIsHonoured() {
        dispatcher(12 * HOUR_MS).sweepStaleRuns();

        assertThat(capturedThreshold()).isEqualTo(12 * HOUR_MS);
    }

    @Test
    @DisplayName("기동 후 고아 RUNNING 정리가 실패해도 기동을 막지 않는다 — 주기 sweep 이 뒤에 회수한다")
    void orphanCleanupFailureDoesNotFailStartup() {
        doThrow(new IllegalStateException("db down")).when(runService).failOrphanedRunningRows(anyLong());

        assertThatCode(() -> dispatcher(0L).cleanupOrphanedRuns()).doesNotThrowAnyException();
    }

    private long capturedThreshold() {
        ArgumentCaptor<Long> captor = ArgumentCaptor.forClass(Long.class);
        verify(runService).failStaleRunningRows(captor.capture());
        return captor.getValue();
    }
}
