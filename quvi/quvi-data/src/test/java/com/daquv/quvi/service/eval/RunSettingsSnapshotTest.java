package com.daquv.quvi.service.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalRunOriginDto;
import com.daquv.quvi.dto.eval.EvalRunSettingsDiffDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.migration.boot.StartupCorrections;
import com.daquv.quvi.migration.boot.EvalRunSettingsVersionColumnMigration;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.sl.SlVersionDataCopyService;
import com.daquv.quvi.service.sl.SlVersionDeletionService;
import com.daquv.quvi.service.sl.SlVersionDiffService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tooltuning.ResponseRule;
import com.daquv.quvi.service.tooltuning.ToolTuning;
import com.daquv.quvi.service.tooltuning.ToolTuningService;

/**
 * Purpose: invariant — Branch 는 제자리에서 고쳐져도, 두 run 사이에 바뀐 설정은 각 run 이 시작할 때의 Branch 복사본 둘의 diff
 * 로 보인다. 바뀐 것이 없으면 복사본을 새로 만들지 않고, main 의 run 은 복사하지 않고 그 version 을 가리키며, 복사본은 Branch
 * 목록에 서지 않고, 어떤 run 도 가리키지 않게 되면 정리된다. 설정이 남지 않은 run 이 끼면 "바뀐 것 없음" 이 아니라 기록이 없다고 답한다.
 * 기준을 주지 않으면 직전 완료 run 이 기준이고, 그런 run 이 없으면 "바뀐 것 없음" 이 아니라 기준이 없다고 답한다.
 *
 * <p>복사본이 목록에 서면 사람이 Branch 로 착각해 열거나 지운다 — 그리고 "바뀐 것 없음" 과 "기록 없음" 이 섞이면 diff 가 에러
 * 없이 틀린 안심을 준다.
 *
 * <p>run 이 어디서 돌았는지(Branch·분기한 commit)는 시작할 때 적어 둔다 — 분기점은 rebase 하면 바뀌고 Branch 는 지워질 수 있다.
 * 적어 둔 기록이 깨졌거나 모르는 종류면 기록 전 run 처럼 남은 행에서 읽고, 기록이 없다고 밝힌다.
 *
 * <p>복사본에서 fork 한 Branch 가 살아 있는 동안 그 복사본은 정리되지 않는다 — 지우면 그 Branch 는 기준을 잃어 merge·rebase 할 수 없다.
 * 업그레이드 전 run 의 가리킴이 run 행으로 옮겨지기 전에도 정리되지 않는다 — 그 run 들이 가리키는 복사본이 아무도 가리키지 않는 것처럼 보인다.
 *
 * <p>Tool Tuning 응답 규칙은 순서가 동작이라 diff 가 비어도 순서가 바뀐 Branch 는 복사본을 새로 만든다.
 *
 * Rule: CTX-I10, SV-I20, TI-I89
 */
class RunSettingsSnapshotTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private RunSettingsSnapshotService snapshotService;
    @Autowired private EvalRunComparisonService comparisonService;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunService evalRunService;
    @Autowired private SlVersionDataCopyService dataCopyService;
    @Autowired private SlVersionDiffService diffService;
    @Autowired private SlVersionDeletionService deletionService;
    @Autowired private RunOriginService originService;
    @Autowired private ToolTuningService toolTuningService;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private StartupCorrections startupCorrections;
    @Autowired private StartupCorrectionRepository startupCorrectionRepository;

    private Long universeId;
    private LayerVersion main;

    @Test
    void whatChangedBetweenTwoRunsOnOneBranchIsTheDiffOfTheirStartingStates() {
        seedMain();
        LayerVersion work = branch("work");
        Long runA = runOn(work);
        addCase(work, "q4");
        Long runB = runOn(work);

        EvalRunSettingsDiffDto dto = comparisonService.settingsDiff(runB, runA, null);

        assertThat(dto.getStatus()).isEqualTo(EvalRunSettingsDiffDto.Status.AVAILABLE);
        SlDiffResult.DiffEntry added = dto.getDiff().getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.EVAL_CASE).findFirst().orElseThrow();
        assertThat(added.getStatus().name()).isEqualTo("ADDED");
        assertThat(dto.getDiff().getSummary().getAdded()).isEqualTo(1);
        // 두 run 은 서로 다른 복사본을 가리키고, 복사본은 읽기 전용 version 이다
        Long from = dto.getFromVersionId();
        Long to = dto.getToVersionId();
        assertThat(from).isNotEqualTo(to);
        assertThat(versionRepository.findById(from).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.SNAPSHOT);
        assertThat(versionRepository.findById(to).orElseThrow().getSourceVersionId()).isEqualTo(work.getVersionId());
    }

    @Test
    void anUnchangedBranchReusesTheLatestCopy() {
        seedMain();
        LayerVersion work = branch("work");
        Long first = runOn(work);
        Long second = runOn(work);
        addCase(work, "q4");
        Long third = runOn(work);

        assertThat(snapshotService.settingsVersionOf(second)).isEqualTo(snapshotService.settingsVersionOf(first));
        assertThat(snapshotService.settingsVersionOf(third)).isNotEqualTo(snapshotService.settingsVersionOf(first));
        assertThat(versionRepository.findByUniverseIdAndStatus(universeId, LayerVersionStatus.SNAPSHOT)).hasSize(2);
        // 바뀐 것이 없는 두 run 의 diff 는 비어 있다 — 기록이 없어서 비어 있는 것과 다른 답이다
        EvalRunSettingsDiffDto same = comparisonService.settingsDiff(second, first, null);
        assertThat(same.getStatus()).isEqualTo(EvalRunSettingsDiffDto.Status.AVAILABLE);
        assertThat(same.getDiff().getEntries()).isEmpty();
    }

    @Test
    void reorderingToolTuningRulesOnTheBranchMakesANewCopy() {
        seedMain();
        LayerVersion work = branch("work");
        // Tool Tuning 은 그 Branch 에 켜진 tool 에만 저장된다 — 이 DB 에는 seed 가 없어 tool 을 직접 세운다.
        toolMainRepository.save(ToolMain.builder().versionId(work.getVersionId()).toolName("ExecuteSql").build());
        ResponseRule first = rule("r1", "first");
        ResponseRule second = rule("r2", "second");
        toolTuningService.replace(work.getVersionId(), new ToolTuning(Map.of(), List.of(first, second)));
        Long before = runOn(work);
        toolTuningService.replace(work.getVersionId(), new ToolTuning(Map.of(), List.of(second, first)));
        Long after = runOn(work);

        Long copyBefore = snapshotService.settingsVersionOf(before).orElseThrow();
        Long copyAfter = snapshotService.settingsVersionOf(after).orElseThrow();

        assertThat(copyAfter).isNotEqualTo(copyBefore);
        assertThat(toolTuningService.read(copyBefore).responses()).containsExactly(first, second);
        assertThat(toolTuningService.read(copyAfter).responses()).containsExactly(second, first);
    }

    @Test
    void aMainRunPointsAtItsOwnVersionWithoutCopying() {
        seedMain();

        Long run = runOn(main);

        assertThat(snapshotService.settingsVersionOf(run)).contains(main.getVersionId());
        assertThat(versionRepository.findByUniverseIdAndStatus(universeId, LayerVersionStatus.SNAPSHOT)).isEmpty();
    }

    @Test
    void aCopyIsNeverListedAsABranch() {
        seedMain();
        LayerVersion work = branch("work");
        runOn(work);

        List<LayerVersion> listed = versionService.listBranchesForUniverse(universeId, null).getBranches();

        assertThat(listed).extracting(LayerVersion::getBranchName).contains("work")
                .doesNotContain(RunSettingsSnapshotService.SNAPSHOT_BRANCH_NAME);
    }

    @Test
    void aCopyIsNotInTheVersionListEither() {
        seedMain();
        LayerVersion work = branch("work");
        runOn(work);

        List<LayerVersion> listed = versionService.listVersionsForUniverse(universeId);

        assertThat(listed).extracting(LayerVersion::getBranchName).contains("main", "work")
                .doesNotContain(RunSettingsSnapshotService.SNAPSHOT_BRANCH_NAME);
    }

    @Test
    void aCopyCannotBeListedByAskingForItsStatus() {
        seedMain();
        LayerVersion work = branch("work");
        runOn(work);

        assertThatThrownBy(() -> versionService.listBranchesForUniverse(universeId, "snapshot"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT));
    }

    @Test
    void aRunWithoutARecordIsReportedAsNoRecord_notAsNothingChanged() {
        seedMain();
        LayerVersion work = branch("work");
        Long recorded = runOn(work);
        Long bare = bareRun(work);

        assertThat(comparisonService.settingsDiff(bare, recorded, null).getStatus())
                .isEqualTo(EvalRunSettingsDiffDto.Status.NO_RECORD_RUN);
        assertThat(comparisonService.settingsDiff(recorded, bare, null).getStatus())
                .isEqualTo(EvalRunSettingsDiffDto.Status.NO_RECORD_BASE);
    }

    @Test
    void withoutAGivenBaseTheFirstRunHasNoBase_notNothingChanged() {
        seedMain();
        LayerVersion work = branch("work");
        Long first = runOn(work);

        EvalRunSettingsDiffDto dto = comparisonService.settingsDiff(first, null, null);

        assertThat(dto.getStatus()).isEqualTo(EvalRunSettingsDiffDto.Status.NO_BASE);
        assertThat(dto.getBaseRunId()).isNull();
        assertThat(dto.getDiff()).isNull();
    }

    @Test
    void withoutAGivenBaseTheBaseIsThePreviousCompletedRun() {
        seedMain();
        LayerVersion work = branch("work");
        Long first = runOn(work);
        addCase(work, "q4");
        Long second = runOn(work);

        EvalRunSettingsDiffDto dto = comparisonService.settingsDiff(second, null, null);

        assertThat(dto.getStatus()).isEqualTo(EvalRunSettingsDiffDto.Status.AVAILABLE);
        assertThat(dto.getBaseRunId()).isEqualTo(first);
        assertThat(dto.getFromVersionId()).isEqualTo(snapshotService.settingsVersionOf(first).orElseThrow());
        assertThat(dto.getDiff().getSummary().getAdded()).isEqualTo(1);
    }

    @Test
    void aCopyNoRunPointsAtAnymoreIsCollected_theOthersStay() {
        seedMain();
        LayerVersion work = branch("work");
        Long runA = runOn(work);
        addCase(work, "q4");
        Long runB = runOn(work);
        Long copyA = snapshotService.settingsVersionOf(runA).orElseThrow();
        Long copyB = snapshotService.settingsVersionOf(runB).orElseThrow();

        evalRunService.deleteRun(runA);
        snapshotService.collectGarbage(universeId, Duration.ZERO);

        assertThat(versionRepository.findById(copyA)).isEmpty();
        assertThat(versionRepository.findById(copyB)).isPresent();
    }

    @Test
    void aJustMadeCopyIsNotCollectedBeforeItsRunPointsAtIt() {
        seedMain();
        LayerVersion work = branch("work");
        Long run = runOn(work);
        Long copy = snapshotService.settingsVersionOf(run).orElseThrow();
        EvalRun unpointed = evalRunRepository.findById(run).orElseThrow();
        unpointed.setSettingsVersionId(null);
        evalRunRepository.saveAndFlush(unpointed);

        snapshotService.collectGarbage(universeId);   // 기본 여유 안이라 아직 건드리지 않는다

        assertThat(versionRepository.findById(copy)).isPresent();
    }

    @Test
    void noCopyIsCollectedBeforeTheOldPointersAreMovedToTheirColumn() {
        seedMain();
        LayerVersion work = branch("work");
        Long run = runOn(work);
        Long copy = snapshotService.settingsVersionOf(run).orElseThrow();
        evalRunService.deleteRun(run);
        startupCorrectionRepository.deleteById(EvalRunSettingsVersionColumnMigration.MARKER_ID);

        // 옮기기 전에는 옛 칸에만 가리킴이 있는 run 이 있을 수 있다 — 아무도 가리키지 않는 것처럼 보여도 지우지 않는다.
        snapshotService.collectGarbage(universeId, Duration.ZERO);

        assertThat(versionRepository.findById(copy)).isPresent();
    }

    @Test
    void aCopyALiveBranchForkedFromIsNotCollectedUntilThatBranchEnds() {
        seedMain();
        LayerVersion work = branch("work");
        Long run = runOn(work);
        Long copy = snapshotService.settingsVersionOf(run).orElseThrow();
        LayerVersion forked = versionService.createBranchForUniverse(universeId, "from-copy", "b", "tester", copy);
        evalRunService.deleteRun(run);

        snapshotService.collectGarbage(universeId, Duration.ZERO);

        assertThat(versionRepository.findById(copy)).isPresent();
        versionService.deleteVersion(forked.getVersionId());
        snapshotService.collectGarbage(universeId, Duration.ZERO);
        assertThat(versionRepository.findById(copy)).isEmpty();
    }

    @Test
    void whenSwitchedOffANewRunLeavesNoCopy() {
        seedMain();
        LayerVersion work = branch("work");
        RunSettingsSnapshotService off = new RunSettingsSnapshotService(versionRepository, evalRunRepository,
                dataCopyService, diffService, deletionService, originService, toolTuningService, startupCorrections, false);

        off.capture(bareRunEntity(work));

        assertThat(versionRepository.findByUniverseIdAndStatus(universeId, LayerVersionStatus.SNAPSHOT)).isEmpty();
    }


    // ── 어디서 돌았나 (TI-I89) ──

    @Test
    void aBranchRunRecordsTheBranchAndTheCommitItForkedFrom() {
        seedMain();
        LayerVersion work = branch("work");
        Long run = runOn(work);

        EvalRunOriginDto origin = comparisonService.settingsDiff(run, null, main.getVersionId()).getRunOrigin();

        assertThat(origin.getKind()).isEqualTo(EvalRunOriginDto.Kind.BRANCH);
        assertThat(origin.isRecorded()).isTrue();
        assertThat(origin.getBranchName()).isEqualTo("work");
        assertThat(origin.getBranchVersion()).isEqualTo(work.getVersion());
        assertThat(origin.getBaseVersionId()).isEqualTo(main.getVersionId());
        assertThat(origin.getBaseVersionNumber()).isEqualTo(main.getVersion());
        assertThat(origin.getBaseBranchName()).isEqualTo(LayerVersion.MAIN_BRANCH_NAME);
        assertThat(origin.getBranchState()).isEqualTo(EvalRunOriginDto.BranchState.OPEN);
    }

    @Test
    void aMainRunIsAMainCommit_andAVersionBaseIsDescribedTheSameWay() {
        seedMain();
        Long run = runOn(main);

        EvalRunSettingsDiffDto dto = comparisonService.settingsDiff(run, null, main.getVersionId());

        assertThat(dto.getRunOrigin().getKind()).isEqualTo(EvalRunOriginDto.Kind.MAIN_COMMIT);
        assertThat(dto.getRunOrigin().getBaseVersionNumber()).isEqualTo(main.getVersion());
        assertThat(dto.getBaseOrigin().getKind()).isEqualTo(EvalRunOriginDto.Kind.MAIN_COMMIT);
    }

    @Test
    void twoRunsOnOneBranchKeepTheirOwnForkPointAfterARebase() {
        seedMain();
        LayerVersion work = branch("work");
        Long before = runOn(work);
        // main 이 앞서가고 Branch 를 그 위로 옮긴다 — 분기점이 바뀐다
        LayerVersion other = branch("other");
        addCase(other, "q9");
        LayerVersion newMain = mergeService.merge("tester", other.getVersionId());
        versionService.rebaseBranch("tester", work.getVersionId(), null);
        Long after = runOn(versionRepository.findById(work.getVersionId()).orElseThrow());

        EvalRunSettingsDiffDto dto = comparisonService.settingsDiff(after, before, null);

        assertThat(dto.getBaseOrigin().getBaseVersionId()).isEqualTo(main.getVersionId());
        assertThat(dto.getRunOrigin().getBaseVersionId()).isEqualTo(newMain.getVersionId());
        assertThat(dto.getBaseOrigin().getBaseVersionId()).isNotEqualTo(dto.getRunOrigin().getBaseVersionId());
    }

    @Test
    void aMergedBranchSaysWhereItWentButKeepsWhereItWasForked() {
        seedMain();
        LayerVersion work = branch("work");
        addCase(work, "q4");
        Long run = runOn(work);
        LayerVersion merged = mergeService.merge("tester", work.getVersionId());

        EvalRunOriginDto origin = comparisonService.settingsDiff(run, null, main.getVersionId()).getRunOrigin();

        assertThat(origin.getBranchState()).isEqualTo(EvalRunOriginDto.BranchState.MERGED);
        assertThat(origin.getMergedIntoVersionId()).isEqualTo(merged.getVersionId());
        assertThat(origin.getMergedIntoVersionNumber()).isEqualTo(merged.getVersion());
        assertThat(origin.getBaseVersionId()).isEqualTo(main.getVersionId());
    }

    @Test
    void aDeletedBranchKeepsTheRecordedNameAndForkPoint() {
        seedMain();
        LayerVersion work = branch("work");
        Long run = runOn(work);
        versionRepository.deleteById(work.getVersionId());

        EvalRunOriginDto origin = comparisonService.settingsDiff(run, null, main.getVersionId()).getRunOrigin();

        assertThat(origin.getBranchState()).isEqualTo(EvalRunOriginDto.BranchState.DELETED);
        assertThat(origin.getBranchName()).isEqualTo("work");
        assertThat(origin.getBaseVersionId()).isEqualTo(main.getVersionId());
    }

    @Test
    void aRunFromBeforeTheRecordIsReadFromWhatRemains_andSaysItWasNotRecorded() {
        seedMain();
        LayerVersion work = branch("work");
        Long bare = bareRun(work);

        EvalRunOriginDto origin = comparisonService.settingsDiff(bare, null, main.getVersionId()).getRunOrigin();

        assertThat(origin.isRecorded()).isFalse();
        assertThat(origin.getKind()).isEqualTo(EvalRunOriginDto.Kind.BRANCH);
        assertThat(origin.getBranchName()).isEqualTo("work");
        assertThat(origin.getBaseVersionId()).isEqualTo(main.getVersionId());
    }

    @Test
    void aBranchWithAnOpenPrOrClosedIsReportedInThatState() {
        seedMain();
        LayerVersion proposed = branch("proposed");
        addCase(proposed, "q4");
        Long prRun = runOn(proposed);
        versionService.openPullRequest(proposed.getVersionId(), "PR", "desc", List.of("eval_case:q4"));
        LayerVersion dropped = branch("dropped");
        Long closedRun = runOn(dropped);
        versionService.closeBranch(dropped.getVersionId(), "tester");

        assertThat(comparisonService.settingsDiff(prRun, null, main.getVersionId()).getRunOrigin().getBranchState())
                .isEqualTo(EvalRunOriginDto.BranchState.PR_OPEN);
        assertThat(comparisonService.settingsDiff(closedRun, null, main.getVersionId()).getRunOrigin().getBranchState())
                .isEqualTo(EvalRunOriginDto.BranchState.CLOSED);
    }

    @Test
    void aKindThisVersionDoesNotKnowIsReadFromWhatRemains_andSaysItWasNotRecorded() {
        seedMain();
        LayerVersion work = branch("work");
        Long unknownKind = runOn(work);
        EvalRun run = evalRunRepository.findById(unknownKind).orElseThrow();
        run.setStartedOnKind("NO_SUCH_KIND");
        evalRunRepository.saveAndFlush(run);

        EvalRunOriginDto origin = comparisonService.settingsDiff(unknownKind, null, main.getVersionId()).getRunOrigin();

        assertThat(origin.isRecorded()).isFalse();
        assertThat(origin.getKind()).isEqualTo(EvalRunOriginDto.Kind.BRANCH);
        assertThat(origin.getBranchName()).isEqualTo("work");
        assertThat(origin.getBaseVersionId()).isEqualTo(main.getVersionId());
    }

    @Test
    void theOriginIsGivenEvenWhenTheRunKeptNoSettings() {
        seedMain();
        LayerVersion work = branch("work");
        Long bare = bareRun(work);
        Long recorded = runOn(work);

        EvalRunSettingsDiffDto dto = comparisonService.settingsDiff(bare, recorded, null);

        assertThat(dto.getStatus()).isEqualTo(EvalRunSettingsDiffDto.Status.NO_RECORD_RUN);
        assertThat(dto.getRunOrigin().getBranchName()).isEqualTo("work");
        assertThat(dto.getBaseOrigin().isRecorded()).isTrue();
    }

    // ── 준비물 ──

    private void seedMain() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion seed = branch("seed");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, seed.getVersionId(),
                List.of(caseOf("q1"), caseOf("q2"), caseOf("q3"))));
        main = mergeService.merge("tester", seed.getVersionId());
    }

    private LayerVersion branch(String name) {
        return versionService.createBranchForUniverse(universeId, name, "b", "tester");
    }

    private void addCase(LayerVersion version, String question) {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, version.getVersionId(),
                List.of(caseOf(question))));
    }

    private static ResponseRule rule(String id, String text) {
        return new ResponseRule(id, "ExecuteSql", "PRECONDITION_NOT_MET", null, ResponseRule.Mode.REPLACE, text);
    }

    private static EvalCaseRequest caseOf(String question) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql("SELECT 1");
        return c;
    }

    /** run 을 만들고 시작 때처럼 설정을 남긴다. */
    private Long runOn(LayerVersion version) {
        EvalRun run = bareRunEntity(version);
        snapshotService.capture(run);
        return run.getId();
    }

    private Long bareRun(LayerVersion version) {
        return bareRunEntity(version).getId();
    }

    private EvalRun bareRunEntity(LayerVersion version) {
        return evalRunRepository.save(EvalRun.builder()
                .universeId(universeId).versionId(version.getVersionId()).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(0).passCount(0).failCount(0).build());
    }
}
