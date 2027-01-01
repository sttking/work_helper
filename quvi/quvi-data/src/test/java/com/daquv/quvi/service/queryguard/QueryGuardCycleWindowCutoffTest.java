package com.daquv.quvi.service.queryguard;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.QueryGuardPoolCycleService.StageOutcome;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;

/**
 * Purpose: invariant — 야간 창이 <b>단계 안에서</b> 닫히면 남은 DbSource 는 실측하지 않고 그 step row 를
 * SUCCESS 가 아니라 PAUSED 로 닫으며(SUCCESS 로 닫으면 다음 밤이 남은 표본을 집지 않는다), 창이
 * <b>단계 사이에서</b> 닫히면 끝난 단계는 SUCCESS 로 두고 다음 단계는 row 조차 열지 않은 채 cycle 을 PAUSED 로
 * 마감한다. 창 밖의 실측은 곧 업무시간의 고객 DB 부하다. 창 시각은 KST 로 읽는다 — 시계의 zone 은 UTC 로 두어,
 * 시계(JVM 기본 TZ)의 zone 으로 읽으면 05:58 KST 가 20:58 이 되어 첫 DbSource 전에 멈추는 것도 함께 잠근다.
 */
class QueryGuardCycleWindowCutoffTest {

    private static final String RUN_ID = "run-window";
    private static final long STEP_ROW_ID = 7L;
    private static final LocalTime WINDOW_END = LocalTime.of(6, 0);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-18T20:58:00Z")); // 05:58 KST
    private QueryGuardRunService runService;
    private QueryGuardPoolCycleService poolCycle;
    private QueryGuardScheduleService schedule;
    private DbSource first;
    private DbSource second;

    @BeforeEach
    void setUp() {
        runService = mock(QueryGuardRunService.class);
        poolCycle = mock(QueryGuardPoolCycleService.class);
        DbSourceRepository repository = mock(DbSourceRepository.class);
        QueryGuardSettingsResolver settings = mock(QueryGuardSettingsResolver.class);
        first = connection(1L);
        second = connection(2L);
        when(repository.findQueryGuardCycleTargets()).thenReturn(List.of(first, second));
        when(settings.enabledFor(any(DbSource.class))).thenReturn(true);
        when(runService.startStep(anyString(), anyString(), any())).thenReturn(STEP_ROW_ID);
        schedule = new QueryGuardScheduleService(runService, mock(QueryGuardExecuteService.class), poolCycle,
                repository, settings, mock(QueryGuardSqlLifecycleService.class),
                mock(QueryGuardLiveCycleRegistry.class), clock);
    }

    @Test
    @DisplayName("창이 첫 DbSource 실측 중에 닫히면 뒤 DbSource 는 돌지 않고 단계·cycle 이 PAUSED 로 닫힌다")
    void windowClosingMidStepPausesTheStep() {
        when(poolCycle.revalidateConnection(eq(first), any())).thenAnswer(inv -> {
            clock.advance(Duration.ofMinutes(5));
            return new StageOutcome(1, false);
        });

        schedule.continueCycleAsync(RUN_ID, LocalTime.of(1, 0), WINDOW_END);

        verify(poolCycle, never()).revalidateConnection(eq(second), any());
        verify(runService).endStep(eq(STEP_ROW_ID), eq(QueryGuardRunStatus.PAUSED), isNull(), any());
        verify(runService, never()).endStep(any(), eq(QueryGuardRunStatus.SUCCESS), any(), any());
        verify(runService, never()).startStep(eq(RUN_ID), eq("promote_candidate"), any());
        verify(runService).endCycle(RUN_ID, QueryGuardRunStatus.PAUSED, null);
    }

    @Test
    @DisplayName("창이 마지막 DbSource 실측 중에 닫히면 그 단계는 SUCCESS, 다음 단계는 열리지 않고 cycle 이 PAUSED 로 닫힌다")
    void windowClosingBetweenStepsPausesBeforeTheNextStep() {
        when(poolCycle.revalidateConnection(eq(first), any())).thenReturn(new StageOutcome(1, false));
        when(poolCycle.revalidateConnection(eq(second), any())).thenAnswer(inv -> {
            clock.advance(Duration.ofMinutes(5));
            return new StageOutcome(1, false);
        });

        schedule.continueCycleAsync(RUN_ID, LocalTime.of(1, 0), WINDOW_END);

        verify(runService).endStep(eq(STEP_ROW_ID), eq(QueryGuardRunStatus.SUCCESS), isNull(), any());
        verify(runService, never()).endStep(any(), eq(QueryGuardRunStatus.PAUSED), any(), any());
        verify(runService, never()).startStep(eq(RUN_ID), eq("promote_candidate"), any());
        verify(poolCycle, never()).promoteCandidatesForConnection(any(), any());
        verify(runService).endCycle(RUN_ID, QueryGuardRunStatus.PAUSED, null);
    }

    private static DbSource connection(long id) {
        DbSource conn = mock(DbSource.class);
        when(conn.getId()).thenReturn(id);
        when(conn.supports(DbTransport.Operation.MEASURED_EXECUTION)).thenReturn(true);
        return conn;
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }
    }
}
