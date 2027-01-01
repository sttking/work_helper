package com.daquv.quvi.service.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SqlSourceRouter;

/**
 * Purpose: invariant — an agent-driven run takes one answer per case, only from the person who opened it and only
 * while it runs; a second answer to the same case is refused and saves nothing, and the run completes with the last
 * case's answer, and that close is where the Universe's Eval Run retention cleanup runs. A run the server drove takes no
 * answers. SQL that reads loads it does not define is refused before it uses up the case's one answer, and the same
 * answer written as one Federation SQL is taken. That one claim wins across instances is locked through the
 * database by EvalAnswerClaimHoldsAcrossInstancesTest.
 *
 * Rule: TI-I100, FED-I20
 */
class EvalRunTakesOneAnswerPerCaseTest {

    private static final String OPENER = "u-1";
    private static final Long UNIVERSE = 3L;
    private static final Long RUN = 40L;

    private final EvalRunService evalRunService = mock(EvalRunService.class);
    private final EvalRunRepository evalRunRepository = mock(EvalRunRepository.class);
    private final EvalCaseRepository evalCaseRepository = mock(EvalCaseRepository.class);
    private final TextStoreService textStore = mock(TextStoreService.class);
    private final EvalProfileService profiles = mock(EvalProfileService.class);
    private final SettingService settings = mock(SettingService.class);
    private final EvalComparisonService comparison = mock(EvalComparisonService.class);
    private final SqlSourceRouter sourceRouter = mock(SqlSourceRouter.class);
    private final Set<Integer> answered = new HashSet<>();
    private final AtomicReference<EvalRunStatus> finishedAs = new AtomicReference<>();
    private final AtomicReference<EvalComparisonResult> saved = new AtomicReference<>();
    private final Setting universeSetting = Setting.builder().evalRetentionDays(7).build();
    private EvalRun run;
    private AgentDrivenEvalRunService service;

    @BeforeEach
    void setUp() {
        service = new AgentDrivenEvalRunService(evalRunService, evalRunRepository, evalCaseRepository,
                textStore, profiles, settings, comparison, mock(RunSettingsSnapshotService.class), sourceRouter);
        run = EvalRun.builder().id(RUN).universeId(UNIVERSE).versionId(7L).triggeredBy(OPENER)
                .status(EvalRunStatus.RUNNING).build();
        when(evalRunRepository.findById(RUN)).thenAnswer(i -> Optional.of(run));
        when(evalRunService.readRunConditions(List.of(RUN))).thenAnswer(i -> Map.of(RUN,
                EvalRunConditionDto.builder().mode(EvalRunConditionDto.MODE_AGENT_DRIVEN).build()));
        when(textStore.read(TextStoreEntityType.EVAL_RUN, String.valueOf(RUN), AgentDrivenEvalRunService.FIELD_EVAL_CASES))
                .thenReturn("[{\"id\":101,\"no\":1,\"split\":\"TRAIN\"},{\"id\":102,\"no\":2,\"split\":\"HELD_OUT\"}]");
        when(evalCaseRepository.findByIdWithToolLimits(any())).thenAnswer(i -> Optional.of(
                EvalCase.builder().id(i.getArgument(0)).universeId(UNIVERSE).versionId(7L).displayNo(1).build()));
        when(profiles.load(UNIVERSE)).thenReturn(Map.of());
        when(settings.loadSetting(anyString(), anyLong())).thenReturn(Setting.builder().build());
        when(settings.loadSettingOfUniverse(UNIVERSE)).thenReturn(universeSetting);
        when(comparison.compareSubmittedSql(any(), anyString(), any(), any(), any())).thenAnswer(i ->
                EvalComparisonResult.builder().resultPassed(true).resultVerdict(Verdict.PASS).overallPassed(true)
                        .build());
        // 맡기의 잠금·한 행 규칙 자체는 DB 를 지나는 EvalAnswerClaimHoldsAcrossInstancesTest 가 잠근다 — 여기서는 그 결과를 따른다.
        when(evalRunService.claimAnswer(eq(RUN), any())).thenAnswer(i -> {
            if (run.getStatus() != EvalRunStatus.RUNNING) {
                return new EvalRunService.AnswerClaim(EvalRunService.Claim.NOT_RUNNING, null, 0);
            }
            if (!answered.add(i.getArgument(1))) {
                return new EvalRunService.AnswerClaim(EvalRunService.Claim.ALREADY_ANSWERED, null, answered.size());
            }
            return new EvalRunService.AnswerClaim(EvalRunService.Claim.CLAIMED, (long) answered.size(),
                    answered.size());
        });
        doAnswer(i -> {
            saved.set(i.getArgument(2));
            return null;
        }).when(evalRunService).updateResultById(any(), any(), any());
        when(evalRunService.finishWhenEveryAnswerIsJudged(eq(RUN), anyInt())).thenAnswer(i -> {
            if (answered.size() < (Integer) i.getArgument(1)) return false;
            finishedAs.set(EvalRunStatus.COMPLETED);
            return true;
        });
    }

