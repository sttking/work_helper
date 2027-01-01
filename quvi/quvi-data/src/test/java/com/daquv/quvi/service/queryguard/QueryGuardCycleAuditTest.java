package com.daquv.quvi.service.queryguard;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskRejectedException;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.queryguard.QueryGuardRunService.ScheduledAction;
import com.daquv.quvi.service.queryguard.QueryGuardRunService.ScheduledCycleDecision;
import com.daquv.quvi.util.ProductZone;

/**
 * Purpose: invariant — 야간 cycle 시작·재개의 Audit Log 줄은 dispatch 가 받아들여졌을 때만 허용 줄이고, 거부된
 * dispatch 는 같은 Action 의 차단 줄로 사유와 함께 남는다. 허용 줄이 dispatch 전에 남으면 거부가 이어지는 동안
 * 아무것도 재개되지 않았는데 매분 cycle 이 다시 선 것으로 읽힌다.
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardCycleAuditTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 26);

    @Mock
    private QueryGuardRunService runService;

    @Mock
    private QueryGuardScheduleService scheduleService;

    @Mock
    private QueryGuardSafePoolResyncService poolResync;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private QueryGuardSettingsResolver settingsResolver;

    private QueryGuardScheduleDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        when(settingsResolver.nightlyWindow()).thenReturn(Optional.of(
                new QueryGuardSettingsResolver.NightlyWindow(LocalTime.of(2, 0), LocalTime.of(6, 0))));
        Clock inWindow = Clock.fixed(ZonedDateTime.of(DAY, LocalTime.of(3, 0), ProductZone.ZONE).toInstant(),
                ProductZone.ZONE);
        dispatcher = new QueryGuardScheduleDispatcher(runService, scheduleService, poolResync, auditLogService,
                settingsResolver, 0L, 0L, inWindow);
    }

    @Test
    void acceptedResumeIsOneAllowedLine() {
        when(runService.decideScheduledCycle(DAY)).thenReturn(new ScheduledCycleDecision(ScheduledAction.RESUME, "run-1"));

        dispatcher.tick();

        verify(auditLogService).recordAs("scheduler", "query-guard.cycle.resume", "run-1", true, null, null);
        verifyNoMoreInteractions(auditLogService);
    }

    @Test
    void rejectedResumeIsOneBlockedLineWithReason() {
        when(runService.decideScheduledCycle(DAY)).thenReturn(new ScheduledCycleDecision(ScheduledAction.RESUME, "run-1"));
        doThrow(new TaskRejectedException("executor busy"))
                .when(scheduleService).continueCycleAsync(eq("run-1"), any(), any());

        dispatcher.tick();

        verify(auditLogService).recordAs(eq("scheduler"), eq("query-guard.cycle.resume"), eq("run-1"), eq(false),
                anyString(), isNull());
        verifyNoMoreInteractions(auditLogService);
    }

    @Test
    void failedStartIsOneBlockedLineWithReason() {
        when(runService.decideScheduledCycle(DAY)).thenReturn(new ScheduledCycleDecision(ScheduledAction.START, "run-2"));
        doThrow(new IllegalStateException("boom"))
                .when(scheduleService).continueCycleAsync(eq("run-2"), any(), any());

        dispatcher.tick();

        verify(auditLogService).recordAs(eq("scheduler"), eq("query-guard.cycle.start"), eq("run-2"), eq(false),
                argThat(reason -> reason.startsWith("dispatch 실패: ") && reason.contains("오류 ID: ")
                        && !reason.contains("boom")),
                isNull());
        verifyNoMoreInteractions(auditLogService);
    }
}
