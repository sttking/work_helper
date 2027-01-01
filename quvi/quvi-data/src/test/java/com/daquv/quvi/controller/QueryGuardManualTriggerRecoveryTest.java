package com.daquv.quvi.controller;

import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.QueryGuardLiveCycleRegistry;
import com.daquv.quvi.service.queryguard.QueryGuardRunService;
import com.daquv.quvi.service.queryguard.QueryGuardScheduleService;
import com.daquv.quvi.service.queryguard.QueryGuardPoolCycleService;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: incident — 2026-08-05. cycle row 는 RUNNING 으로 커밋됐는데 진행할 스레드 없이 남으면 이후 모든 cycle 이
 * "다른 사이클이 진행 중"으로 거절되던 건 — 야간 dispatcher 와 같은 일이 수동 trigger(전체 실행·단일 단계 실행)로
 * 다시 오지 않게 한다.
 */
@DisplayName("Query Guard 수동 trigger — 실패해도 RUNNING cycle row 를 남기지 않는다")
class QueryGuardManualTriggerRecoveryTest {

    private final QueryGuardRunService runService = mock(QueryGuardRunService.class);
    private QueryGuardScheduleService scheduleService;
    private MockMvc http;

    @BeforeEach
    void setUp() {
        scheduleService = spy(new QueryGuardScheduleService(runService,
                mock(QueryGuardExecuteService.class), mock(QueryGuardPoolCycleService.class),
                mock(DbSourceRepository.class), mock(QueryGuardSettingsResolver.class),
                mock(QueryGuardSqlLifecycleService.class), mock(QueryGuardLiveCycleRegistry.class)));
        http = MockMvcBuilders.standaloneSetup(new QueryGuardScheduleController(runService, scheduleService,
                        mock(UniverseScopeGuard.class), mock(QueryGuardSettingsResolver.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        when(runService.isRunning()).thenReturn(false);
        when(runService.findPausedCycle()).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("전체 실행 — dispatch 가 거절되면 cycle 을 PAUSED 로 되돌린다")
    void fullRunRejectedDispatchPausesCycle() throws Exception {
        when(runService.startCycle()).thenReturn("run-1");
        doThrow(new TaskRejectedException("executor busy"))
                .when(scheduleService).continueCycleAsync(eq("run-1"), any(), any());

        http.perform(post("/query-guard/schedule/run-full"))
                .andExpect(status().isConflict());

        // FAILED 가 아니라 PAUSED 여야 한다 — 다시 누르거나 야간 tick 이 같은 run_id 를 이어받는다.
        verify(runService).endCycle(eq("run-1"), eq(QueryGuardRunStatus.PAUSED), contains("dispatch 실패"));
    }

    @Test
    @DisplayName("전체 실행 — 그 밖의 dispatch 실패도 cycle 을 PAUSED 로 되돌린다")
    void fullRunDispatchFaultPausesCycle() throws Exception {
        when(runService.startCycle()).thenReturn("run-2");
        doThrow(new IllegalStateException("pool closed"))
                .when(scheduleService).continueCycleAsync(eq("run-2"), any(), any());

        http.perform(post("/query-guard/schedule/run-full"))
                .andExpect(status().isInternalServerError());

        verify(runService).endCycle(eq("run-2"), eq(QueryGuardRunStatus.PAUSED), contains("dispatch 실패"));
    }

    @Test
    @DisplayName("단일 단계 실행 — 스스로 연 cycle 은 단계가 예외를 던지면 FAILED 로 닫는다")
    void singleStepThrowingClosesOwnCycleFailed() throws Exception {
        when(runService.startCycle()).thenReturn("run-3");

        http.perform(post("/query-guard/schedule/run-step/{name}", "no-such-step"))
                .andExpect(status().isBadRequest());

        verify(runService).endCycle(eq("run-3"), eq(QueryGuardRunStatus.FAILED), anyString());
    }

    @Test
    @DisplayName("단일 단계 실행 — 스스로 연 cycle 은 단계 결과가 FAILED 면 FAILED 로 닫는다")
    void singleStepFailedResultClosesOwnCycleFailed() throws Exception {
        when(runService.startCycle()).thenReturn("run-4");
        doReturn(stepResult(QueryGuardRunStatus.FAILED))
                .when(scheduleService).runStep(eq("run-4"), eq("revalidate"), any());

        http.perform(post("/query-guard/schedule/run-step/{name}", "revalidate"))
                .andExpect(status().isOk());

        verify(runService).endCycle(eq("run-4"), eq(QueryGuardRunStatus.FAILED), isNull());
    }

    @Test
    @DisplayName("단일 단계 실행 — 스스로 연 cycle 은 단계가 끝나면 SUCCESS 로 닫는다")
    void singleStepSuccessClosesOwnCycle() throws Exception {
        when(runService.startCycle()).thenReturn("run-5");
        doReturn(stepResult(QueryGuardRunStatus.SUCCESS))
                .when(scheduleService).runStep(eq("run-5"), eq("revalidate"), any());

        http.perform(post("/query-guard/schedule/run-step/{name}", "revalidate"))
                .andExpect(status().isOk());

        verify(runService).endCycle(eq("run-5"), eq(QueryGuardRunStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("전체 실행 — cycle 을 되돌리다 실패해도 dispatch 거절이 그대로 응답된다")
    void fullRunRejectedDispatchSurvivesFailedCleanup() throws Exception {
        when(runService.startCycle()).thenReturn("run-6");
        doThrow(new TaskRejectedException("executor busy"))
                .when(scheduleService).continueCycleAsync(eq("run-6"), any(), any());
        doThrow(new IllegalStateException("db down"))
                .when(runService).endCycle(eq("run-6"), any(), any());

        http.perform(post("/query-guard/schedule/run-full"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("단일 단계 실행 — cycle 을 닫다 실패해도 단계의 원래 실패가 그대로 응답된다")
    void singleStepFailureSurvivesFailedCleanup() throws Exception {
        when(runService.startCycle()).thenReturn("run-7");
        doThrow(new IllegalStateException("db down"))
                .when(runService).endCycle(eq("run-7"), any(), any());

        http.perform(post("/query-guard/schedule/run-step/{name}", "no-such-step"))
                .andExpect(status().isBadRequest());
    }

    private static Map<String, Object> stepResult(QueryGuardRunStatus status) {
        Map<String, Object> result = new HashMap<>();
        result.put("step", "revalidate");
        result.put("status", status);
        return result;
    }
}
