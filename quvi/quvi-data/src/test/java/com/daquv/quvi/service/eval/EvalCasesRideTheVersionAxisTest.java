package com.daquv.quvi.service.eval;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.LineDiffType;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.dto.sl.SlDiffResult.LineDiff;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.SlReviewFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — Eval Case 는 Semantic Layer version 축에 산다. main 의 Eval Case 는 직접 고칠 수 없고, Branch 에서
 * 고친 것은 merge 로만 main 에 닿으며 그 변경이 diff 에 보인다. Branch 가 건드리지 않은 Eval Case 는 merge 가 main 의
 * 값을 그대로 둔다. merge 된 Branch 의 실행 결과는 새 main 의 같은 Eval Case 를 가리키고, Branch 에서 지운 Eval Case 는
 * merge 뒤 main 의 번호를 빈 칸 없이 당긴다. PR 이 고른 Eval Case 만 main 에 오르고, 항목 되돌리기는 그 Eval Case 를 main
 * 의 값으로 돌린다. 같은 Eval Case 를 양쪽이 다르게 고쳤으면 conflict 이고 rebase 에서 어느 쪽을 골라도 그 값이 선다.
 * 여러 줄 gold SQL 의 수정은 diff 에 줄 단위로 보인다.
 *
 * Rule: SL-I46, SV-I17, TI-C4, TI-C5, TI-I14, TI-I19, TI-I20, TI-I22
 */
class EvalCasesRideTheVersionAxisTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SlReviewService reviewService;

    private Long universeId;
    private LayerVersion main;

    /** main 에 q1·q2·q3 이 선 Universe — main 에 직접 쓸 수 없으므로 Branch 하나를 거쳐 merge 로 세운다. */
    private void seedMainWithThreeCases() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion seed = branch("seed");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, seed.getVersionId(),
                List.of(caseOf("q1", "SELECT 1"), caseOf("q2", "SELECT 2"), caseOf("q3", "SELECT 3"))));
        main = mergeService.merge("tester", seed.getVersionId());
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void writingOnTheActiveMainIsRefused() {
        seedMainWithThreeCases();

        assertThatThrownBy(() -> evalCrudService.addEvalCases(new AddEvalCasesRequest(
                universeId, main.getVersionId(), List.of(caseOf("q4", "SELECT 4")))))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getHttpStatus()).isEqualTo(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE.getHttpStatus()));
        assertThatThrownBy(() -> evalCrudService.addEvalCases(new AddEvalCasesRequest(
                universeId, null, List.of(caseOf("q4", "SELECT 4")))))
                .as("version 을 안 실은 쓰기는 active main 으로 풀려 거부된다")
                .isInstanceOf(BusinessException.class);
        EvalCase onMain = caseOn(main.getVersionId(), "q1");
        assertThatThrownBy(() -> evalCrudService.updateEvalCase(onMain.getId(), caseOf("q1", "SELECT 10")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> evalCrudService.deleteEvalCases(Set.of(onMain.getId())))
                .isInstanceOf(BusinessException.class);
        assertThat(goldOf(main.getVersionId())).containsEntry("q1", "SELECT 1");
    }

    @Test
    void aBranchEditReachesMainOnlyThroughMergeAndShowsInTheDiff() {
        seedMainWithThreeCases();
        LayerVersion fix = branch("fix");
        evalCrudService.updateEvalCase(caseOn(fix.getVersionId(), "q2").getId(), caseOf("q2", "SELECT 20"));

        assertThat(goldOf(main.getVersionId())).as("merge 전 main 은 그대로다").containsEntry("q2", "SELECT 2");
        List<DiffEntry> evalCaseEntries = versionService.diffVersions(main.getVersionId(), fix.getVersionId())
                .getEntries().stream().filter(e -> e.getCategory() == DiffCategory.EVAL_CASE).toList();
        assertThat(evalCaseEntries).singleElement().satisfies(e -> {
            assertThat(e.getStatus()).isEqualTo(DiffStatus.MODIFIED);
            assertThat(e.getName()).isEqualTo("q2");
            assertThat(e.getChanges()).extracting(FieldChange::getField).containsExactly("goldSql");
        });

        LayerVersion newMain = mergeService.merge("tester", fix.getVersionId());

        assertThat(goldOf(newMain.getVersionId()))
                .containsEntry("q1", "SELECT 1").containsEntry("q2", "SELECT 20").containsEntry("q3", "SELECT 3");
    }

    @Test
    void aBranchThatDidNotTouchCasesKeepsMainsLaterChangeOnMerge() {
        seedMainWithThreeCases();
        LayerVersion untouched = branch("untouched");
        LayerVersion other = branch("other");
        evalCrudService.updateEvalCase(caseOn(other.getVersionId(), "q3").getId(), caseOf("q3", "SELECT 30"));
        mergeService.merge("tester", other.getVersionId());

        LayerVersion newMain = mergeService.merge("tester", untouched.getVersionId());

        assertThat(goldOf(newMain.getVersionId()))
                .as("fork 시점 값으로 되돌아가지 않는다 — 이 Branch 는 Eval Case 를 고치지 않았다")
                .containsEntry("q3", "SELECT 30");
    }

    @Test
    void runResultsOfAMergedBranchPointAtTheNewMainsCases() {
        seedMainWithThreeCases();
        LayerVersion work = branch("work");
        EvalCase q1 = caseOn(work.getVersionId(), "q1");
        EvalCase q2 = caseOn(work.getVersionId(), "q2");
        Long runId = runOn(work.getVersionId(), Map.of(q1.getId(), true, q2.getId(), false));

        LayerVersion newMain = mergeService.merge("tester", work.getVersionId());

        Map<Integer, Boolean> byCase = evalRunResultRepository.findByRunIdOrderByIdAsc(runId).stream()
                .collect(Collectors.toMap(EvalRunResult::getEvalCaseId, EvalRunResult::getOverallPassed));
        assertThat(byCase).containsOnly(
                Map.entry(caseOn(newMain.getVersionId(), "q1").getId(), true),
                Map.entry(caseOn(newMain.getVersionId(), "q2").getId(), false));
        assertThat(evalRunRepository.findById(runId).orElseThrow().getVersionId())
                .as("run 은 돈 version 에 남는다").isEqualTo(work.getVersionId());
    }

    @Test
    void deletingACaseOnABranchRenumbersMainDenselyAfterMerge_andKeepsOtherResults() {
        seedMainWithThreeCases();
        LayerVersion work = branch("drop");
        EvalCase q1 = caseOn(work.getVersionId(), "q1");
        EvalCase q3 = caseOn(work.getVersionId(), "q3");
        Long runId = runOn(work.getVersionId(), Map.of(q1.getId(), true, q3.getId(), true));
        evalCrudService.deleteEvalCases(Set.of(q1.getId()));

        LayerVersion newMain = mergeService.merge("tester", work.getVersionId());

        List<EvalCaseItem> items = evalCrudService.getEvalCases(universeId, newMain.getVersionId()).get(0).getTests();
        assertThat(items).extracting(EvalCaseItem::getInputQuestion).containsExactlyInAnyOrder("q2", "q3");
        assertThat(items).extracting(EvalCaseItem::getDisplayNo).containsExactlyInAnyOrder(1, 2);
        Integer q3OnMain = caseOn(newMain.getVersionId(), "q3").getId();
        assertThat(evalRunResultRepository.findByRunIdOrderByIdAsc(runId))
                .extracting(EvalRunResult::getEvalCaseId)
                .as("지운 케이스의 결과는 포인터를 잃고, 남은 케이스의 결과는 새 main 의 행을 가리킨다")
                .containsExactlyInAnyOrder(null, q3OnMain);
    }

    @Test
    void severalDeletesAndAnAddInOneMergeLeaveMainDenseInOrder() {
        seedMainWithThreeCases();
        LayerVersion work = branch("dropmany");
        evalCrudService.deleteEvalCases(Set.of(caseOn(work.getVersionId(), "q1").getId()));
        evalCrudService.deleteEvalCases(Set.of(caseOn(work.getVersionId(), "q2").getId()));
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, work.getVersionId(),
                List.of(caseOf("q4", "SELECT 4"))));

        LayerVersion newMain = mergeService.merge("tester", work.getVersionId());

        List<EvalCaseItem> items = evalCrudService.getEvalCases(universeId, newMain.getVersionId()).get(0).getTests();
        assertThat(items).extracting(EvalCaseItem::getInputQuestion, EvalCaseItem::getDisplayNo)
                .containsExactlyInAnyOrder(tuple("q3", 1), tuple("q4", 2));
    }

    @Test
    void aPrSelectingOneCaseCarriesOnlyThatCase() {
        seedMainWithThreeCases();
        LayerVersion work = branch("pick");
        evalCrudService.updateEvalCase(caseOn(work.getVersionId(), "q1").getId(), caseOf("q1", "SELECT 10"));
        evalCrudService.updateEvalCase(caseOn(work.getVersionId(), "q2").getId(), caseOf("q2", "SELECT 20"));
        String chosen = caseKey(main.getVersionId(), work.getVersionId(), "q1");

        versionService.openPullRequest(work.getVersionId(), "PR", "d", List.of(chosen));
        assertThat(versionService.checkConflicts(work.getVersionId()).getBranchDiff().getEntries())
                .extracting(DiffEntry::getEntryKey).containsExactly(chosen);
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService,
                universeId, work.getVersionId());
        LayerVersion newMain = versionService.mergePullRequest("tester", work.getVersionId());

        assertThat(goldOf(newMain.getVersionId())).containsEntry("q1", "SELECT 10").containsEntry("q2", "SELECT 2");
    }

    @Test
    void discardingACaseEditRestoresMainsGold() {
        seedMainWithThreeCases();
        LayerVersion work = branch("undo");
        evalCrudService.updateEvalCase(caseOn(work.getVersionId(), "q2").getId(), caseOf("q2", "SELECT 99"));

        versionService.discardBranchChanges("tester", work.getVersionId(),
                List.of(caseKey(main.getVersionId(), work.getVersionId(), "q2")));

        assertThat(goldOf(work.getVersionId())).containsEntry("q2", "SELECT 2");
        assertThat(versionService.diffVersions(main.getVersionId(), work.getVersionId()).getEntries())
                .noneMatch(e -> e.getCategory() == DiffCategory.EVAL_CASE);
    }

    @Test
    void theSameGoldEditedOnBothSidesIsAConflictResolvedEitherWay() {
        seedMainWithThreeCases();
        LayerVersion takesMain = goldEditedOnBothSides("SELECT 30", "SELECT 31");
        String key = caseKey(versionService.getMainVersionForUniverse(universeId).getVersionId(),
                takesMain.getVersionId(), "q3");
        assertThat(versionService.checkConflicts(takesMain.getVersionId()).getConflicts()).singleElement()
                .satisfies(c -> assertThat(c.getConflictingFields()).containsExactly("goldSql"));
        rebase(takesMain, key, RebaseRequest.Choice.THEIRS);
        assertThat(goldOf(takesMain.getVersionId())).containsEntry("q3", "SELECT 30");

        LayerVersion keepsBranch = goldEditedOnBothSides("SELECT 40", "SELECT 41");
        rebase(keepsBranch, key, RebaseRequest.Choice.OURS);
        LayerVersion newMain = mergeService.merge("tester", keepsBranch.getVersionId());
        assertThat(goldOf(newMain.getVersionId())).containsEntry("q3", "SELECT 41");
    }

    @Test
    void aMultiLineGoldEditShowsALineDiff() {
        seedMainWithThreeCases();
        LayerVersion work = branch("lines");
        evalCrudService.updateEvalCase(caseOn(work.getVersionId(), "q1").getId(),
                caseOf("q1", "SELECT 1\nFROM dual\nWHERE 1 = 1"));

        FieldChange gold = versionService.diffVersions(main.getVersionId(), work.getVersionId()).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.EVAL_CASE)
                .findFirst().orElseThrow().getChanges().stream()
                .filter(c -> "goldSql".equals(c.getField())).findFirst().orElseThrow();

        assertThat(gold.getLineDiff())
                .extracting(LineDiff::getType, LineDiff::getText)
                .contains(tuple(LineDiffType.CONTEXT, "SELECT 1"),
                        tuple(LineDiffType.ADDED, "FROM dual"),
                        tuple(LineDiffType.ADDED, "WHERE 1 = 1"));
    }

    /** 같은 main 에서 갈라진 둘 중 하나가 q3 의 gold 를 고쳐 먼저 merge 되고, 남은 Branch 가 같은 칸을 다르게 고친다. */
    private LayerVersion goldEditedOnBothSides(String mainGold, String branchGold) {
        LayerVersion first = branch("a-" + mainGold);
        LayerVersion second = branch("b-" + branchGold);
        evalCrudService.updateEvalCase(caseOn(first.getVersionId(), "q3").getId(), caseOf("q3", mainGold));
        mergeService.merge("tester", first.getVersionId());
        evalCrudService.updateEvalCase(caseOn(second.getVersionId(), "q3").getId(), caseOf("q3", branchGold));
        return second;
    }

    private void rebase(LayerVersion branch, String entryKey, RebaseRequest.Choice choice) {
        RebaseRequest.Resolution resolution = new RebaseRequest.Resolution();
        resolution.setEntryKey(entryKey);
        resolution.setField("goldSql");
        resolution.setChoice(choice);
        assertThat(versionService.rebaseBranch("tester", branch.getVersionId(), List.of(resolution)).getStatus())
                .isEqualTo(RebaseResult.Status.APPLIED);
    }

    private String caseKey(Long from, Long to, String question) {
        return versionService.diffVersions(from, to).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.EVAL_CASE && question.equals(e.getName()))
                .findFirst().orElseThrow().getEntryKey();
    }

    // ── 준비물 ──

    private LayerVersion branch(String name) {
        return versionService.createBranchForUniverse(universeId, name, "b", "tester");
    }

    private static EvalCaseRequest caseOf(String question, String goldSql) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql(goldSql);
        return c;
    }

    private EvalCase caseOn(Long versionId, String question) {
        Integer id = evalCrudService.getEvalCases(universeId, versionId).get(0).getTests().stream()
                .filter(t -> question.equals(t.getInputQuestion()))
                .findFirst().orElseThrow().getId();
        return evalCaseRepository.findById(id).orElseThrow();
    }

    private Map<String, String> goldOf(Long versionId) {
        return evalCrudService.getEvalCases(universeId, versionId).get(0).getTests().stream()
                .collect(Collectors.toMap(EvalCaseItem::getInputQuestion, EvalCaseItem::getGoldSql));
    }

    private Long runOn(Long versionId, Map<Integer, Boolean> passedByCase) {
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .universeId(universeId).versionId(versionId).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(passedByCase.size()).passCount(0).failCount(0).build());
        passedByCase.forEach((caseId, passed) -> evalRunResultRepository.save(EvalRunResult.builder()
                .runId(run.getId()).evalCaseId(caseId).overallPassed(passed).build()));
        return run.getId();
    }
}
