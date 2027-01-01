package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;

/**
 * Purpose: invariant — 야간 실측 단계(재검증·승격·튜닝)에서 Query Guard 가 켜졌지만 transport 가 측정 실행을
 * 못 하는 DbSource 는 조용히 빠지지 않고, transport 가 밝힌 사유를 실은 행으로 단계 결과에 남는다. Query Guard
 * 가 꺼진 DbSource 만 행 없이 빠진다.
 *
 * Rule: DB-A3
 */
class QueryGuardStageUnsupportedTransportTest {

    private static final String RUN_ID = "run-1";
    private static final long STEP_ROW_ID = 5L;
    private static final String REASON =
            DbTransport.PROXY.support(DbTransport.Operation.MEASURED_EXECUTION).reason();

    private QueryGuardRunService runService;
    private DbSourceRepository repository;
    private QueryGuardSettingsResolver settings;
    private QueryGuardScheduleService schedule;

    @BeforeEach
    void setUp() {
        runService = mock(QueryGuardRunService.class);
        repository = mock(DbSourceRepository.class);
        settings = mock(QueryGuardSettingsResolver.class);
        when(runService.startStep(anyString(), anyString(), any())).thenReturn(STEP_ROW_ID);
        schedule = new QueryGuardScheduleService(runService, mock(QueryGuardExecuteService.class),
                mock(QueryGuardPoolCycleService.class), repository, settings,
                mock(QueryGuardSqlLifecycleService.class), mock(QueryGuardLiveCycleRegistry.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"revalidate", "promote_candidate", "tune_blocked"})
    @DisplayName("그 DbSource 만 겨눈 실행도 빈 결과가 아니라 사유를 실은 행을 돌려준다")
    void declinedTransportLeavesReasonRow(String step) {
        DbSource proxy = proxy(7L);
        when(repository.findById(7L)).thenReturn(Optional.of(proxy));
        when(settings.enabledFor(proxy)).thenReturn(true);

        schedule.runStep(RUN_ID, step, 7L);

        assertThat(endedMetrics()).contains("\"dbConnectionId\":7").contains("unsupportedReason").contains(REASON);
    }

    @Test
    @DisplayName("Query Guard 가 꺼진 DbSource 는 transport 와 상관없이 행 없이 빠진다")
    void disabledSourceStaysOut() {
        DbSource proxy = proxy(7L);
        when(repository.findQueryGuardCycleTargets()).thenReturn(List.of(proxy));
        when(settings.enabledFor(proxy)).thenReturn(false);

        schedule.runStep(RUN_ID, "revalidate", null);

        assertThat(endedMetrics()).isEqualTo("[]");
    }

    private String endedMetrics() {
        ArgumentCaptor<String> metrics = ArgumentCaptor.forClass(String.class);
        verify(runService).endStep(eq(STEP_ROW_ID), eq(QueryGuardRunStatus.SUCCESS), any(),
                metrics.capture());
        return metrics.getValue();
    }

    private static DbSource proxy(long id) {
        DbSource conn = mock(DbSource.class);
        when(conn.getId()).thenReturn(id);
        when(conn.transport()).thenReturn(DbTransport.PROXY);
        when(conn.supports(DbTransport.Operation.MEASURED_EXECUTION)).thenReturn(false);
        return conn;
    }
}
