package com.daquv.quvi.service.workflow;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.instance.InstanceRegistry;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.service.eval.EvalRunService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 실행이 사라진 RUNNING Eval Run 은 점검이 마감하고, 살아 있을 수 있는 run(살아 있는 다른 process 가
 *          owner)은 나이와 무관하게 건너뛴다. 나머지는 케이스 상한 두 배의 나이 기준과 함께 마감
 *          문장에 넘긴다(그 문장의 판정은 {@code OrphanedRunSweeperTest}). 인스턴스 id 를 운영자가 정한 배포는 기동 때 자기가
 *          owner 로 남긴 run 을 시간 기준 없이 바로 마감하고, 주기 점검과 id 를 안 정한 배포는 그 지름길을 쓰지 않는다. 마감은
 *          별도 transaction 이라 DB 를 쓰지 않고 어느 run 이 마감 대상이 됐는지만 본다.
 *
 * Rule: TI-I92
 */
class OrphanedEvalRunSweepTest {

    private static final long CASE_LIMIT_MS = 600_000L;

    private final EvalRunRepository runs = Mockito.mock(EvalRunRepository.class);
    private final WorkflowRepository workflows = Mockito.mock(WorkflowRepository.class);
    private final EvalRunService runService = Mockito.mock(EvalRunService.class);
    private final InstanceIdProvider instanceId = Mockito.mock(InstanceIdProvider.class);
    private final InstanceRegistry instances = Mockito.mock(InstanceRegistry.class);
    private final List<Long> ended = new ArrayList<>();
    private final List<LocalDateTime> idleBefore = new ArrayList<>();
    private final List<EvalRun> running = new ArrayList<>();
    private OrphanedRunSweeper sweeper;

    @BeforeEach
    void setUp() {
        doAnswer(inv -> ended.add(inv.getArgument(0))).when(runService).markError(anyLong());
        when(runService.markErrorIfIdle(anyLong(), any())).thenAnswer(inv -> {
            idleBefore.add(inv.getArgument(1));
            return ended.add(inv.getArgument(0));
        });
        when(runs.findByStatus(any())).thenReturn(running);
        // 이 process 의 boot id — 테스트가 만드는 행은 owner_boot_id 가 비어 있어 모두 앞 process 가 남긴 것이다.
        when(instanceId.bootId()).thenReturn("boot-now");
        sweeper = new OrphanedRunSweeper(workflows, Mockito.mock(WorkflowService.class), runs, runService,
                instanceId, instances);
        ReflectionTestUtils.setField(sweeper, "caseHardTimeoutMs", CASE_LIMIT_MS);
    }

    @Test
    void runNobodyRunsIsHandedToTheClosingStatementWithTwiceTheCaseLimit() {
        running.add(run(1L, LocalDateTime.now().minusHours(3)));
        LocalDateTime before = LocalDateTime.now();

        sweeper.sweep();

        assertThat(ended).containsExactly(1L);
        assertThat(idleBefore.get(0)).isBetween(before.minus(Duration.ofMillis(2 * CASE_LIMIT_MS)),
                LocalDateTime.now().minus(Duration.ofMillis(2 * CASE_LIMIT_MS)));
    }

    @Test
    void runAnotherLiveProcessOwnsIsLeftToItHoweverOld() {
        running.add(ownedBy(run(11L, LocalDateTime.now().minusHours(3)), "quvi-b", "boot-b"));
        when(instances.isLive("quvi-b", "boot-b")).thenReturn(true);

        sweeper.sweep();

        assertThat(ended).isEmpty();
    }

    @Test
    void runWhoseOwnerIsGoneIsEnded() {
        running.add(ownedBy(run(12L, LocalDateTime.now().minusHours(3)), "quvi-b", "boot-gone"));
        when(instances.isLive(eq("quvi-b"), eq("boot-gone"))).thenReturn(false);

        sweeper.sweep();

        assertThat(ended).containsExactly(12L);
    }

    @Test
    void runOwnedByThisProcessButNotRunningHereIsJudgedByAge() {
        when(instanceId.get()).thenReturn("quvi-a");
        running.add(ownedBy(run(13L, LocalDateTime.now().minusHours(3)), "quvi-a", "boot-now"));
        when(instances.isLive("quvi-a", "boot-now")).thenReturn(true);

        sweeper.sweep();

        assertThat(ended).containsExactly(13L);
    }

    @Test
    void runLeftByThisInstanceBeforeBootIsEndedAtOnceEvenWhenRecent() {
        explicitInstance("quvi-a");
        owned("quvi-a", run(6L, LocalDateTime.now().minusSeconds(30)));

        sweeper.sweep(true);

        assertThat(ended).containsExactly(6L);
    }

    @Test
    void runStartedAfterBootIsNotTreatedAsLeftover() {
        explicitInstance("quvi-a");
        owned("quvi-a", run(7L, LocalDateTime.now().plusMinutes(5)));

        sweeper.sweep(true);

        assertThat(ended).isEmpty();
    }

    @Test
    void withoutAConfiguredInstanceIdRecentRunsAreLeftAlone() {
        when(instanceId.isExplicit()).thenReturn(false);
        when(instanceId.get()).thenReturn("container-id");
        owned("container-id", run(9L, LocalDateTime.now().minusSeconds(30)));

        sweeper.sweep(true);

        assertThat(ended).isEmpty();
    }

    @Test
    void periodicSweepNeverUsesTheOwnerShortcut() {
        explicitInstance("quvi-a");
        owned("quvi-a", run(10L, LocalDateTime.now().minusSeconds(30)));

        sweeper.sweep();

        assertThat(ended).isEmpty();
    }

    private void explicitInstance(String id) {
        when(instanceId.isExplicit()).thenReturn(true);
        when(instanceId.get()).thenReturn(id);
    }

    private void owned(String owner, EvalRun... owned) {
        when(runs.findByOwnerInstanceAndStatus(owner, EvalRunStatus.RUNNING)).thenReturn(List.of(owned));
    }

    private static EvalRun ownedBy(EvalRun run, String instance, String boot) {
        run.setOwnerInstance(instance);
        run.setOwnerBootId(boot);
        return run;
    }

    private static EvalRun run(Long id, LocalDateTime startedAt) {
        return EvalRun.builder().id(id).startedAt(startedAt).status(EvalRunStatus.RUNNING).build();
    }
}
