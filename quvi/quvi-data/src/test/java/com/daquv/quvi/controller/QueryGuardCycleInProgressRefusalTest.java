package com.daquv.quvi.controller;

import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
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

import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — 다른 Query Guard cycle 이 진행 중이라 실행을 거절하면 그것은 기다렸다 다시 하면 풀리는 거절(4xx)이고,
 * 화면에 그 문장이 그대로 닿는다. 서버 사건의 정해진 문구와 오류 ID 로 바뀌는 것은 진짜 dispatch 실패뿐이다.
 *
 * Rule: SS-I9
 */
@DisplayName("Query Guard — 진행 중 cycle 거절은 4xx 문장 그대로")
class QueryGuardCycleInProgressRefusalTest {

    private static final String IN_PROGRESS = ExceptionMessage.QUERY_GUARD_CYCLE_IN_PROGRESS.getMessage();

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
        when(runService.findPausedCycle()).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("전체 실행 — 다른 cycle 이 RUNNING 이면 409 와 그 문장")
    void fullRunWhileAnotherRuns() throws Exception {
        when(runService.isRunning()).thenReturn(true);

        http.perform(post("/query-guard/schedule/run-full"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(IN_PROGRESS));
    }

    @Test
    @DisplayName("전체 실행 — executor 가 다른 cycle 을 붙들고 있어 dispatch 가 거절되면 409 와 그 문장")
    void fullRunRejectedByBusyExecutor() throws Exception {
        when(runService.isRunning()).thenReturn(false);
        when(runService.startCycle()).thenReturn("run-1");
        doThrow(new TaskRejectedException("executor busy"))
                .when(scheduleService).continueCycleAsync(eq("run-1"), any(), any());

        http.perform(post("/query-guard/schedule/run-full"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(IN_PROGRESS));
    }

    @Test
    @DisplayName("전체 실행 — 그 밖의 dispatch 실패는 서버 사건이라 원문 없이 정해진 문구")
    void fullRunDispatchFaultStaysServerError() throws Exception {
        when(runService.isRunning()).thenReturn(false);
        when(runService.startCycle()).thenReturn("run-2");
        doThrow(new IllegalStateException("pool closed at 10.0.0.7"))
                .when(scheduleService).continueCycleAsync(eq("run-2"), any(), any());

        http.perform(post("/query-guard/schedule/run-full"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(containsString(ExceptionMessage.INTERNAL_ERROR.getMessage())))
                .andExpect(jsonPath("$.message").value(not(containsString("10.0.0.7"))));
    }

    @Test
    @DisplayName("단일 단계 실행 — 다른 cycle 이 RUNNING 이면 409 와 그 문장")
    void singleStepWhileAnotherRuns() throws Exception {
        when(runService.isRunning()).thenReturn(true);

        http.perform(post("/query-guard/schedule/run-step/{name}", "revalidate"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(IN_PROGRESS));
    }

    @Test
    @DisplayName("단일 단계 실행 — runId 를 지정해도 cycle 이 RUNNING 이면 409 와 그 문장")
    void namedRunStepWhileACycleRuns() throws Exception {
        when(runService.isRunning()).thenReturn(true);

        http.perform(post("/query-guard/schedule/run-step/{name}", "promote_candidate").param("runId", "run-paused"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(IN_PROGRESS));
    }
}
