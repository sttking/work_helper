package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 실행이 사라진 NL2SQL 계열 질의는 누가 그 대화를 다시 열지 않아도 점검이 {@code error} 로 끝내고,
 *          살아 있을 수 있는 질의(최근에 시작)·대기 중인 질의·이 실행기가 돌리지 않는 종류(콘솔 대화·보고서)는 건드리지 않는다.
 *
 * <p>Eval Run 의 질의가 되물음 대기로 대기 수명을 넘기면 점검이 {@code canceled} 로 끝낸다 — 답이 올 수 없는 turn 이 Trace 에
 * 응답 대기로 남지 않는다. 사람의 대기 질의는 그대로 둔다.
 *
 * <p>Eval Run 을 마감하는 조건부 문장도 여기서 본다 — 마지막 활동(저장한 결과의 turn 중 가장 늦은 시작, 없으면 run 의
 * 시작)이 기준보다 이르고 아직 RUNNING 인 run 만 닫는다. 그 문장을 부르는 쪽은 별도 transaction 이라 단위 test 가 맡는다.
 *
 * Rule: CV-I13, TI-I92, CV-C7
 */
class OrphanedRunSweeperTest extends BaseIntegrationTest {

    @Autowired
    private OrphanedRunSweeper sweeper;
    @Autowired
    private WorkflowRepository workflowRepository;
    @Autowired
    private EvalRunRepository evalRunRepository;
    @Autowired
    private EvalRunResultRepository evalRunResultRepository;

    @Test
    void activeQueryWhoseRunIsGoneEndsAsError() {
        String dead = turn("wf-orphan-dead", WorkflowType.NL2SQL, LocalDateTime.now().minusHours(2));

        sweeper.sweep();

        Workflow ended = workflowRepository.findByWorkflowId(dead).orElseThrow();
        assertThat(ended.getWorkflowStatus()).isEqualTo(WorkflowStatus.error);
        assertThat(ended.getWorkflowEnd()).isNotNull();
    }

    @Test
    void evalAndBotTestQueriesAreEndedToo() {
        String eval = turn("wf-orphan-eval", WorkflowType.EVAL, LocalDateTime.now().minusHours(2));
        String botTest = turn("wf-orphan-bot-test", WorkflowType.BOT_TEST, LocalDateTime.now().minusHours(2));

        sweeper.sweep();

        assertThat(statusOf(eval)).isEqualTo(WorkflowStatus.error);
        assertThat(statusOf(botTest)).isEqualTo(WorkflowStatus.error);
    }

    @Test
    void recentlyStartedQueryMayBeRunningOnAnotherInstanceSoItStaysActive() {
        String fresh = turn("wf-orphan-fresh", WorkflowType.NL2SQL, LocalDateTime.now().minusSeconds(30));

        sweeper.sweep();

        assertThat(statusOf(fresh)).isEqualTo(WorkflowStatus.active);
    }

    @Test
    void turnsThatAnotherRunnerRunsAreLeftAlone() {
        String bot = turn("wf-orphan-quvibot", WorkflowType.QUVI_BOT, LocalDateTime.now().minusHours(2));
        String report = turn("wf-orphan-report", WorkflowType.REPORT, LocalDateTime.now().minusHours(2));

        sweeper.sweep();

        assertThat(statusOf(bot)).isEqualTo(WorkflowStatus.active);
        assertThat(statusOf(report)).isEqualTo(WorkflowStatus.active);
    }

    @Test
    void waitingQueryIsNotAnOrphan() {
        String waiting = turn("wf-orphan-waiting", WorkflowType.NL2SQL, LocalDateTime.now().minusHours(2),
                WorkflowStatus.waiting);

        sweeper.sweep();

        assertThat(statusOf(waiting)).isEqualTo(WorkflowStatus.waiting);
    }

    @Test
    void evalRunTurnWaitingPastTheLifetimeEndsAsCanceled() {
        String eval = turn("wf-wait-eval", WorkflowType.EVAL, LocalDateTime.now().minusHours(2),
                WorkflowStatus.waiting);
        String botTest = turn("wf-wait-bot-test", WorkflowType.BOT_TEST, LocalDateTime.now().minusHours(2),
                WorkflowStatus.waiting);

        sweeper.sweep();

        Workflow ended = workflowRepository.findByWorkflowId(eval).orElseThrow();
        assertThat(ended.getWorkflowStatus()).isEqualTo(WorkflowStatus.canceled);
        assertThat(ended.getWorkflowEnd()).isNotNull();
        assertThat(statusOf(botTest)).isEqualTo(WorkflowStatus.canceled);
    }

