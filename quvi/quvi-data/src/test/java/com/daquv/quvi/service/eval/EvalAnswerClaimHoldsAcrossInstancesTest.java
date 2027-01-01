package com.daquv.quvi.service.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SqlSourceRouter;

/**
 * Purpose: invariant — two instances that receive answers to the same case of an agent-driven run at the same moment
 * leave one answer: the claim goes through the run's row lock in the database, not through anything one process holds.
 * Each instance here is its own service object, and both submit at once on their own threads; one is refused. The run
 * completes once every case has its verdict, also when the answer claimed last is judged before an earlier one.
 *
 * <p>The claims commit in transactions of their own — the test-managed transaction is off and the rows are removed after.
 *
 * Rule: TI-I100
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class EvalAnswerClaimHoldsAcrossInstancesTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_905L;
    private static final Long VERSION = 990_906L;
    private static final String OPENER = "u-eval";
    private static final int CASES = 12;

    @Autowired private EvalRunService evalRunService;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;

    private final List<EvalCase> cases = new ArrayList<>();
    private Long runId;

    @BeforeEach
    void openRun() throws Exception {
        StringBuilder targets = new StringBuilder("[");
        for (int no = 1; no <= CASES; no++) {
            EvalCase t = evalCaseRepository.save(EvalCase.builder().universeId(UNIVERSE).versionId(VERSION)
                    .caseKey("eval-claim-" + no).displayNo(no).build());
            cases.add(t);
            targets.append(no == 1 ? "" : ",").append("{\"id\":").append(t.getId()).append(",\"no\":").append(no)
                    .append(",\"split\":\"").append(EvalSplit.TRAIN.name()).append("\"}");
        }
        EvalRun run = evalRunRepository.save(EvalRun.builder().startedAt(LocalDateTime.now()).triggeredBy(OPENER)
                .universeId(UNIVERSE).versionId(VERSION).totalCount(CASES).passCount(0).failCount(0)
                .status(EvalRunStatus.RUNNING).build());
        runId = run.getId();
        textStoreService.write(TextStoreEntityType.EVAL_RUN, String.valueOf(runId), AgentDrivenEvalRunService.FIELD_EVAL_CASES,
                targets.append("]").toString());
        textStoreService.write(TextStoreEntityType.EVAL_RUN, String.valueOf(runId), EvalRunService.FIELD_EVAL_SETTINGS,
                "{\"mode\":\"agentDriven\"}");
    }

    @AfterEach
    void removeRows() {
        if (runId != null) evalRunService.deleteRun(runId);
        evalCaseRepository.deleteAll(cases);
    }

    @Test
    void twoInstancesAnsweringTheSameCaseAtOnceLeaveOneAnswer() throws Exception {
        AgentDrivenEvalRunService first = instance();
        AgentDrivenEvalRunService second = instance();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int no = 1; no <= CASES; no++) {
                int evalCaseId = no;
                CyclicBarrier together = new CyclicBarrier(2);
                Future<Boolean> a = pool.submit(() -> submit(first, evalCaseId, together));
                Future<Boolean> b = pool.submit(() -> submit(second, evalCaseId, together));
                boolean aWon = a.get(30, TimeUnit.SECONDS);
                boolean bWon = b.get(30, TimeUnit.SECONDS);
                assertThat(aWon ^ bWon).as("case #%s: exactly one of the two answers is taken", evalCaseId).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }

        List<EvalRunResult> rows = evalRunResultRepository.findByRunIdOrderByIdAsc(runId);
        assertThat(rows).hasSize(CASES);
        assertThat(rows).extracting(EvalRunResult::getEvalCaseId).doesNotHaveDuplicates();
        assertThat(rows).allSatisfy(r -> assertThat(r.getOverallPassed()).isTrue());
        EvalRun run = evalRunRepository.findById(runId).orElseThrow();
        assertThat(run.getStatus()).isEqualTo(EvalRunStatus.COMPLETED);
        assertThat(run.getPassCount()).isEqualTo(CASES);
    }

    @Test
    void theRunCompletesWhenTheAnswerClaimedLastIsJudgedFirst() {
        for (int no = 3; no <= CASES; no++) {
            instance().submit(OPENER, UNIVERSE, runId, no, "SELECT 1", null, null, null);
        }
        AtomicReference<AgentDrivenEvalRunService.Submitted> claimedLast = new AtomicReference<>();
        // 1번을 채점하는 동안 2번이 맡겨지고 채점까지 끝난다.
        AgentDrivenEvalRunService.Submitted judgedLast = instance(() -> claimedLast.set(
                instance().submit(OPENER, UNIVERSE, runId, 2, "SELECT 1", null, null, null)))
                .submit(OPENER, UNIVERSE, runId, 1, "SELECT 1", null, null, null);

        assertThat(claimedLast.get().finished()).isFalse();
        assertThat(judgedLast.finished()).isTrue();
        assertThat(judgedLast.remaining()).isZero();
        EvalRun run = evalRunRepository.findById(runId).orElseThrow();
        assertThat(run.getStatus()).isEqualTo(EvalRunStatus.COMPLETED);
        assertThat(run.getPassCount()).isEqualTo(CASES);
    }

    @Test
    void anUndeclaredTimeIsStoredAsUnknown() {
        instance().submit(OPENER, UNIVERSE, runId, 1, "SELECT 1", null, null, null);
        instance().submit(OPENER, UNIVERSE, runId, 2, "SELECT 1", 5L, 6L, 700L);

        List<EvalRunResult> rows = evalRunResultRepository.findByRunIdOrderByIdAsc(runId);
        assertThat(rows.get(0).getTotalTimeMs()).isNull();
        assertThat(rows.get(0).getInputTokens()).isNull();
        assertThat(rows.get(1).getTotalTimeMs()).isEqualTo(700L);
        assertThat(rows.get(1).getInputTokens()).isEqualTo(5L);
    }

    private boolean submit(AgentDrivenEvalRunService instance, int evalCaseId, CyclicBarrier together) throws Exception {
        together.await(10, TimeUnit.SECONDS);
        try {
            instance.submit(OPENER, UNIVERSE, runId, evalCaseId, "SELECT 1", null, null, null);
            return true;
        } catch (AgentDrivenEvalRunService.Refused e) {
            return false;
        }
    }

    // 인스턴스 하나 — 그 인스턴스의 서비스 객체다. DB 를 지나는 것은 모두 진짜이고, 채점은 통과를 돌려줄 뿐이다.
    private AgentDrivenEvalRunService instance() {
        return instance(() -> { });
    }

    private AgentDrivenEvalRunService instance(Runnable whileJudging) {
        EvalProfileService profiles = mock(EvalProfileService.class);
        when(profiles.load(any())).thenReturn(Map.of());
        SettingService settings = mock(SettingService.class);
        when(settings.loadSetting(anyString(), anyLong())).thenReturn(Setting.builder().build());
        EvalComparisonService comparison = mock(EvalComparisonService.class);
        when(comparison.compareSubmittedSql(any(), anyString(), any(), any(), any())).thenAnswer(i -> {
            whileJudging.run();
            Long elapsed = i.getArgument(4);
            EvalComparisonResult r = EvalComparisonResult.builder().resultPassed(true).resultVerdict(Verdict.PASS)
                    .overallPassed(true).build();
            r.setExecutionTimeMs(elapsed == null ? 0L : elapsed);
            r.setExecutionTimeUnknown(elapsed == null);
            return r;
        });
        return new AgentDrivenEvalRunService(evalRunService, evalRunRepository, evalCaseRepository, textStoreService, profiles,
                settings, comparison, mock(RunSettingsSnapshotService.class), mock(SqlSourceRouter.class));
    }
}
