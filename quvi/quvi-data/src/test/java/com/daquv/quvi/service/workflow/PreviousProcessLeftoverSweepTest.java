package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.instance.InstanceRegistry;
import com.daquv.quvi.service.workflow.WorkflowService;
import org.springframework.test.util.ReflectionTestUtils;
import com.daquv.quvi.service.eval.EvalRunService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 인스턴스 id 를 운영자가 정한 배포는 기동 때 "내가 owner 인데 이 process 가 뜨기 전에 시작한 active"
 *          질의를 대기 수명을 기다리지 않고 바로 끝내고, 다른 인스턴스의 행·owner 를 모르는 옛 행·이 process 가 뜬 뒤의 행은
 *          건드리지 않는다. id 를 안 정했으면(HOSTNAME·UUID 폴백) 같은 값의 살아 있는 process 를 끝낼 수 있어 바로 끝내지
 *          않는다. turn 을 시작하거나 대기 turn 을 재개로 가져온 인스턴스, run 을 시작한 인스턴스가 owner 로 적힌다.
 *
 * Rule: CV-I13, TI-I92
 */
class PreviousProcessLeftoverSweepTest extends BaseIntegrationTest {

    private static final String ME = "quvi-a";

    @Autowired
    private WorkflowRepository workflowRepository;
    @Autowired
    private WorkflowService workflowRegistry;
    @Autowired
    private EvalRunRepository evalRunRepository;
    @Autowired
    private EvalRunService evalRunService;
    @Autowired
    private WorkflowService workflowService;
    @Autowired
    private InstanceIdProvider contextInstanceId;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private InstanceRegistry instanceRegistry;

    @Test
    void ownersRecentActiveQueryIsEndedAtOnceButOthersAreNot() {
        String mine = turn("wf-left-mine", ME, LocalDateTime.now().minusSeconds(20));
        String otherInstance = turn("wf-left-other", "quvi-b", LocalDateTime.now().minusSeconds(20));
        String unknownOwner = turn("wf-left-null", null, LocalDateTime.now().minusSeconds(20));
        String afterBoot = turn("wf-left-after-boot", ME, LocalDateTime.now().plusMinutes(5));

        sweeperOf(new InstanceIdProvider(ME)).sweep(true);

        assertThat(statusOf(mine)).isEqualTo(WorkflowStatus.error);
        assertThat(statusOf(otherInstance)).isEqualTo(WorkflowStatus.active);
        assertThat(statusOf(unknownOwner)).isEqualTo(WorkflowStatus.active);
        assertThat(statusOf(afterBoot)).isEqualTo(WorkflowStatus.active);
    }

    @Test
    void withoutAConfiguredInstanceIdNothingIsEndedImmediately() {
        InstanceIdProvider fallback = new InstanceIdProvider("");
        String hostnameOwned = turn("wf-left-hostname", fallback.get(), LocalDateTime.now().minusSeconds(20));

        sweeperOf(fallback).sweep(true);

        assertThat(statusOf(hostnameOwned)).isEqualTo(WorkflowStatus.active);
    }

    @Test
    void periodicSweepNeverUsesTheOwnerShortcut() {
        String mine = turn("wf-left-periodic", ME, LocalDateTime.now().minusSeconds(20));

        sweeperOf(new InstanceIdProvider(ME)).sweep();

        assertThat(statusOf(mine)).isEqualTo(WorkflowStatus.active);
    }

    @Test
    void anotherInstancesOldActiveQueryIsStillEndedByTheTimeBasedCheck() {
        String old = turn("wf-left-old-other", "quvi-b", LocalDateTime.now().minusHours(2));

        sweeperOf(new InstanceIdProvider(ME)).sweep(true);

        assertThat(statusOf(old)).isEqualTo(WorkflowStatus.error);
    }

    @Test
    void aTurnStartedHereRecordsThisInstanceAsOwner() {
        workflowService.initializeWorkflow("wf-left-new", "u-left", "질문", WorkflowType.NL2SQL);

        assertThat(workflowRepository.findByWorkflowId("wf-left-new").orElseThrow().getOwnerInstance())
                .isEqualTo(contextInstanceId.get());
    }

    @Test
    void takingAWaitingTurnForResumeMovesItsOwnerToTheTakingInstance() {
        turn("wf-left-waiting", "quvi-b", LocalDateTime.now().minusMinutes(1), WorkflowStatus.waiting);

        assertThat(workflowService.claimWaitingForResume("wf-left-waiting")).isTrue();

        Workflow claimed = workflowRepository.findByWorkflowId("wf-left-waiting").orElseThrow();
        assertThat(claimed.getWorkflowStatus()).isEqualTo(WorkflowStatus.active);
        assertThat(claimed.getOwnerInstance()).isEqualTo(contextInstanceId.get());
    }

    @Test
    void aRunStartedHereRecordsThisInstanceAsOwner() {
        // startRun 은 자기 transaction 으로 커밋한다 — 이 test 의 rollback 이 거두지 못하므로 따로 지운다.
        Long runId = evalRunService.startRun("tester", 1L, 1L, "owner-check", 0, null, null).getId();
        try {
            assertThat(evalRunRepository.findById(runId).orElseThrow().getOwnerInstance())
                    .isEqualTo(contextInstanceId.get());
        } finally {
            TransactionTemplate own = new TransactionTemplate(transactionManager);
            own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            own.executeWithoutResult(status -> evalRunRepository.deleteById(runId));
        }
    }

    private OrphanedRunSweeper sweeperOf(InstanceIdProvider instanceId) {
        OrphanedRunSweeper sweeper = new OrphanedRunSweeper(workflowRepository, workflowRegistry, evalRunRepository,
                evalRunService, instanceId, instanceRegistry);
        ReflectionTestUtils.setField(sweeper, "waitingStateExpiryMs", 600_000L);
        return sweeper;
    }

    private String turn(String workflowId, String owner, LocalDateTime start) {
        return turn(workflowId, owner, start, WorkflowStatus.active);
    }

    private String turn(String workflowId, String owner, LocalDateTime start, WorkflowStatus status) {
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId)
                .userId("u-left")
                .workflowType(WorkflowType.NL2SQL)
                .workflowStart(start)
                .workflowStatus(status)
                .ownerInstance(owner)
                .build());
        return workflowId;
    }

    private WorkflowStatus statusOf(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).orElseThrow().getWorkflowStatus();
    }
}
