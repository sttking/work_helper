package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.migration.boot.EvalRunVersionAxisMigration;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-14: version 을 비운 채 남은 옛 run 의 결과가 merge 뒤 새 main 의 current 로 보였다 — 새
 * main 에서 돈 적 없는 결과다.
 *
 * <p>잠그는 주장: merge 로 선 main 은 자기 run 이 생기기 전까지 그 전 main 에서 돈 결과를 baseline 으로만 본다 — version
 * 을 비운 채 남은 옛 run 도 예외가 아니다. 기동이 그 run 을 시작 시점의 main 에 붙이고, 붙기 전에도 current 로 보이지
 * 않는다. 새 run 은 version 을 비우고 생기지 않는다 — 지정이 없으면 그때의 현재 main 이다.
 *
 * Rule: TI-I21
 */
class UnversionedRunsAreNotCurrentOnANewMainTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalRunService evalRunService;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private EvalRunVersionAxisMigration migration;
    @Autowired private PlatformTransactionManager transactionManager;

    /** 다른 테스트와 겹치지 않는 범위 — startRun 은 REQUIRES_NEW 라 그 main 도 커밋돼 있어야 보인다. */
    private static final Long COMMITTED_UNIVERSE = 970301L;

    private Long universeId;

    @Test
    void anOldUnversionedRunIsBaselineOnTheMainAMergeCreated() {
        LayerVersion main = seedMainWithTwoCases();
        unversionedRunOn(main, Map.of("q1", false, "q2", true));

        LayerVersion merged = mergeService.merge("tester",
                versionService.createBranchForUniverse(universeId, "work", "b", "tester").getVersionId());
        assertThat(latestOn(merged)).as("붙기 전에도 current 가 아니다").isEmpty();

        migration.migrate(universeId);

        Map<String, EvalRunResultDto> onMerged = latestOn(merged);
        assertThat(onMerged.keySet()).containsExactlyInAnyOrder("q1", "q2");
        assertThat(onMerged.values()).extracting(EvalRunResultDto::getOrigin)
                .as("새 main 에서 돈 run 이 없다").containsOnly("baseline");
        assertThat(evalRunRepository.findByUniverseId(universeId)).extracting(EvalRun::getVersionId)
                .as("시작 시점의 main 에 붙는다").containsExactly(main.getVersionId());
    }

    @Test
    void aRunStartedWithoutAVersionBelongsToTheCurrentMain() {
        TransactionTemplate committed = new TransactionTemplate(transactionManager);
        committed.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Long mainId = committed.execute(status -> layerVersionRepository.save(LayerVersion.builder()
                .universeId(COMMITTED_UNIVERSE).version(1).message("init").branchName(MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build()).getVersionId());
        try {
            EvalRun run = evalRunService.startRun("tester", COMMITTED_UNIVERSE, null, "label", 0, null, null);

            assertThat(run.getVersionId()).isEqualTo(mainId);
        } finally {
            committed.executeWithoutResult(status -> {
                evalRunRepository.deleteAll(evalRunRepository.findByUniverseId(COMMITTED_UNIVERSE));
                layerVersionRepository.deleteById(mainId);
            });
        }
    }

    // ── 준비물 ──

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

    /** 이 규칙 전의 run — version 을 비운 채 그때의 main 의 Eval Case 를 돌았다. */
    private void unversionedRunOn(LayerVersion version, Map<String, Boolean> passedByQuestion) {
        Map<String, Integer> caseOf = questionsOf(version).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey));
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .universeId(universeId).versionId(null).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(passedByQuestion.size()).passCount(0).failCount(0).build());
        passedByQuestion.forEach((question, passed) -> evalRunResultRepository.save(EvalRunResult.builder()
                .runId(run.getId()).evalCaseId(caseOf.get(question)).overallPassed(passed).build()));
    }
}
