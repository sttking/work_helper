package com.daquv.quvi.service.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.dto.eval.EvalComparisonOptions;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.Verdict;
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
 * Purpose: invariant — an Eval Run opened on a Branch is recorded on that Branch's Version, hands out that Version's
 * Eval Cases, and judges every answer with that Version's Semantic Layer and settings, whatever main holds; a run opened
 * without a Branch is recorded on main. An answer that arrives after the run's Branch was deleted fails with the reason
 * and is never judged on main.
 *
 * Rule: TI-C20, TI-A32
 */
class AnEvalRunOnABranchIsJudgedOnThatBranchTest {

    private static final String OPENER = "u-1";
    private static final Long UNIVERSE = 3L;
    private static final Long MAIN = 7L;
    private static final Long BRANCH = 20L;
    private static final Long RUN = 40L;

    private final EvalRunService evalRunService = mock(EvalRunService.class);
    private final EvalRunRepository evalRunRepository = mock(EvalRunRepository.class);
    private final EvalCaseRepository evalCaseRepository = mock(EvalCaseRepository.class);
    private final TextStoreService textStore = mock(TextStoreService.class);
    private final SettingService settings = mock(SettingService.class);
    private final EvalComparisonService comparison = mock(EvalComparisonService.class);
    private final List<Long> recordedOn = new ArrayList<>();
    private final List<Long> judgedOn = new ArrayList<>();
    private AgentDrivenEvalRunService service;

    @BeforeEach
    void setUp() {
        EvalProfileService profiles = mock(EvalProfileService.class);
        service = new AgentDrivenEvalRunService(evalRunService, evalRunRepository, evalCaseRepository, textStore, profiles,
                settings, comparison, mock(RunSettingsSnapshotService.class), mock(SqlSourceRouter.class));
        when(evalRunService.runVersionOf(UNIVERSE, null)).thenReturn(MAIN);
        when(evalRunService.runVersionOf(UNIVERSE, BRANCH)).thenReturn(BRANCH);
        // main 에는 케이스가 하나, Branch 에는 그 위에 더한 케이스가 하나 더 있다.
        when(evalCaseRepository.findByVersionIdWithToolLimits(MAIN)).thenReturn(List.of(evalCase(101, 1, MAIN)));
        when(evalCaseRepository.findByVersionIdWithToolLimits(BRANCH))
                .thenReturn(List.of(evalCase(201, 1, BRANCH), evalCase(202, 2, BRANCH)));
        when(textStore.readBatch(eq(TextStoreEntityType.EVAL_CASE), any(), eq(EvalCrudService.FIELD_INPUT_QUESTION)))
                .thenAnswer(i -> {
                    Map<String, String> out = new HashMap<>();
                    for (String id : i.<List<String>>getArgument(1)) out.put(id, "question " + id);
                    return out;
                });
        when(textStore.readBatch(eq(TextStoreEntityType.EVAL_CASE), any(), eq(EvalCrudService.FIELD_FOLLOW_UP_TURNS)))
                .thenReturn(Map.of());
        when(settings.loadSetting(anyString(), anyLong())).thenAnswer(i -> Setting.builder().build());
        when(evalRunService.startRun(eq(OPENER), eq(UNIVERSE), any(), anyString(), anyInt(), any(), any()))
                .thenAnswer(i -> {
                    recordedOn.add(i.getArgument(2));
                    return EvalRun.builder().id(RUN).universeId(UNIVERSE).versionId(i.getArgument(2))
                            .triggeredBy(OPENER).status(EvalRunStatus.RUNNING).build();
                });
        when(comparison.compareSubmittedSql(any(), anyString(), any(), any(), any())).thenAnswer(i -> {
            judgedOn.add(i.<EvalComparisonOptions>getArgument(2).getVersionId());
            return EvalComparisonResult.builder().resultPassed(true).resultVerdict(Verdict.PASS).overallPassed(true)
                    .build();
        });
    }

    @Test
    void aRunOnABranchIsRecordedThere_andHandsOutThatBranchsCases() {
        AgentDrivenEvalRunService.Started onBranch = service.start(OPENER, UNIVERSE, BRANCH, "fix-sales", null,
                AgentDrivenEvalRunService.SplitFilter.ALL, null);
        AgentDrivenEvalRunService.Started onMain = service.start(OPENER, UNIVERSE, null, "main", null,
                AgentDrivenEvalRunService.SplitFilter.ALL, null);

        assertThat(onBranch.versionId()).isEqualTo(BRANCH);
        assertThat(onBranch.cases()).extracting(AgentDrivenEvalRunService.Case::question)
                .containsExactly("question 201", "question 202");
        assertThat(onMain.versionId()).isEqualTo(MAIN);
        assertThat(onMain.cases()).extracting(AgentDrivenEvalRunService.Case::question).containsExactly("question 101");
        assertThat(recordedOn).containsExactly(BRANCH, MAIN);
    }

    @Test
    void anAnswerToABranchRunIsJudgedOnThatBranch() {
        givenARunningBranchRun();
        when(evalCaseRepository.findByIdWithToolLimits(202)).thenReturn(Optional.of(evalCase(202, 2, BRANCH)));

        service.submit(OPENER, UNIVERSE, RUN, 2, "SELECT 1", null, null, null);

        assertThat(judgedOn).containsExactly(BRANCH);
    }

    // Branch 가 run 도중 닫혀도 run 의 Version 은 남아 그 Version 으로 판정한다(위 시험). 지워지면 그 Version 의 케이스도 함께 지워져,
    // 답은 판정 없이 사유를 단 Fail 로 남는다 — main 으로 옮겨 판정하지 않는다.
    @Test
    void anAnswerAfterTheRunsBranchWasDeletedFailsWithTheReason_andIsNotJudgedOnMain() {
        givenARunningBranchRun();
        when(evalCaseRepository.findByIdWithToolLimits(202)).thenReturn(Optional.empty());
        AtomicReference<EvalComparisonResult> saved = new AtomicReference<>();
        doAnswer(i -> {
            saved.set(i.getArgument(2));
            return null;
        }).when(evalRunService).updateResultById(any(), any(), any());

        service.submit(OPENER, UNIVERSE, RUN, 2, "SELECT 1", null, null, null);

        assertThat(judgedOn).isEmpty();
        assertThat(saved.get().getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(saved.get().getResultFailReason()).contains("was deleted after the run started");
    }

    private void givenARunningBranchRun() {
        EvalRun run = EvalRun.builder().id(RUN).universeId(UNIVERSE).versionId(BRANCH).triggeredBy(OPENER)
                .status(EvalRunStatus.RUNNING).build();
        when(evalRunRepository.findById(RUN)).thenReturn(Optional.of(run));
        when(evalRunService.readRunConditions(List.of(RUN))).thenReturn(Map.of(RUN,
                EvalRunConditionDto.builder().mode(EvalRunConditionDto.MODE_AGENT_DRIVEN).build()));
        when(textStore.read(TextStoreEntityType.EVAL_RUN, String.valueOf(RUN), AgentDrivenEvalRunService.FIELD_EVAL_CASES))
                .thenReturn("[{\"id\":202,\"no\":2,\"split\":\"TRAIN\"}]");
        when(evalRunService.claimAnswer(eq(RUN), any()))
                .thenReturn(new EvalRunService.AnswerClaim(EvalRunService.Claim.CLAIMED, 9L, 1));
    }

    private static EvalCase evalCase(int id, int no, Long versionId) {
        return EvalCase.builder().id(id).universeId(UNIVERSE).versionId(versionId).displayNo(no)
                .caseKey("case-" + id).build();
    }
}
