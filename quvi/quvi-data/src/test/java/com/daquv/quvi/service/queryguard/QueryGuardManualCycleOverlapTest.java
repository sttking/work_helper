package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;

/**
 * Purpose: invariant — 수동 전체 실행도 cycle 이 이미 RUNNING 이면 거절된다. PAUSED cycle 이 함께 있어도 재개해서
 * 두 cycle 을 겹치게 하지 않는다.
 *
 * Rule: YJ-Q008
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QueryGuardManualCycleOverlapTest {

    @Mock private QueryGuardRunService runService;
    @Mock private QueryGuardExecuteService executeService;
    @Mock private QueryGuardPoolCycleService poolCycleService;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private QueryGuardSettingsResolver settingsResolver;
    @Mock private QueryGuardSqlLifecycleService lifecycle;
    @Mock private QueryGuardLiveCycleRegistry liveCycleRegistry;

    @InjectMocks
    private QueryGuardScheduleService service;

    private static QueryGuardRun pausedCycle() {
        return QueryGuardRun.builder()
                .runId("run-paused").stepName("cycle").startedAt(LocalDateTime.now().minusHours(3))
                .status(QueryGuardRunStatus.PAUSED).build();
    }

    @Test
    @DisplayName("PAUSED cycle 이 있어도 다른 cycle 이 RUNNING 이면 거절 — 재개하지도 새로 시작하지도 않는다")
    void rejectsWhenPausedCycleCoexistsWithRunningCycle() {
        when(runService.findPausedCycle()).thenReturn(Optional.of(pausedCycle()));
        when(runService.isRunning()).thenReturn(true);

        assertThatThrownBy(() -> service.allocateOrResumeCycle()).isInstanceOf(BusinessException.class);

        verify(runService, never()).resumeCycle(anyString());
        verify(runService, never()).startCycle();
    }

    @Test
    @DisplayName("RUNNING 이 없고 PAUSED cycle 이 있으면 그 run_id 로 재개한다")
    void resumesPausedCycleWhenNothingRuns() {
        when(runService.isRunning()).thenReturn(false);
        when(runService.findPausedCycle()).thenReturn(Optional.of(pausedCycle()));

        assertThat(service.allocateOrResumeCycle()).isEqualTo("run-paused");

        verify(runService).resumeCycle("run-paused");
        verify(runService, never()).startCycle();
    }
}
