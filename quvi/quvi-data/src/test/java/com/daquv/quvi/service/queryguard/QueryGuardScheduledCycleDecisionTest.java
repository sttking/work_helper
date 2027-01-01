package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.QueryGuardRunService.ScheduledAction;
import com.daquv.quvi.service.queryguard.QueryGuardRunService.ScheduledCycleDecision;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.entity.QueryGuardSchedulerLock;
import com.daquv.quvi.service.scheduler.LeaseService;

/**
 * Purpose: invariant — 단일 cycle 동시성 — 동시에 하나만 실행된다. decideScheduledCycle 이 sentinel 락 획득 후 running/paused/started-today 게이트로
 * START/RESUME/NONE 을 결정하는 계약을 잠근다. 락 직렬화 자체는 DB FOR
 * UPDATE 가 보장하므로 여기서는 락 안의 결정 로직만 검증한다.
 *
 * Rule: YJ-Q008
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardScheduledCycleDecisionTest {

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
    private LeaseService leaseService;

    @InjectMocks
    private QueryGuardRunService service;

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 25);

    private void lockPresent() {
        when(schedulerLockRepository.acquire())
                .thenReturn(Optional.of(QueryGuardSchedulerLock.builder().lockId(1L).build()));
    }

    @Test
    @DisplayName("sentinel 락 행이 없으면 IllegalStateException — 잘못 시드된 환경을 조용히 통과시키지 않는다")
    void throwsWhenLockRowMissing() {
        when(schedulerLockRepository.acquire()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.decideScheduledCycle(TODAY))
                .isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("PAUSED cycle 이 있으면 RESUME — 그 cycle 을 RUNNING 으로 되돌리고 새로 시작하지 않는다")
    void resumesPausedCycle() {
        lockPresent();
        QueryGuardRun cycle = QueryGuardRun.builder()
                .runId("run-1").stepName("cycle").startedAt(LocalDateTime.now())
                .status(QueryGuardRunStatus.PAUSED).build();
        when(repository.findFirstByStepNameAndStatusOrderByStartedAtDesc("cycle", QueryGuardRunStatus.PAUSED))
                .thenReturn(Optional.of(cycle));
        when(repository.findByRunIdOrderByStartedAtAsc("run-1")).thenReturn(List.of(cycle));
        when(instanceIdProvider.get()).thenReturn("inst-A");

        ScheduledCycleDecision d = service.decideScheduledCycle(TODAY);

        assertThat(d.action()).isEqualTo(ScheduledAction.RESUME);
        assertThat(d.runId()).isEqualTo("run-1");
        assertThat(cycle.getStatus()).isEqualTo(QueryGuardRunStatus.RUNNING);
        assertThat(cycle.getOwnerInstance()).isEqualTo("inst-A");
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("이미 RUNNING 이면 NONE — 새 cycle 을 만들지 않는다 (동시 1개)")
    void noneWhenAlreadyRunning() {
        lockPresent();
        when(repository.countByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(1L);

        ScheduledCycleDecision d = service.decideScheduledCycle(TODAY);

        assertThat(d.action()).isEqualTo(ScheduledAction.NONE);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("PAUSED cycle 이 있어도 다른 cycle 이 RUNNING 이면 NONE — 재개해서 두 cycle 을 겹치게 하지 않는다")
    void noneWhenPausedCycleCoexistsWithRunningCycle() {
        lockPresent();
        QueryGuardRun pausedCycle = QueryGuardRun.builder()
                .runId("run-paused").stepName("cycle").startedAt(LocalDateTime.now().minusHours(3))
                .status(QueryGuardRunStatus.PAUSED).build();
        lenient().when(repository.findFirstByStepNameAndStatusOrderByStartedAtDesc("cycle", QueryGuardRunStatus.PAUSED))
                .thenReturn(Optional.of(pausedCycle));
        lenient().when(repository.findByRunIdOrderByStartedAtAsc("run-paused")).thenReturn(List.of(pausedCycle));
        when(repository.countByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(1L);

        ScheduledCycleDecision d = service.decideScheduledCycle(TODAY);

        assertThat(d.action()).isEqualTo(ScheduledAction.NONE);
        assertThat(pausedCycle.getStatus()).isEqualTo(QueryGuardRunStatus.PAUSED);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("오늘 이미 cycle 이 시작됐으면 NONE — 창 안 매분 깨어나도 1번만")
    void noneWhenAlreadyStartedToday() {
        lockPresent();
        when(repository.findFirstByStepNameAndStatusOrderByStartedAtDesc("cycle", QueryGuardRunStatus.PAUSED))
                .thenReturn(Optional.empty());
        when(repository.countByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(0L);
        when(repository.existsByStepNameAndStartedAtGreaterThanEqualAndStartedAtLessThan(
                "cycle",
                QueryGuardRunService.startOfDayOnServerClock(TODAY, ZoneId.systemDefault()),
                QueryGuardRunService.startOfDayOnServerClock(TODAY.plusDays(1), ZoneId.systemDefault())))
                .thenReturn(true);

        ScheduledCycleDecision d = service.decideScheduledCycle(TODAY);

        assertThat(d.action()).isEqualTo(ScheduledAction.NONE);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("하루 1 cycle 가드의 KST 날짜 경계는 started_at 이 적히는 JVM 기본 존 시계로 옮겨 묻는다 — UTC JVM 이면 전날 15:00")
    void dayGuardBoundsFollowTheServerClock() {
        assertThat(QueryGuardRunService.startOfDayOnServerClock(TODAY, ZoneOffset.UTC))
                .isEqualTo(LocalDateTime.of(2026, 6, 24, 15, 0));
    }

    @Test
    @DisplayName("미실행 + 오늘 미시작이면 START — 창 안 늦은 tick 이어도 그 밤을 한 번 시작하고 RUNNING cycle row 를 owner 와 함께 만든다")
    void startsNewCycle() {
        lockPresent();
        when(repository.findFirstByStepNameAndStatusOrderByStartedAtDesc("cycle", QueryGuardRunStatus.PAUSED))
                .thenReturn(Optional.empty());
        when(repository.countByStatus(QueryGuardRunStatus.RUNNING)).thenReturn(0L);
        when(instanceIdProvider.get()).thenReturn("inst-A");

        ScheduledCycleDecision d = service.decideScheduledCycle(TODAY);

        assertThat(d.action()).isEqualTo(ScheduledAction.START);
        assertThat(d.runId()).isNotBlank();
        ArgumentCaptor<QueryGuardRun> saved = ArgumentCaptor.forClass(QueryGuardRun.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getStepName()).isEqualTo("cycle");
        assertThat(saved.getValue().getStatus()).isEqualTo(QueryGuardRunStatus.RUNNING);
        assertThat(saved.getValue().getOwnerInstance()).isEqualTo("inst-A");
        assertThat(saved.getValue().getRunId()).isEqualTo(d.runId());
    }
}
