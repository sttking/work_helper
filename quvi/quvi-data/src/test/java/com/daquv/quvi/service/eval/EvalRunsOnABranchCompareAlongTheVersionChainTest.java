package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Eval Runs opened on a Branch stay on that Branch's Version, and the comparison with the previous
 * run walks the version chain as any run's does: the first run on a fresh Branch compares with the main run it forked
 * from, and the next run on the Branch with the Branch's own earlier run — so a change made on the Branch is measured
 * against the run just before it.
 *
 * Rule: TI-I26, TI-C20
 */
class EvalRunsOnABranchCompareAlongTheVersionChainTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OPENER = "tester";

    @Autowired private AgentDrivenEvalRunService agentDrivenEvalRunService;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalRunService evalRunService;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private EvalRunRepository evalRunRepository;

    @Test
    void aBranchsFirstRunComparesWithMain_andItsNextRunWithTheBranchsOwn() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion seed = versionService.createBranchForUniverse(universeId, "seed", "b", OPENER);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, seed.getVersionId(),
                List.of(caseOf("q1", "SELECT 1"), caseOf("q2", "SELECT 2"))));
        mergeService.merge(OPENER, seed.getVersionId());
        LayerVersion work = versionService.createBranchForUniverse(universeId, "work", "b", OPENER);

        Long mainRun = completed(agentDrivenEvalRunService.start(OPENER, universeId, null, "main", null,
                AgentDrivenEvalRunService.SplitFilter.ALL, null));
        AgentDrivenEvalRunService.Started first = agentDrivenEvalRunService.start(OPENER, universeId, work.getVersionId(), "work", null,
                AgentDrivenEvalRunService.SplitFilter.ALL, null);
        Long firstRun = completed(first);
        Long secondRun = completed(agentDrivenEvalRunService.start(OPENER, universeId, work.getVersionId(), "work", null,
                AgentDrivenEvalRunService.SplitFilter.ALL, null));

        assertThat(first.versionId()).isEqualTo(work.getVersionId());
        assertThat(evalRunRepository.findById(firstRun).orElseThrow().getVersionId()).isEqualTo(work.getVersionId());
        assertThat(evalRunService.findPreviousCompletedRunId(universeId, work.getVersionId(), firstRun))
                .isEqualTo(mainRun);
        assertThat(evalRunService.findPreviousCompletedRunId(universeId, work.getVersionId(), secondRun))
                .isEqualTo(firstRun);
    }

    // 답을 다 낸 것과 같은 끝 — 이 시험이 보는 것은 판정이 아니라 견줄 run 을 찾는 길이다.
    private Long completed(AgentDrivenEvalRunService.Started started) {
        EvalRun run = evalRunRepository.findById(started.runId()).orElseThrow();
        run.setStatus(EvalRunStatus.COMPLETED);
        evalRunRepository.saveAndFlush(run);
        return run.getId();
    }

    private static EvalCaseRequest caseOf(String question, String goldSql) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql(goldSql);
        return c;
    }
}
