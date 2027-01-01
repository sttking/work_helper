package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 영속의 versionId 스코프 · workflow 핸들 영속 ·
 *          Branch 미실행 케이스의 baseline fallback.
 *
 * <p>케이스별 최신 결과 조회가 (1) version 을 격리하고(다른 version run 불침투), (2) evalCaseId 마다
 * MAX(id)=최신 결과를 고르며, (3) workflowId 를 그대로 실어줌을 executable 하게 잠근다. 이 격리가 깨지면 eval 페이지/getTestStatus 가
 * 다른 SL 상태의 결과를 현재 편집의 결과로 오인한다. baseline fallback 은 그 격리를 깨지
 * 않으면서(영속 무변경) Branch 에 없는 케이스만 base 결과로 채워 origin 으로 구분함을, version 이 빈
 * 옛 run 은 어느 version 조회에도 current 로 들어오지 않음을 잠근다.
 *
 * <p>NULL 은 조회 인자에서도 같은 뜻이다 — <b>version 미지정 조회는 전역 최신이 아니라 현재 main</b>
 * 이고, main 이 없는 Universe 면 NULL run 만 본다. 여기가 어긋나면 다른 Branch·다른 사용자의 run 이
 * 현재 version 의 상태로 표시된다.
 *
 * Rule: TI-I21, TI-I24, TI-I25
 */
class EvalRunResultVersionScopeTest extends BaseUniverseIntegrationTest {

    private static final Integer DB = 99001;
    private static final Long V_BRANCH = 97001L;
    private static final Long V_MAIN = 97002L;

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;
    @Autowired private LayerVersionRepository layerVersionRepository;

    @Test
    void latestPerTest_isVersionScoped_andPicksMaxId() {
        // given: branch — run1{test1 FAIL, test2 PASS}, run2{test1 PASS}; main — run3{test1 FAIL}
        Long run1 = newRun(V_BRANCH);
        saveResult(run1, 1, false, "wf-b1-t1");
        saveResult(run1, 2, true, "wf-b1-t2");
        Long run2 = newRun(V_BRANCH);
        saveResult(run2, 1, true, "wf-b2-t1");   // test1 의 더 최신 결과 (PASS)
        Long run3 = newRun(V_MAIN);
        saveResult(run3, 1, false, "wf-m3-t1");

        // then: branch 스코프 — test1=PASS(run2, MAX id), test2=PASS(run1). main 결과 불침투.
        Map<Integer, EvalRunResult> branchLatest = latest(V_BRANCH);
        assertThat(branchLatest.keySet()).containsExactlyInAnyOrder(1, 2);
        assertThat(at(branchLatest, 1).getOverallPassed()).isTrue();
        assertThat(at(branchLatest, 1).getWorkflowId()).isEqualTo("wf-b2-t1");   // I24
        assertThat(at(branchLatest, 2).getOverallPassed()).isTrue();

        // main 스코프 — test1=FAIL(run3) 만. test2 는 main 에서 미실행(unknown) → 결과 없음.
        Map<Integer, EvalRunResult> mainLatest = latest(V_MAIN);
        assertThat(mainLatest.keySet()).containsExactly(1);
        assertThat(at(mainLatest, 1).getOverallPassed()).isFalse();
        assertThat(at(mainLatest, 1).getWorkflowId()).isEqualTo("wf-m3-t1");
    }

    @Test
    void withBaseline_fillsMissingFromSource_currentWins_taggedOrigin() {
        // given: base(main) — test1 FAIL, test2 PASS; 거기서 fork 한 branch — test1 PASS(이 Branch 에서 실행)
        LayerVersion base = saveMainVersion();
        LayerVersion branch = saveBranchVersion(base.getVersionId());
        Long bRun = newRun(branch.getVersionId());
        saveResult(bRun, 1, true, "wf-b-t1");
        Long mRun = newRun(base.getVersionId());
        saveResult(mRun, 1, false, "wf-m-t1");
        saveResult(mRun, 2, true, "wf-m-t2");

        // when: Branch 기준 조회
        Map<Integer, EvalRunResultDto> got = byTestDto(evalRunService
                .getLatestResultsPerTestWithBaseline(universeIdFor(DB), branch.getVersionId()));

        // then: test1 = Branch 결과(current, PASS) — base 의 FAIL 을 덮어쓰지 않는다(current 우선)
        assertThat(got.keySet()).containsExactlyInAnyOrder(1, 2);
        assertThat(at(got, 1).getOrigin()).isEqualTo("current");
        assertThat(at(got, 1).getOverallPassed()).isTrue();
        assertThat(at(got, 1).getWorkflowId()).isEqualTo("wf-b-t1");
        // test2 = Branch 엔 없어 base 에서 채움(baseline, PASS)
        assertThat(at(got, 2).getOrigin()).isEqualTo("baseline");
        assertThat(at(got, 2).getOverallPassed()).isTrue();
        assertThat(at(got, 2).getWorkflowId()).isEqualTo("wf-m-t2");
    }

