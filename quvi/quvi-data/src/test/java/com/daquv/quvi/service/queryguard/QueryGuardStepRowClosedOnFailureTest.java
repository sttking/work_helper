package com.daquv.quvi.service.queryguard;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.entity.QueryGuardRunStatus;

/**
 * Purpose: incident — 2026-08-05. 단계 본문이 예외를 던지면 {@code startStep} 으로 연 step row 가 영구히
 * RUNNING 으로 남아, 그 한 행이 {@code countByStatus(RUNNING)>0} 을 참으로 만들어 운영자의 수동 실행과
 * 다음 tick 의 cycle 시작까지 전부 거절되던 건. 푸는 것은 stale sweep 뿐인데 그 임계는 야간 창 파생이라
 * 몇 시간이다.
 *
 * <p>잠그는 주장: 단계가 던져도 그 step row 는 반드시 terminal(FAILED)로 닫히고, 예외는 cycle 을 마감할
 * 호출자에게 그대로 전달된다. 단계에 들어가기 전(완료 단계 조회)에 던져도 cycle row 는 FAILED 로 닫힌다.</p>
 *
 * Rule: YJ-Q045
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QueryGuardStepRowClosedOnFailureTest {

    private static final String RUN_ID = "run-step-failure";
    private static final long PURGE_ROW_ID = 42L;

    @Mock private QueryGuardRunService runService;
    @Mock private QueryGuardExecuteService executeService;
    @Mock private QueryGuardPoolCycleService poolCycleService;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private QueryGuardSettingsResolver settingsResolver;
    @Mock private QueryGuardSqlLifecycleService lifecycle;
    @Mock private QueryGuardLiveCycleRegistry liveCycleRegistry;

    @InjectMocks
    private QueryGuardScheduleService service;

    @Test
    @DisplayName("단계가 예외를 던져도 step row 는 FAILED 로 닫힌다 — RUNNING 잔존이 이후 실행을 막지 않는다")
    void throwingStepStillClosesItsRow() {
        // 대상 DbSource 0건이라 앞 단계들은 빈 결과로 SUCCESS. purge 만 DB 오류로 던진다
        // (DbSource 별 fail-open 바깥의 실패 — 종전에는 여기서 endStep 에 도달하지 못했다).
        when(runService.startStep(anyString(), anyString(), any())).thenReturn(PURGE_ROW_ID);
        when(lifecycle.purgeExpiredEvents()).thenThrow(new IllegalStateException("db down"));

        service.continueCycleAsync(RUN_ID, null, null);

        verify(runService).endStep(eq(PURGE_ROW_ID), eq(QueryGuardRunStatus.FAILED), contains("오류 ID: "), isNull());
        // 예외는 삼켜지지 않는다 — cycle 은 FAILED 로 마감되고 뒤 단계는 진행하지 않는다.
        verify(runService).endCycle(eq(RUN_ID), eq(QueryGuardRunStatus.FAILED), contains("purge"));
        // 진행 중 표시는 반드시 회수된다 — 안 그러면 stale sweep 도 이 run 을 건너뛴다.
        verify(liveCycleRegistry).leave(RUN_ID);
    }

    @Test
    @DisplayName("완료 단계 조회가 던져도 cycle row 는 FAILED 로 닫힌다 — 단계에 들어가기 전의 실패도 RUNNING 을 남기지 않는다")
    void failingFinishedStepLookupStillClosesCycle() {
        when(runService.findFullySucceededSteps(RUN_ID)).thenThrow(new IllegalStateException("db down"));

        service.continueCycleAsync(RUN_ID, null, null);

        verify(runService).endCycle(eq(RUN_ID), eq(QueryGuardRunStatus.FAILED), contains("오류 ID: "));
        verify(runService, never()).startStep(anyString(), anyString(), any());
        verify(liveCycleRegistry).leave(RUN_ID);
    }

    @Test
    @DisplayName("정상 종료 단계는 SUCCESS 로 닫히고 cycle 은 FAILED 가 아니다")
    void succeedingCycleClosesSuccess() {
        when(runService.startStep(anyString(), anyString(), any())).thenReturn(PURGE_ROW_ID);

        service.continueCycleAsync(RUN_ID, null, null);

        verify(runService, never()).endStep(any(), eq(QueryGuardRunStatus.FAILED), any(), any());
        verify(runService).endCycle(eq(RUN_ID), eq(QueryGuardRunStatus.SUCCESS), isNull());
    }
}
