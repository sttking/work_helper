package com.daquv.quvi.service.queryguard;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;

/**
 * Purpose: incident — 2026-08-05, 야간 사이클이 매일 04:00 에 "실패"로 찍히고 다음 밤이 같은 단계를
 * 통째로 재실행하던 건. 원인은 stale sweep 이 (a) 야간 창(4시간)보다 짧은 임계로 진행 중인 cycle 을
 * 좀비로 보고 (b) 그것을 FAILED 로 닫아 그 밤을 통째로 끝냈던 것.
 *
 * <p>여기서 잠그는 것: 좀비로 판정된 cycle row 는 <b>재개 가능한 PAUSED</b> 로 닫히고, 이 프로세스가
 * 지금 진행 중인 run 은 임계를 넘겨도 손대지 않는다.</p>
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardStaleSweepSafetyTest {

    @Mock
    private QueryGuardRunRepository repository;

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private QueryGuardSchedulerLockRepository schedulerLockRepository;

    @Mock
    private InstanceIdProvider instanceIdProvider;

    @Mock
    private QueryGuardLiveCycleRegistry liveCycleRegistry;

    @InjectMocks
    private QueryGuardRunService service;

    private static final long ONE_HOUR_MS = 3_600_000L;

    private QueryGuardRun running(String runId, String stepName, long ageHours) {
        return QueryGuardRun.builder()
                .runId(runId).stepName(stepName)
                .startedAt(LocalDateTime.now().minusHours(ageHours))
                .status(QueryGuardRunStatus.RUNNING).build();
    }

    @Test
    @DisplayName("좀비 cycle 은 FAILED 가 아니라 PAUSED — 그 밤을 끝내지 않고 다음 tick 이 재개한다")
    void staleCycleRowBecomesResumablePaused() {
        QueryGuardRun cycle = running("run-1", "cycle", 5);
        QueryGuardRun step = running("run-1", "revalidate", 5);
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(cycle, step)));

        service.failStaleRunningRows(ONE_HOUR_MS);

        verify(repository).closeIfUnchanged(same(cycle), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.PAUSED), any(), any());
        // 죽은 것은 그 작업 단위다 — 재개 시 다시 잡히도록 FAILED 로 남긴다.
        verify(repository).closeIfUnchanged(same(step), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.FAILED), any(), any());
    }

    @Test
    @DisplayName("이 프로세스가 진행 중인 run 은 임계를 넘겨도 건드리지 않는다(cutoff 없는 수동 run-full)")
    void liveRunIsExemptFromThreshold() {
        QueryGuardRun cycle = running("run-live", "cycle", 12);
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(cycle)));
        when(liveCycleRegistry.isLive("run-live")).thenReturn(true);

        service.failStaleRunningRows(ONE_HOUR_MS);

        verify(repository, never()).closeIfUnchanged(any(), any(), any(), any(), any());
    }
}
