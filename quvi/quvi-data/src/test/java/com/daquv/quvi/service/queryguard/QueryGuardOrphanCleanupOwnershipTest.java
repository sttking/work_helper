package com.daquv.quvi.service.queryguard;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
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
import com.daquv.quvi.service.instance.InstanceRegistry;

/**
 * Purpose: property — 기동 시 좀비 정리는 "내 인스턴스 + legacy NULL owner" 이면서 stale 임계보다 오래된 RUNNING 만
 * 마감하고, 타 인스턴스 소유 RUNNING 과 임계보다 젊은 RUNNING 은 0건 변경한다. 다중 인스턴스에서 인스턴스 B
 * 기동이 인스턴스 A 의 live RUNNING cycle 을 stomp 하던 가정을 정량 invariant 로 잠근다. 같은 instance id 의 살아 있는
 * 다른 boot 가 재개한 cycle 은 startedAt 이 첫 밤이라 임계를 넘겨도 마감하지 않는다.
 *
 * Rule: YJ-Q028
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardOrphanCleanupOwnershipTest {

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

    private static final long ONE_HOUR_MS = 3_600_000L;

    private QueryGuardRun running(String owner) {
        return running(owner, LocalDateTime.now().minusHours(2));
    }

    private QueryGuardRun running(String owner, LocalDateTime startedAt) {
        return QueryGuardRun.builder()
                .runId("r-" + owner).stepName("cycle").startedAt(startedAt)
                .status(QueryGuardRunStatus.RUNNING).ownerInstance(owner).build();
    }

    @Test
    @DisplayName("내 소유 + legacy NULL 만 마감, 타 인스턴스 RUNNING 은 보존")
    void cleansOnlyOwnAndLegacyRows() {
        QueryGuardRun mine = running("inst-A");
        QueryGuardRun other = running("inst-B");
        QueryGuardRun legacy = running(null);
        when(instanceIdProvider.get()).thenReturn("inst-A");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(List.of(mine, other, legacy));

        service.failOrphanedRunningRows(ONE_HOUR_MS);

        verify(repository).closeIfUnchanged(same(mine), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.PAUSED), any(), any());
        verify(repository).closeIfUnchanged(same(legacy), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.PAUSED), any(), any());
        // 타 인스턴스 row 는 손대지 않는다 (stomp 방지)
        verify(repository, never()).closeIfUnchanged(same(other), any(), any(), any(), any());
    }

    @Test
    @DisplayName("임계를 넘긴 내 cycle row 는 PAUSED(다음 tick 이 같은 run_id 로 재개), step row 만 FAILED")
    void pausesCycleRowsAndFailsStepRows() {
        QueryGuardRun cycle = running("inst-A");
        QueryGuardRun step = QueryGuardRun.builder()
                .runId("r-inst-A").stepName("revalidate").startedAt(LocalDateTime.now().minusHours(2))
                .status(QueryGuardRunStatus.RUNNING).ownerInstance("inst-A").build();
        when(instanceIdProvider.get()).thenReturn("inst-A");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(List.of(cycle, step));

        service.failOrphanedRunningRows(ONE_HOUR_MS);

        verify(repository).closeIfUnchanged(same(cycle), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.PAUSED), any(), any());
        verify(repository).closeIfUnchanged(same(step), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.FAILED), any(), any());
    }

    @Test
    @DisplayName("내 소유여도 임계보다 젊은 RUNNING 은 보존 — 같은 instance id 를 가진 다른 프로세스의 살아 있는 cycle 일 수 있다")
    void leavesOwnRowsYoungerThanTheThreshold() {
        QueryGuardRun justStarted = running("inst-A", LocalDateTime.now().minusMinutes(1));
        when(instanceIdProvider.get()).thenReturn("inst-A");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(List.of(justStarted));

        service.failOrphanedRunningRows(ONE_HOUR_MS);

        verify(repository, never()).closeIfUnchanged(same(justStarted), any(), any(), any(), any());
    }

    @Test
    @DisplayName("임계를 모르면(0) 내 소유·legacy RUNNING 도 보존 — 나이 조건 없이는 마감하지 않는다")
    void leavesEverythingWhenTheThresholdIsUnknown() {
        QueryGuardRun mine = running("inst-A");
        QueryGuardRun legacy = running(null);
        lenient().when(instanceIdProvider.get()).thenReturn("inst-A");
        lenient().when(repository.findByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(List.of(mine, legacy));

        service.failOrphanedRunningRows(0L);

        verify(repository, never()).closeIfUnchanged(any(), any(), any(), any(), any());
    }

    // 전날 밤 시작해 PAUSED 로 닫혔다가 오늘 밤 재개된 cycle row — startedAt 은 첫 밤 그대로다.
    private QueryGuardRun resumedCycle(String owner, String boot) {
        return QueryGuardRun.builder()
                .runId("run-1").stepName("cycle").startedAt(LocalDateTime.now().minusHours(25))
                .status(QueryGuardRunStatus.RUNNING).ownerInstance(owner).ownerBootId(boot).build();
    }

    @Test
    @DisplayName("같은 instance id 의 살아 있는 다른 boot 가 재개한 cycle 은 임계를 넘긴 startedAt 이어도 RUNNING 으로 남는다")
    void resumedCycleOfLiveSameIdProcessStaysRunning() {
        QueryGuardRun cycle = resumedCycle("inst-A", "boot-other");
        when(instanceIdProvider.get()).thenReturn("inst-A");
        when(instanceIdProvider.bootId()).thenReturn("boot-me");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(List.of(cycle));
        when(instanceRegistry.isLive("inst-A", "boot-other")).thenReturn(true);

        service.failOrphanedRunningRows(ONE_HOUR_MS);

        verify(repository, never()).closeIfUnchanged(same(cycle), any(), any(), any(), any());
    }

    @Test
    @DisplayName("내 옛 boot 가 죽었으면 임계를 넘긴 cycle 을 재개 가능한 PAUSED 로 닫는다")
    void cycleOfDeadPreviousBootIsPaused() {
        QueryGuardRun cycle = resumedCycle("inst-A", "boot-old");
        when(instanceIdProvider.get()).thenReturn("inst-A");
        when(instanceIdProvider.bootId()).thenReturn("boot-me");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(List.of(cycle));
        when(instanceRegistry.isLive("inst-A", "boot-old")).thenReturn(false);

        service.failOrphanedRunningRows(ONE_HOUR_MS);

        verify(repository).closeIfUnchanged(same(cycle), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.PAUSED), any(), any());
    }

    @Test
    @DisplayName("PAUSED 로 닫는 cycle 의 어린 RUNNING 단계 row 도 나이와 무관하게 FAILED 로 닫는다 — 남으면 다음 tick 이 재개하지 못한다")
    void failsYoungRunningStagesOfTheClosedCycle() {
        QueryGuardRun cycle = resumedCycle("inst-A", "boot-old");
        QueryGuardRun youngStage = QueryGuardRun.builder()
                .runId("run-1").stepName("revalidate").startedAt(LocalDateTime.now().minusMinutes(5))
                .status(QueryGuardRunStatus.RUNNING).ownerInstance("inst-A").ownerBootId("boot-old").build();
        QueryGuardRun otherOwnerStage = QueryGuardRun.builder()
                .runId("run-1").stepName("promote").startedAt(LocalDateTime.now().minusMinutes(5))
                .status(QueryGuardRunStatus.RUNNING).ownerInstance("inst-B").ownerBootId("boot-b").build();
        when(instanceIdProvider.get()).thenReturn("inst-A");
        when(instanceIdProvider.bootId()).thenReturn("boot-me");
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(List.of(cycle));
        when(repository.findByRunIdOrderByStartedAtAsc("run-1")).thenReturn(List.of(cycle, youngStage, otherOwnerStage));
        when(instanceRegistry.isLive("inst-A", "boot-old")).thenReturn(false);
        when(repository.closeIfUnchanged(same(cycle), any(), any(), any(), any())).thenReturn(1);

        service.failOrphanedRunningRows(ONE_HOUR_MS);

        verify(repository).closeIfUnchanged(same(youngStage), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.FAILED), any(), any());
        // 다른 인스턴스 소유 단계 row 는 건드리지 않는다
        verify(repository, never()).closeIfUnchanged(same(otherOwnerStage), any(), any(), any(), any());
    }
}
