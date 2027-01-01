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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.instance.InstanceRegistry;

/**
 * Purpose: invariant — 다른 인스턴스가 재개해 진행 중인 cycle 은, 그 row 의 startedAt 이 처음 시작한 밤이라 임계를
 * 넘겨도 이 인스턴스의 stale sweep 이 PAUSED 로 닫지 않는다. 닫으면 단계 사이에 RUNNING row 가 없는 틈에 같은
 * run 이 한 번 더 재개되어 두 cycle 이 같은 고객 DB 를 동시에 친다. 소유 process 가 죽었으면 나이 백스톱이 그대로
 * 닫는다.
 *
 * Rule: YJ-Q008
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardResumedCycleStaleSweepTest {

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

    @Mock
    private InstanceRegistry instanceRegistry;

    @InjectMocks
    private QueryGuardRunService service;

    private static final long SIX_HOURS_MS = 6 * 3_600_000L;

    @BeforeEach
    void setUp() {
        when(instanceIdProvider.get()).thenReturn("instance-a");
        when(instanceIdProvider.bootId()).thenReturn("boot-a");
    }

    // 전날 밤 시작해 PAUSED 로 닫혔다가 오늘 밤 재개된 cycle row — startedAt 은 첫 밤 그대로다.
    private QueryGuardRun resumedCycle(String owner, String boot) {
        return QueryGuardRun.builder()
                .runId("run-1").stepName("cycle")
                .startedAt(LocalDateTime.now().minusHours(25))
                .status(QueryGuardRunStatus.RUNNING)
                .ownerInstance(owner).ownerBootId(boot)
                .build();
    }

    @Test
    @DisplayName("살아 있는 다른 process 가 재개한 cycle 은 임계를 넘긴 startedAt 이어도 RUNNING 으로 남는다")
    void resumedCycleOfLiveOtherProcessStaysRunning() {
        QueryGuardRun cycle = resumedCycle("instance-b", "boot-b");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(cycle)));
        when(instanceRegistry.isLive("instance-b", "boot-b")).thenReturn(true);

        service.failStaleRunningRows(SIX_HOURS_MS);

        verify(repository, never()).closeIfUnchanged(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("같은 instance id 의 다른 boot 가 살아 있으면 그 cycle 도 남는다(hostname 폴백 공유)")
    void sameInstanceIdOtherLiveBootStaysRunning() {
        QueryGuardRun cycle = resumedCycle("instance-a", "boot-other");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(cycle)));
        when(instanceRegistry.isLive("instance-a", "boot-other")).thenReturn(true);

        service.failStaleRunningRows(SIX_HOURS_MS);

        verify(repository, never()).closeIfUnchanged(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("소유 process 가 죽었으면 나이 백스톱이 cycle 을 재개 가능한 PAUSED 로 닫는다")
    void cycleOfDeadOwnerIsPaused() {
        QueryGuardRun cycle = resumedCycle("instance-b", "boot-b");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(cycle)));
        when(instanceRegistry.isLive("instance-b", "boot-b")).thenReturn(false);

        service.failStaleRunningRows(SIX_HOURS_MS);

        verify(repository).closeIfUnchanged(same(cycle), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.PAUSED), any(), any());
    }

    @Test
    @DisplayName("이 process 의 row 는 생존이 아니라 이 process 가 붙들고 있는지로 판정한다 — 놓친 좀비는 닫는다")
    void ownZombieIsPausedRegardlessOfLiveness() {
        QueryGuardRun cycle = resumedCycle("instance-a", "boot-a");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(cycle)));

        service.failStaleRunningRows(SIX_HOURS_MS);

        verify(repository).closeIfUnchanged(same(cycle), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.PAUSED), any(), any());
    }

    @Test
    @DisplayName("죽은 소유자의 cycle 을 PAUSED 로 닫을 때 그 run 의 어린 RUNNING 단계 row 도 FAILED 로 닫는다")
    void youngRunningStageOfClosedCycleIsFailed() {
        QueryGuardRun cycle = resumedCycle("instance-b", "boot-b");
        QueryGuardRun youngStage = QueryGuardRun.builder()
                .runId("run-1").stepName("revalidate")
                .startedAt(LocalDateTime.now().minusMinutes(5))
                .status(QueryGuardRunStatus.RUNNING)
                .ownerInstance("instance-b").ownerBootId("boot-b")
                .build();
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(cycle)));
        when(repository.findByRunIdOrderByStartedAtAsc("run-1")).thenReturn(List.of(cycle, youngStage));
        when(instanceRegistry.isLive("instance-b", "boot-b")).thenReturn(false);
        when(repository.closeIfUnchanged(same(cycle), any(), any(), any(), any())).thenReturn(1);

        service.failStaleRunningRows(SIX_HOURS_MS);

        verify(repository).closeIfUnchanged(same(youngStage), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.FAILED), any(), any());
    }
}
