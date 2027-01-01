package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalCaseToolLimit;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Purpose: invariant — version 축 이전의 Eval Case 는 이관 뒤 모든 version 에 하나씩 있다. 옛 행은 active main 의 사본이
 * 되어 id 를 지키고(그 id 를 든 결과·scope 가 그대로 맞는다), 다른 version 에는 같은 신원(case_key)의 사본이 본문째
 * 선다 — 지난 main 커밋과 닫힌 Branch 도 받고, 도구 상한도 함께 온다. 그 version 에 묶인 run 의 결과는 그 version 의
 * 사본을 가리키고, version 없는 run 과 main run 의 결과는 옛 id 를 그대로 가리킨다. 다시 돌려도 아무것도 바뀌지 않는다.
 */
class EvalCaseVersionAxisMigrationTest extends BaseUniverseIntegrationTest {

    private static final String TOOL = "ExecuteSql";
    private static final int TOOL_MAX = 3;

    @Autowired private EvalCaseVersionAxisMigration migration;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalCaseToolLimitRepository toolLimitRepository;
    @Autowired private EntityManager entityManager;

    @Test
    void theLegacyPoolSpreadsToEveryVersionAndBranchResultsFollowTheirCopy() {
        Long universeId = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "legacy-b", "b", "tester");
        EvalCase legacy = evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(universeId).displayNo(1).build());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(legacy.getId()), "goldSql", "SELECT 1");
        EvalRun branchRun = evalRunRepository.save(EvalRun.builder().universeId(universeId)
                .versionId(branch.getVersionId()).startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(1).passCount(1).failCount(0).build());
        EvalRunResult result = evalRunResultRepository.save(EvalRunResult.builder()
                .runId(branchRun.getId()).evalCaseId(legacy.getId()).overallPassed(true).build());

        migration.migrate(universeId);
        migration.migrate(universeId);

        EvalCase onMain = evalCaseRepository.findById(legacy.getId()).orElseThrow();
        assertThat(onMain.getVersionId()).isEqualTo(main.getVersionId());
        assertThat(onMain.getCaseKey()).isNotNull();
        EvalCase onBranch = evalCaseRepository.findByVersionIdAndCaseKey(branch.getVersionId(), onMain.getCaseKey())
                .orElseThrow();
        assertThat(onBranch.getId()).isNotEqualTo(onMain.getId());
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(onBranch.getId()), "goldSql"))
                .isEqualTo("SELECT 1");
        assertThat(evalRunResultRepository.findById(result.getId()).orElseThrow().getEvalCaseId())
                .isEqualTo(onBranch.getId());
        assertThat(evalCaseRepository.findByUniverseIdAndVersionIdIsNullOrderByIdAsc(universeId)).isEmpty();
        assertThat(evalCaseRepository.countByUniverseId(universeId)).isEqualTo(2);
    }

    @Test
    void pastMainCommitsAndClosedBranchesGetACopyWithToolLimits_andMainOrUnversionedResultsKeepTheLegacyId() {
        Long universeId = universeIdFor(2);
        Long pastMain = versionService.createVersionForUniverse(universeId, "v1").getVersionId();
        Long advance = versionService.createBranchForUniverse(universeId, "legacy-advance", "a", "tester")
                .getVersionId();
        Long main = mergeService.merge("tester", advance).getVersionId();
        Long closed = versionService.createBranchForUniverse(universeId, "legacy-closed", "c", "tester")
                .getVersionId();
        versionService.closeBranch(closed, "tester");
        EvalCase legacy = evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(universeId).displayNo(1).build());
        toolLimitRepository.saveAndFlush(EvalCaseToolLimit.builder()
                .evalCaseId(legacy.getId()).toolName(TOOL).maxCount(TOOL_MAX).build());
        EvalRunResult unversioned = resultOf(run(universeId, null), legacy.getId());
        EvalRunResult onMain = resultOf(run(universeId, main), legacy.getId());
        EvalRunResult onPastMain = resultOf(run(universeId, pastMain), legacy.getId());
        EvalRunResult onClosed = resultOf(run(universeId, closed), legacy.getId());
        // 이관은 tool limit 을 원본 행의 컬렉션에서 읽는다 — 저장소로 따로 넣은 행이 1차 캐시의 빈 컬렉션에 가리지 않게.
        entityManager.clear();

        migration.migrate(universeId);

        String caseKey = evalCaseRepository.findById(legacy.getId()).orElseThrow().getCaseKey();
        assertThat(evalCaseRepository.findById(legacy.getId()).orElseThrow().getVersionId()).isEqualTo(main);
        EvalCase pastCopy = evalCaseRepository.findByVersionIdAndCaseKey(pastMain, caseKey).orElseThrow();
        EvalCase closedCopy = evalCaseRepository.findByVersionIdAndCaseKey(closed, caseKey).orElseThrow();
        for (EvalCase copy : List.of(pastCopy, closedCopy)) {
            assertThat(toolLimitRepository.findByEvalCaseId(copy.getId()))
                    .extracting(EvalCaseToolLimit::getToolName, EvalCaseToolLimit::getMaxCount)
                    .containsExactly(tuple(TOOL, TOOL_MAX));
        }
        assertThat(evalCaseIdOf(unversioned)).isEqualTo(legacy.getId());
        assertThat(evalCaseIdOf(onMain)).isEqualTo(legacy.getId());
        assertThat(evalCaseIdOf(onPastMain)).isEqualTo(pastCopy.getId());
        assertThat(evalCaseIdOf(onClosed)).isEqualTo(closedCopy.getId());
    }

    private EvalRun run(Long universeId, Long versionId) {
        return evalRunRepository.save(EvalRun.builder().universeId(universeId).versionId(versionId)
                .startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(1).passCount(1).failCount(0).build());
    }

    private EvalRunResult resultOf(EvalRun run, Integer evalCaseId) {
        return evalRunResultRepository.saveAndFlush(EvalRunResult.builder()
                .runId(run.getId()).evalCaseId(evalCaseId).overallPassed(true).build());
    }

    private Integer evalCaseIdOf(EvalRunResult result) {
        return evalRunResultRepository.findById(result.getId()).orElseThrow().getEvalCaseId();
    }
}