    @Test
    void theLastCasesAnswerCompletesTheRun() {
        AgentDrivenEvalRunService.Submitted first = service.submit(OPENER, UNIVERSE, RUN, 1, "SELECT 1", null, null, null);

        assertThat(first.remaining()).isEqualTo(1);
        assertThat(first.finished()).isFalse();
        assertThat(first.split()).isEqualTo(EvalSplit.TRAIN);
        assertThat(finishedAs.get()).isNull();

        AgentDrivenEvalRunService.Submitted last = service.submit(OPENER, UNIVERSE, RUN, 2, "SELECT 1", 10L, 20L, 300L);

        assertThat(last.remaining()).isZero();
        assertThat(last.finished()).isTrue();
        assertThat(last.split()).isEqualTo(EvalSplit.HELD_OUT);
        assertThat(finishedAs.get()).isEqualTo(EvalRunStatus.COMPLETED);
    }

    @Test
    void aSecondAnswerToTheSameCaseIsRefusedAndSavesNothing() {
        service.submit(OPENER, UNIVERSE, RUN, 2, "SELECT 1", null, null, null);

        assertThatThrownBy(() -> service.submit(OPENER, UNIVERSE, RUN, 2, "SELECT 2", null, null, null))
                .isInstanceOf(AgentDrivenEvalRunService.Refused.class).hasMessageContaining("already has an answer");
        assertThat(answered).containsExactly(102);
    }

    @Test
    void anAssemblySqlAloneIsRefusedAndTheCaseStillTakesTheFederationSql() {
        String assembly = "SELECT s.branch_id, t.target FROM federation_sales s "
                + "JOIN federation_targets t ON s.branch_id = t.branch_id";

        assertThatThrownBy(() -> service.submit(OPENER, UNIVERSE, RUN, 1, assembly, null, null, null))
                .isInstanceOf(AgentDrivenEvalRunService.Refused.class)
                .hasMessageContaining("federation_sales").hasMessageContaining("federation_targets")
                .hasMessageContaining("CTE");
        assertThat(answered).isEmpty();

        String federationSql = "WITH federation_sales AS (SELECT branch_id FROM sales), "
                + "federation_targets AS (SELECT branch_id, target FROM targets) " + assembly;
        service.submit(OPENER, UNIVERSE, RUN, 1, federationSql, null, null, null);

        assertThat(answered).containsExactly(101);
    }

    @Test
    void aColumnOrASemanticTableNamedLikeALoadIsNotALoad() {
        when(sourceRouter.reservedNames(7L)).thenReturn(Set.of("Federation_Members"));

        service.submit(OPENER, UNIVERSE, RUN, 1, "SELECT federation_id AS federation_no FROM members", null, null, null);
        service.submit(OPENER, UNIVERSE, RUN, 2, "SELECT name FROM federation_members", null, null, null);

        assertThat(answered).containsExactlyInAnyOrder(101, 102);
    }