    @Test
    void evalRunTurnStillWithinTheLifetimeKeepsWaitingForTheAnswer() {
        String fresh = turn("wf-wait-eval-fresh", WorkflowType.EVAL, LocalDateTime.now().minusSeconds(30),
                WorkflowStatus.waiting);

        sweeper.sweep();

        assertThat(statusOf(fresh)).isEqualTo(WorkflowStatus.waiting);
    }

    @Test
    void personsWaitingQueryIsLeftForTheNextUtterance() {
        String legacy = turn("wf-wait-untyped", null, LocalDateTime.now().minusHours(2), WorkflowStatus.waiting);
        String mcp = turn("wf-wait-mcp", WorkflowType.MCP, LocalDateTime.now().minusHours(2), WorkflowStatus.waiting);

        sweeper.sweep();

        assertThat(statusOf(legacy)).isEqualTo(WorkflowStatus.waiting);
        assertThat(statusOf(mcp)).isEqualTo(WorkflowStatus.waiting);
    }

    @Test
    void runWhoseLastResultTurnIsOldIsClosedAsError() {
        Long runId = run(LocalDateTime.now().minusHours(5), EvalRunStatus.RUNNING);
        result(runId, "wf-orphan-run-a", LocalDateTime.now().minusHours(5));
        result(runId, "wf-orphan-run-b", LocalDateTime.now().minusHours(4));
        // 다른 run 의 최근 결과는 이 run 의 활동이 아니다.
        result(run(LocalDateTime.now().minusHours(5), EvalRunStatus.RUNNING), "wf-orphan-run-other", LocalDateTime.now());

        assertThat(closeIfIdle(runId)).isEqualTo(1);

        EvalRun closed = evalRunRepository.findById(runId).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(EvalRunStatus.ERROR);
        assertThat(closed.getFinishedAt()).isNotNull();
    }

    @Test
    void oldRunThatSavedAResultRecentlyStaysRunning() {
        Long runId = run(LocalDateTime.now().minusHours(5), EvalRunStatus.RUNNING);
        result(runId, "wf-orphan-run-recent", LocalDateTime.now().minusMinutes(2));

        assertThat(closeIfIdle(runId)).isZero();
        assertThat(evalRunRepository.findById(runId).orElseThrow().getStatus()).isEqualTo(EvalRunStatus.RUNNING);
    }

    @Test
    void runThatJustStartedStaysRunning() {
        Long runId = run(LocalDateTime.now().minusMinutes(1), EvalRunStatus.RUNNING);

        assertThat(closeIfIdle(runId)).isZero();
        assertThat(evalRunRepository.findById(runId).orElseThrow().getStatus()).isEqualTo(EvalRunStatus.RUNNING);
    }

    @Test
    void runAlreadyClosedByItsOwnerIsNotOverwritten() {
        Long runId = run(LocalDateTime.now().minusHours(5), EvalRunStatus.COMPLETED);

        assertThat(closeIfIdle(runId)).isZero();
        assertThat(evalRunRepository.findById(runId).orElseThrow().getStatus()).isEqualTo(EvalRunStatus.COMPLETED);
    }

    private int closeIfIdle(Long runId) {
        return evalRunRepository.closeIfIdle(runId, EvalRunStatus.RUNNING, EvalRunStatus.ERROR, LocalDateTime.now(),
                LocalDateTime.now().minusMinutes(20));
    }

    private Long run(LocalDateTime startedAt, EvalRunStatus status) {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(startedAt)
                .universeId(1L)
                .totalCount(1)
                .passCount(0)
                .failCount(0)
                .status(status)
                .build()).getId();
    }

    private void result(Long runId, String workflowId, LocalDateTime turnStart) {
        turn(workflowId, WorkflowType.EVAL, turnStart, WorkflowStatus.completed);
        evalRunResultRepository.save(EvalRunResult.builder().runId(runId).workflowId(workflowId).build());
    }

    private String turn(String workflowId, String workflowType, LocalDateTime start) {
        return turn(workflowId, workflowType, start, WorkflowStatus.active);
    }

    private String turn(String workflowId, String workflowType, LocalDateTime start, WorkflowStatus status) {
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId)
                .userId("u-orphan")
                .workflowType(workflowType)
                .workflowStart(start)
                .workflowStatus(status)
                .build());
        return workflowId;
    }

    private WorkflowStatus statusOf(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).orElseThrow().getWorkflowStatus();
    }
}