    @Test
    void withBaseline_noSource_noFallback_allCurrent() {
        // given: 어디서도 갈라져 나오지 않은 branch — test1 PASS; 무관한 version 에 test2
        LayerVersion branch = saveBranchVersion(null);
        Long bRun = newRun(branch.getVersionId());
        saveResult(bRun, 1, true, "wf-b-t1");
        Long mRun = newRun(V_MAIN);
        saveResult(mRun, 2, true, "wf-m-t2");

        // when: sourceVersionId 가 없다 → 거슬러 오를 곳이 없다
        Map<Integer, EvalRunResultDto> got = byTestDto(evalRunService
                .getLatestResultsPerTestWithBaseline(universeIdFor(DB), branch.getVersionId()));

        // then: Branch 결과만, 전부 current — 무관한 version 불침투
        assertThat(got.keySet()).containsExactly(1);
        assertThat(at(got, 1).getOrigin()).isEqualTo("current");
    }

    /**
     * version 이 빈 옛 run 은 어느 main 에서 돌았는지 모른다 — 현재 main 의 current 로 보이면 돈 적 없는 결과가
     * 된다. 기동 이관이 시작 시점의 main 에 붙이기 전까지는 어느 조회에도 섞이지 않는다.
     */
    @Test
    void latestWithBaseline_currentMain_excludesNullVersionRuns() {
        // given: 현재 main LayerVersion + version_id=NULL run(test1) + main run(test3) + Branch(V_BRANCH) run(test2)
        LayerVersion main = saveMainVersion();
        Long nullRun = newRun(null);                 // version_id = NULL
        saveResult(nullRun, 1, true, "wf-null-t1");
        Long mainRun = newRun(main.getVersionId());
        saveResult(mainRun, 3, true, "wf-main-t3");
        Long brRun = newRun(V_BRANCH);
        saveResult(brRun, 2, true, "wf-br-t2");

        // when/then: 현재 main 조회 → main 자신의 run 만(test3)
        Map<Integer, EvalRunResultDto> mainView = byTestDto(
                evalRunService.getLatestResultsPerTestWithBaseline(universeIdFor(DB), main.getVersionId()));
        assertThat(mainView).containsOnlyKeys(3);

        // Branch(non-main) 조회 → NULL 불포함(strict), test2 만
        Map<Integer, EvalRunResultDto> brView = byTestDto(
                evalRunService.getLatestResultsPerTestWithBaseline(universeIdFor(DB), V_BRANCH));
        assertThat(brView).containsOnlyKeys(2);
    }

    /**
     * version 미지정(null) 조회는 전역 최신이 아니라 <b>현재 main</b> 조회다 — 더 최신인 Branch run 이
     * 있어도 그 결과가 섞이지 않는다. (null 을 "모든 version 합집합" 으로 읽으면 다른 Branch·다른
     * 사용자의 run 이 현재 version 의 상태로 표시된다.)
     */
    @Test
    void latestWithBaseline_nullVersion_isCurrentMain_notGlobalLatest() {
        // given: main run(test1) 뒤에 더 최신인 Branch run(test1 덮어쓰기 시도 + Branch 전용 test2)
        LayerVersion main = saveMainVersion();
        Long mainRun = newRun(main.getVersionId());
        saveResult(mainRun, 1, false, "wf-main-t1");
        Long brRun = newRun(V_BRANCH);                  // 더 큰 id = 전역 최신이면 이쪽이 이긴다
        saveResult(brRun, 1, true, "wf-br-t1");
        saveResult(brRun, 2, true, "wf-br-t2");

        // when: versionId 없이 조회
        Map<Integer, EvalRunResultDto> nullView = byTestDto(
                evalRunService.getLatestResultsPerTestWithBaseline(universeIdFor(DB), null));

        // then: main 조회와 같다 — test1 은 main 결과(FAIL), Branch 전용 test2 는 안 보인다
        assertThat(nullView).containsOnlyKeys(1);
        assertThat(at(nullView, 1).getWorkflowId()).isEqualTo("wf-main-t1");
        assertThat(at(nullView, 1).getOverallPassed()).isFalse();
        // main 을 명시로 넘긴 조회와 같은 모집단
        assertThat(workflowIds(nullView)).isEqualTo(workflowIds(byTestDto(
                evalRunService.getLatestResultsPerTestWithBaseline(universeIdFor(DB), main.getVersionId()))));
    }

