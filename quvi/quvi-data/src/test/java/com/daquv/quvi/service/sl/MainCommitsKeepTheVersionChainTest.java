package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.migration.boot.MainCommitSourceBackfillMigration;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.EvalRunService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-14: seed 재기동과 revert 가 만든 main 커밋이 출처를 비워, 그 전 main 에서 돈 test 결과가
 * 새 main 에서 baseline 으로도 보이지 않았다.
 *
 * <p>잠그는 주장: main 을 한 칸 전진시키거나 되돌려 생긴 새 main 에서 version 사슬을 따라가면 데이터를 물려준 main 에
 * 닿는다 — 전진은 직전 main, 되돌리기는 되돌린 대상 커밋이다. 이 규칙 전에 출처 없이 생긴 main 커밋도 기동이 같은
 * 자리에 잇는다.
 *
 * Rule: SV-I6, TI-I25
 */
class MainCommitsKeepTheVersionChainTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SlBranchService branchService;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalRunService evalRunService;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private MainCommitSourceBackfillMigration backfill;
    @Autowired private EntityManager entityManager;

    private Long universeId;

    @Test
    void aMainAdvancedBySeedStillSeesThePreviousMainResults() {
        LayerVersion main = seedMainWithTwoCases();
        runOn(main, Map.of("q1", false, "q2", true));

        LayerVersion advanced = branchService.advanceMain(universeId, "seed", "system");

        Map<String, EvalRunResultDto> onAdvanced = latestOn(advanced);
        assertThat(onAdvanced.keySet()).containsExactlyInAnyOrder("q1", "q2");
        assertThat(onAdvanced.values()).extracting(EvalRunResultDto::getOrigin).containsOnly("baseline");
    }

    @Test
    void aRevertCommitSeesTheResultsOfTheCommitItRestored() {
        LayerVersion restored = seedMainWithTwoCases();
        runOn(restored, Map.of("q1", false));
        LayerVersion later = mergeService.merge("tester",
                versionService.createBranchForUniverse(universeId, "later", "b", "tester").getVersionId());
        runOn(later, Map.of("q1", true));

        LayerVersion reverted = versionService.revertMain("tester", restored.getVersionId());

        Map<String, EvalRunResultDto> onReverted = latestOn(reverted);
        assertThat(onReverted.get("q1").getOverallPassed())
                .as("되돌린 커밋의 결과다 — 버려진 커밋의 결과가 아니다").isFalse();
        assertThat(onReverted.get("q1").getOrigin()).isEqualTo("baseline");
    }

    @Test
    void mainCommitsLeftWithoutASourceAreLinkedAtBoot() {
        LayerVersion restored = seedMainWithTwoCases();
        runOn(restored, Map.of("q1", false));
        LayerVersion advanced = branchService.advanceMain(universeId, "seed", "system");
        LayerVersion reverted = versionService.revertMain("tester", restored.getVersionId());
        LayerVersion latest = branchService.advanceMain(universeId, "seed", "system");
        forgetSources(advanced, reverted, latest);

        backfill.link(universeId, layerVersionRepository.findByBranchNameAndSourceVersionIdIsNull(MAIN_BRANCH_NAME)
                .stream().filter(v -> universeId.equals(v.getUniverseId())).toList());

        assertThat(sourceOf(advanced)).isEqualTo(restored.getVersionId());
        assertThat(sourceOf(reverted)).as("revert 는 대상 커밋에 잇는다").isEqualTo(restored.getVersionId());
        assertThat(sourceOf(latest)).isEqualTo(reverted.getVersionId());
        assertThat(latestOn(latest).get("q1").getOrigin()).isEqualTo("baseline");
    }

    // ── 준비물 ──

    /** 이 규칙 전의 main 커밋 모양 — 출처가 비어 있다. */
    private void forgetSources(LayerVersion... commits) {
        entityManager.flush();
        entityManager.createQuery("UPDATE LayerVersion v SET v.sourceVersionId = NULL WHERE v.versionId IN :ids")
                .setParameter("ids", Arrays.stream(commits).map(LayerVersion::getVersionId).toList())
                .executeUpdate();
        entityManager.clear();
    }

    private Long sourceOf(LayerVersion commit) {
        entityManager.clear();
        return layerVersionRepository.findById(commit.getVersionId()).orElseThrow().getSourceVersionId();
    }

    private LayerVersion seedMainWithTwoCases() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion seed = versionService.createBranchForUniverse(universeId, "seed", "b", "tester");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, seed.getVersionId(),
                List.of(caseOf("q1", "SELECT 1"), caseOf("q2", "SELECT 2"))));
        return mergeService.merge("tester", seed.getVersionId());
    }

    private static EvalCaseRequest caseOf(String question, String goldSql) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql(goldSql);
        return c;
    }

    private Map<Integer, String> questionsOf(LayerVersion version) {
        return evalCrudService.getEvalCases(universeId, version.getVersionId()).get(0).getTests().stream()
                .collect(Collectors.toMap(t -> t.getId(), t -> t.getInputQuestion()));
    }

    private Map<String, EvalRunResultDto> latestOn(LayerVersion version) {
        Map<Integer, String> questionOf = questionsOf(version);
        return evalRunService.getLatestResultsPerTestWithBaseline(universeId, version.getVersionId()).stream()
                .collect(Collectors.toMap(d -> questionOf.get(d.getEvalCaseId()), d -> d));
    }

    private void runOn(LayerVersion version, Map<String, Boolean> passedByQuestion) {
        Map<String, Integer> caseOf = questionsOf(version).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey));
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .universeId(universeId).versionId(version.getVersionId()).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(passedByQuestion.size()).passCount(0).failCount(0).build());
        passedByQuestion.forEach((question, passed) -> evalRunResultRepository.save(EvalRunResult.builder()
                .runId(run.getId()).evalCaseId(caseOf.get(question)).overallPassed(passed).build()));
    }
}
