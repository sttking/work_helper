package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.QueryGuardPoolCycleService.StageOutcome;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.entity.QueryGuardRunStatus;

/**
 * Purpose: invariant — <b>연결 하나의 상태(담당자 없음·실행 주체 전환 거부) 때문에 단계 전체가 멈추지
 * 않는다.</b> 그 연결만 사유와 함께 멈추고 다음 연결은 같은 밤에 돈다. 단계를 PAUSED 로 닫는 것은
 * 창 도달·운영자 취소처럼 단계 전체를 멈추는 신호뿐이다 — 안 그러면 PAUSED cycle 이 야간 창 내내 매분
 * 재개돼 앞 연결만 반복 실측되고 뒤 연결은 그 밤에 돌지 않는다. 멈춘 사유는 지표 항목에 실려 창 도달과
 * 구분된다.
 *
 * Rule: YJ-Q030, YJ-Q035
 */
class QueryGuardStageConnectionHaltTest {

    private static final String RUN_ID = "run-1";
    private static final long STEP_ROW_ID = 5L;
    private static final String REASON = "SET LOCAL ROLE 거부";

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
                repository, settings, mock(QueryGuardSqlLifecycleService.class), mock(QueryGuardLiveCycleRegistry.class));
    }

    @Test
    @DisplayName("재검증: 앞 연결이 멈춰도 뒤 연결은 같은 밤에 돌고 단계는 SUCCESS 로 닫힌다 — 사유는 앞 연결 항목에 실린다")
    void revalidateGoesOnToNextConnection() {
        when(poolCycle.revalidateConnection(eq(first), any())).thenReturn(new StageOutcome(0, false, REASON));
        when(poolCycle.revalidateConnection(eq(second), any())).thenReturn(new StageOutcome(3, false));

        schedule.runStep(RUN_ID, "revalidate", null);

        verify(poolCycle).revalidateConnection(eq(second), any());
        String metrics = endedWith(QueryGuardRunStatus.SUCCESS);
        assertThat(metrics).contains("haltReason").contains(REASON);
        assertThat(metrics.indexOf("haltReason")).as("사유는 한 번, 멈춘 연결 항목에만").isEqualTo(metrics.lastIndexOf("haltReason"));
    }

    @Test
    @DisplayName("승격: 앞 연결이 멈춰도 뒤 연결은 같은 밤에 돌고 단계는 SUCCESS 로 닫힌다")
    void promoteGoesOnToNextConnection() {
        when(poolCycle.promoteCandidatesForConnection(eq(first), any())).thenReturn(new StageOutcome(0, false, REASON));
        when(poolCycle.promoteCandidatesForConnection(eq(second), any())).thenReturn(new StageOutcome(2, false));

        schedule.runStep(RUN_ID, "promote_candidate", null);

        verify(poolCycle).promoteCandidatesForConnection(eq(second), any());
        assertThat(endedWith(QueryGuardRunStatus.SUCCESS)).contains(REASON);
    }

    @Test
    @DisplayName("창 도달·운영자 취소처럼 단계 전체를 멈추는 신호는 뒤 연결을 돌리지 않고 PAUSED 로 닫는다")
    void stageWideStopStillPausesTheStep() {
        when(poolCycle.revalidateConnection(eq(first), any())).thenReturn(new StageOutcome(1, true));

        schedule.runStep(RUN_ID, "revalidate", null);

        verify(poolCycle, never()).revalidateConnection(eq(second), any());
        String metrics = endedWith(QueryGuardRunStatus.PAUSED);
        assertThat(metrics).as("창 도달에는 사유 항목이 없다").doesNotContain("haltReason");
    }

    private String endedWith(QueryGuardRunStatus expected) {
        ArgumentCaptor<String> metrics = ArgumentCaptor.forClass(String.class);
        verify(runService).endStep(eq(STEP_ROW_ID), eq(expected), any(), metrics.capture());
        return metrics.getValue();
    }

    private static DbSource connection(long id) {
        DbSource conn = mock(DbSource.class);
        when(conn.getId()).thenReturn(id);
        when(conn.supports(DbTransport.Operation.MEASURED_EXECUTION)).thenReturn(true);
        return conn;
    }
}