    /**
     * ACTIVE main 이 없는 Universe(SL 미생성)의 version 미지정 조회는 version_id=NULL run 만 본다 —
     * NULL 이 붙을 main 이 없다고 해서 다른 version 의 run 으로 되돌아가지 않는다.
     */
    @Test
    void latestWithBaseline_nullVersion_noMain_seesOnlyNullVersionRuns() {
        // given: main 없음. version_id=NULL run(test1) + Branch run(test2)
        Long nullRun = newRun(null);
        saveResult(nullRun, 1, true, "wf-null-t1");
        Long brRun = newRun(V_BRANCH);
        saveResult(brRun, 2, true, "wf-br-t2");

        // when/then: NULL run 만 — Branch 결과 불침투
        Map<Integer, EvalRunResultDto> nullView = byTestDto(
                evalRunService.getLatestResultsPerTestWithBaseline(universeIdFor(DB), null));
        assertThat(nullView).containsOnlyKeys(1);
        assertThat(at(nullView, 1).getWorkflowId()).isEqualTo("wf-null-t1");
    }

    private Map<Integer, String> workflowIds(Map<Integer, EvalRunResultDto> byEvalCaseId) {
        return byEvalCaseId.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().getWorkflowId()));
    }

    private LayerVersion saveMainVersion() {
        return layerVersionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(DB))
                .version(1).branchName(LayerVersion.MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.ACTIVE).createdBy("test").build());
    }

    private LayerVersion saveBranchVersion(Long sourceVersionId) {
        return layerVersionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(DB))
                .version(1).branchName("work").sourceVersionId(sourceVersionId)
                .status(LayerVersionStatus.ACTIVE).createdBy("test").build());
    }

    private Map<Integer, EvalRunResultDto> byTestDto(List<EvalRunResultDto> dtos) {
        return dtos.stream().collect(Collectors.toMap(EvalRunResultDto::getEvalCaseId, d -> d));
    }

    private Map<Integer, EvalRunResult> latest(Long versionId) {
        return evalRunResultRepository
                .findLatestPerTestByUniverseIdAndVersionId(universeIdFor(DB), versionId)
                .stream().collect(Collectors.toMap(EvalRunResult::getEvalCaseId, r -> r));
    }

    private Long newRun(Long versionId) {
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .universeId(universeIdFor(DB))
                .versionId(versionId)
                .label("test")
                .totalCount(0).passCount(0).failCount(0)
                .status(EvalRunStatus.COMPLETED)
                .build());
        return run.getId();
    }

    /** 키가 없으면 NPE 대신 "어떤 evalCaseId 가 있었는지" 를 남긴다 — 스코프 회귀는 그 목록이 곧 증상이다. */
    private static <V> V at(Map<Integer, V> byEvalCaseId, int evalCaseId) {
        V value = byEvalCaseId.get(evalCaseId);
        if (value == null) {
            throw new AssertionError("evalCaseId " + evalCaseId + " 결과가 없다 — 실제: " + byEvalCaseId.keySet());
        }
        return value;
    }

    private void saveResult(Long runId, Integer evalCaseId, boolean pass, String workflowId) {
        evalRunResultRepository.save(EvalRunResult.builder()
                .runId(runId)
                .evalCaseId(evalCaseId)
                .workflowId(workflowId)
                .overallPassed(pass)
                .build());
    }
}
