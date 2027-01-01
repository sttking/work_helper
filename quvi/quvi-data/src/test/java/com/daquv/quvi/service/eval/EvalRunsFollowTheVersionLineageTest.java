package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — run 은 돈 version 에 남고, 그 version 에서 돌지 않은 것은 version 이 갈라져 나온 사슬을 거슬러
 * 찾는다. 갓 fork 한 Branch 의 첫 run 은 fork 한 main 의 마지막 run 과 견주고, merge 로 선 main 은 그 Branch 의 결과와
 * 그 너머 옛 main 의 결과를 함께 baseline 으로 본다 — merge 가 run 을 옮기지 않아도 결과가 끊기지 않는다. baseline 결과는
 * 그것이 돈 Branch 의 이름을 지닌다.
 *
 * Rule: TI-I22, TI-I25, TI-I26
 */
class EvalRunsFollowTheVersionLineageTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalRunService evalRunService;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;

    private Long universeId;
    private LayerVersion main;

    @Test
    void theFirstRunOnAFreshBranchComparesWithTheMainItForkedFrom() {
        seedMainWithThreeCases();
        Long mainRun = runOn(main.getVersionId(), Map.of("q1", false, "q2", true, "q3", true));
        LayerVersion work = branch("work");

        Long firstRun = runOn(work.getVersionId(), Map.of("q1", true));
        Long secondRun = runOn(work.getVersionId(), Map.of("q1", true));

        assertThat(evalRunService.findPreviousCompletedRunId(universeId, work.getVersionId(), firstRun))
                .isEqualTo(mainRun);
        assertThat(evalRunService.findPreviousCompletedRunId(universeId, work.getVersionId(), secondRun))
                .as("Branch 에 앞 run 이 생기면 그것이 직전이다").isEqualTo(firstRun);
    }

    @Test
    void thePreviousRunIsTheLastOneOnTheSameRunLevel_andARunWithNoLevelMatchesOnlyRunsWithNone() {
        seedMainWithThreeCases();
        LayerVersion work = branch("work");
        Long noLevel = runAt(work.getVersionId(), null);
        Long low = runAt(work.getVersionId(), "low");
        Long high = runAt(work.getVersionId(), "high");
        Long lowAgain = runAt(work.getVersionId(), "low");
        Long noLevelAgain = runAt(work.getVersionId(), null);

        assertThat(evalRunService.findPreviousCompletedRunId(universeId, work.getVersionId(), lowAgain))
                .as("그 사이 high run 이 있어도 같은 단계의 직전을 고른다").isEqualTo(low);
        assertThat(evalRunService.findPreviousCompletedRunId(universeId, work.getVersionId(), noLevelAgain))
                .as("단계 없이 돈 run 은 단계 없이 돈 run 과만 견준다").isEqualTo(noLevel);
        assertThat(evalRunService.findPreviousCompletedRunId(universeId, work.getVersionId(), high))
                .as("같은 단계의 앞 run 이 없으면 견줄 것이 없다").isNull();
    }

    @Test
    void aMergedMainSeesTheBranchResultsAndTheOldMainResultsBeyondIt() {
        seedMainWithThreeCases();
        runOn(main.getVersionId(), Map.of("q1", false, "q2", true, "q3", false));
        LayerVersion work = branch("work");
        Long branchRun = runOn(work.getVersionId(), Map.of("q1", true));

        LayerVersion newMain = mergeService.merge("tester", work.getVersionId());

        assertThat(evalRunRepository.findById(branchRun).orElseThrow().getVersionId()).isEqualTo(work.getVersionId());
        Map<String, EvalRunResultDto> onMain = byQuestion(newMain,
                evalRunService.getLatestResultsPerTestWithBaseline(universeId, null));
        assertThat(onMain.keySet()).containsExactlyInAnyOrder("q1", "q2", "q3");
        assertThat(onMain.get("q1").getOverallPassed()).as("가까운 Branch 의 결과가 옛 main 의 것을 이긴다").isTrue();
        assertThat(onMain.get("q3").getOverallPassed()).as("Branch 가 안 돌린 케이스는 옛 main 의 결과").isFalse();
        assertThat(onMain.values()).extracting(EvalRunResultDto::getOrigin)
                .as("새 main 에서 돈 run 이 없다").containsOnly("baseline");
        assertThat(onMain.get("q1").getOriginBranch()).as("결과를 낸 Branch 의 이름").isEqualTo(work.getBranchName());
        assertThat(onMain.get("q3").getOriginBranch()).isEqualTo(main.getBranchName());
        assertThat(onMain.values()).extracting(EvalRunResultDto::getRunStartedAt).doesNotContainNull();
        assertThat(evalRunService.latestOverallPassedByCase(universeId, newMain.getVersionId()))
                .containsEntry(caseId(newMain, "q1"), true)
                .containsEntry(caseId(newMain, "q3"), false);

        Long mainRun = runOn(newMain.getVersionId(), Map.of("q2", false));
        assertThat(evalRunService.findPreviousCompletedRunId(universeId, newMain.getVersionId(), mainRun))
                .isEqualTo(branchRun);
        assertThat(evalRunService.findPreviousCompletedRunId(universeId, null, mainRun))
                .as("version 미지정은 현재 main 이다").isEqualTo(branchRun);
    }

    // ── 준비물 ──

    private void seedMainWithThreeCases() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion seed = branch("seed");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, seed.getVersionId(),
                List.of(caseOf("q1", "SELECT 1"), caseOf("q2", "SELECT 2"), caseOf("q3", "SELECT 3"))));
        main = mergeService.merge("tester", seed.getVersionId());
    }

    private LayerVersion branch(String name) {
        return versionService.createBranchForUniverse(universeId, name, "b", "tester");
    }

    private static EvalCaseRequest caseOf(String question, String goldSql) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql(goldSql);
        return c;
    }

    private Integer caseId(LayerVersion version, String question) {
        return evalCrudService.getEvalCases(universeId, version.getVersionId()).get(0).getTests().stream()
                .filter(t -> question.equals(t.getInputQuestion()))
                .findFirst().orElseThrow().getId();
    }

    private Map<String, EvalRunResultDto> byQuestion(LayerVersion version, List<EvalRunResultDto> dtos) {
        Map<Integer, String> questionOf = evalCrudService.getEvalCases(universeId, version.getVersionId()).get(0)
                .getTests().stream().collect(Collectors.toMap(t -> t.getId(), t -> t.getInputQuestion()));
        return dtos.stream().collect(Collectors.toMap(d -> questionOf.get(d.getEvalCaseId()), d -> d));
    }

    private Long runOn(Long versionId, Map<String, Boolean> passedByQuestion) {
        LayerVersion version = versionService.findVersionById(versionId).orElseThrow();
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .universeId(universeId).versionId(versionId).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(passedByQuestion.size()).passCount(0).failCount(0).build());
        passedByQuestion.forEach((question, passed) -> evalRunResultRepository.save(EvalRunResult.builder()
                .runId(run.getId()).evalCaseId(caseId(version, question)).overallPassed(passed).build()));
        return run.getId();
    }

    private Long runAt(Long versionId, String effortPreset) {
        return evalRunRepository.save(EvalRun.builder()
                .universeId(universeId).versionId(versionId).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(0).passCount(0).failCount(0)
                .effortPreset(effortPreset).build()).getId();
    }
}