    @Test
    void anAnswerToACaseDeletedMeanwhileKeepsItsSql() {
        when(evalCaseRepository.findByIdWithToolLimits(101)).thenReturn(Optional.empty());

        service.submit(OPENER, UNIVERSE, RUN, 1, "SELECT 1", null, null, null);

        assertThat(saved.get().getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(saved.get().getPredSql()).isEqualTo("SELECT 1");
    }

    @Test
    void onlyThePersonWhoOpenedTheRunAnswers() {
        assertThatThrownBy(() -> service.submit("u-2", UNIVERSE, RUN, 1, "SELECT 1", null, null, null))
                .isInstanceOf(AgentDrivenEvalRunService.Refused.class).hasMessageContaining("Only the person");
        assertThat(answered).isEmpty();
    }

    @Test
    void aFinishedRunTakesNoAnswer() {
        run.setStatus(EvalRunStatus.ERROR);

        assertThatThrownBy(() -> service.submit(OPENER, UNIVERSE, RUN, 1, "SELECT 1", null, null, null))
                .isInstanceOf(AgentDrivenEvalRunService.Refused.class).hasMessageContaining("takes no more answers");
    }

    @Test
    void aCaseTheRunDidNotOpenWithIsRefused() {
        assertThatThrownBy(() -> service.submit(OPENER, UNIVERSE, RUN, 3, "SELECT 1", null, null, null))
                .isInstanceOf(AgentDrivenEvalRunService.Refused.class).hasMessageContaining("is not in run");
    }

    @Test
    void aRunTheServerDroveTakesNoAnswer() {
        when(evalRunService.readRunConditions(List.of(RUN))).thenReturn(Map.of(RUN,
                EvalRunConditionDto.builder().mode("continuous").build()));

        assertThatThrownBy(() -> service.submit(OPENER, UNIVERSE, RUN, 1, "SELECT 1", null, null, null))
                .isInstanceOf(AgentDrivenEvalRunService.Refused.class).hasMessageContaining("run by the server");
    }

    @Test
    void anotherUniversesRunIsRefused() {
        assertThatThrownBy(() -> service.submit(OPENER, 99L, RUN, 1, "SELECT 1", null, null, null))
                .isInstanceOf(AgentDrivenEvalRunService.Refused.class);
    }

    @Test
    void theDeclaredCostIsRecordedWithTheAnswer() {
        service.submit(OPENER, UNIVERSE, RUN, 1, "SELECT 1", 1_000L, 200L, 4_000L);

        assertThat(saved.get().getInputTokens()).isEqualTo(1_000L);
        assertThat(saved.get().getOutputTokens()).isEqualTo(200L);
    }

    @Test
    void closingTheRunCleansUpTheUniversesOldRunsAndAnAnswerBeforeTheCloseDoesNot() {
        service.submit(OPENER, UNIVERSE, RUN, 1, "SELECT 1", null, null, null);

        verify(evalRunService, never()).retentionCleanup(any(), any());

        service.submit(OPENER, UNIVERSE, RUN, 2, "SELECT 1", null, null, null);

        verify(evalRunService).retentionCleanup(universeSetting, UNIVERSE);
    }

    @Test
    void aFailedCleanupDoesNotUndoTheRecordedAnswer() {
        doAnswer(i -> {
            throw new IllegalStateException("cleanup down");
        }).when(evalRunService).retentionCleanup(any(), any());
        service.submit(OPENER, UNIVERSE, RUN, 1, "SELECT 1", null, null, null);

        AgentDrivenEvalRunService.Submitted last = service.submit(OPENER, UNIVERSE, RUN, 2, "SELECT 1", null, null, null);

        assertThat(last.finished()).isTrue();
        assertThat(finishedAs.get()).isEqualTo(EvalRunStatus.COMPLETED);
    }
}
