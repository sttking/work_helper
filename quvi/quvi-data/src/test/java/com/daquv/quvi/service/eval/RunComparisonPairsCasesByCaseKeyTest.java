package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseHistoryEntryDto;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Change;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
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
 * Purpose: invariant — console 의 run 간 비교는 결과를 raw id 가 아니라 case_key 로 짝짓는다: fork 한 Branch 의 run 과 그
 * main 의 run 은 raw id 가 달라도 같은 Eval Case 끼리 짝지어지고, Grain 에서 Fail 로 간 case 는 나빠진 것이다. run 이력
 * 목록이 run 마다 붙이는 기준과 나빠짐·좋아짐 수는 그 run 을 비교할 때의 기준·짝과 같다. 그 목록은 run 마다 돈 Eval Case
 * 묶음(case_key 로 — raw id 가 달라도 같은 묶음)과 가리킨 설정 복사본을 실어, 다른 Eval Case 를 돌았거나 사이에 Branch 를
 * 고친 run 을 같은 조건으로 묶지 않게 한다. 밖의 agent 가 돈 run 에는 답한 client 도 실어, 다른 client·모델의 run 을 가른다. 이 run 에 없고 기준 쪽에만
 * 있는 case 는 무엇이 빠졌는지 알 수 있게 기준 쪽 번호와 사유를 싣는다. 같은
 * version 의 최근 다섯 run 안에서 판정이 두 번 이상 바뀐 case 만 뒤집힘이고, 한 번 바뀐 것은 아니다. 한 Eval Case 의 판정
 * 이력은 version 사슬을 따르고 형제 Branch 의 run 은 들이지 않는다. 비교 행의 질문은 결과에 남은 문구이고, 남지 않았으면 그
 * Eval Case 의 질문이다 — 비어 있지 않고, 채운 것이면 그렇다고 밝힌다. 행이 여는 Eval Case 는 지금 Branch 가 아니라 run 의
 * Version 의 것이고, merge 로 그 행이 사라졌으면 결과가 옮겨 간 새 main 의 행이다.
 *
 * Rule: TI-I82, TI-I83, TI-I84, TI-I102, TI-C11
 */
class RunComparisonPairsCasesByCaseKeyTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalRunComparisonService comparisonService;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;

    private Long universeId;
    private LayerVersion main;

    @Test
    void aBranchRunPairsWithTheMainRunItForkedFromByTheSameCase() {
        seedMainWithThreeCases();
        Long mainRun = runOn(main, Map.of("q1", Bucket.PASS, "q2", Bucket.GRAIN, "q3", Bucket.FAIL));
        LayerVersion work = branch("work");
        Long branchRun = runOn(work, Map.of("q1", Bucket.PASS, "q2", Bucket.FAIL, "q3", Bucket.PASS));

        EvalRunCaseComparisonDto cmp = comparisonService.compareCases(branchRun, null, null, main.getVersionId());

        assertThat(cmp.getBaseRunId()).as("기준을 고르지 않으면 fork 한 main 의 직전 run").isEqualTo(mainRun);
        Map<String, EvalRunCaseComparisonDto.Row> rows = byQuestion(work, cmp.getRows());
        assertThat(rows).hasSize(3);
        assertThat(rows.values()).allSatisfy(r -> {
            assertThat(r.getNow()).isNotNull();
            assertThat(r.getBefore()).as("raw id 가 달라도 짝이 있다").isNotNull();
            assertThat(r.getEvalCaseId()).isNotEqualTo(r.getViewEvalCaseId());
        });
        assertThat(rows.get("q2").getViewEvalCaseId()).isEqualTo(caseId(main, "q2"));
        assertThat(rows.get("q1").getChange()).isEqualTo(Change.SAME);
        assertThat(rows.get("q2").getChange()).as("Grain → Fail").isEqualTo(Change.WORSE);
        assertThat(rows.get("q3").getChange()).isEqualTo(Change.BETTER);

        EvalRunSummaryDto listed = comparisonService.runPage(universeId, work.getVersionId(), null, 0, 20)
                .getContent().get(0);
        assertThat(listed.getId()).isEqualTo(branchRun);
        assertThat(listed.getBaseRunId()).isEqualTo(mainRun);
        assertThat(listed.getWorseCount()).isEqualTo(1);
        assertThat(listed.getBetterCount()).isEqualTo(1);
    }

    @Test
    void everyRowOfTheRunListNamesTheBaseTheComparisonOfThatRunUses() {
        seedMainWithThreeCases();
        Long mainRun = runOn(main, Map.of("q1", Bucket.PASS, "q2", Bucket.PASS));
        LayerVersion work = branch("work");
        LayerVersion other = branch("other");
        Long firstOnWork = runOn(work, Map.of("q1", Bucket.FAIL, "q2", Bucket.PASS));
        Long onOther = runOn(other, Map.of("q1", Bucket.PASS, "q2", Bucket.FAIL));
        Long secondOnWork = runOn(work, Map.of("q1", Bucket.PASS, "q2", Bucket.FAIL));

        Map<Long, EvalRunSummaryDto> listed = comparisonService.runPage(universeId, null, null, 0, 20).getContent()
                .stream().collect(Collectors.toMap(EvalRunSummaryDto::getId, r -> r));

        assertThat(listed.keySet()).contains(mainRun, firstOnWork, onOther, secondOnWork);
        assertThat(listed.values()).allSatisfy(r -> assertThat(r.getBaseRunId())
                .as("run %d", r.getId())
                .isEqualTo(comparisonService.compareCases(r.getId(), null, null, null).getBaseRunId()));
        assertThat(listed.get(secondOnWork).getBaseRunId()).isEqualTo(firstOnWork);
        assertThat(listed.get(secondOnWork).getWorseCount()).isEqualTo(1);
        assertThat(listed.get(secondOnWork).getBetterCount()).isEqualTo(1);
        assertThat(listed.get(onOther).getBaseRunId()).isEqualTo(mainRun);
        assertThat(listed.get(onOther).getWorseCount()).isEqualTo(1);
        assertThat(listed.get(onOther).getBetterCount()).isZero();
    }

    @Test
    void theRunListTellsRunsOfOtherEvalCasesOrAnEditedBranchApart() {
        seedMainWithThreeCases();
        Long onMain = runOn(main, Map.of("q1", Bucket.PASS));
        LayerVersion work = branch("work");
        Long first = runOn(work, Map.of("q1", Bucket.PASS));
        Long afterEdit = runOn(work, Map.of("q1", Bucket.FAIL));
        Long otherCase = runOn(work, Map.of("q2", Bucket.FAIL));
        pointSettingsAt(first, 901L);
        pointSettingsAt(afterEdit, 902L);

        Map<Long, EvalRunSummaryDto> listed = comparisonService.runPage(universeId, null, null, 0, 20).getContent()
                .stream().collect(Collectors.toMap(EvalRunSummaryDto::getId, r -> r));

        String q1 = listed.get(first).getCaseSetDigest();
        assertThat(q1).isNotNull();
        assertThat(listed.get(afterEdit).getCaseSetDigest()).isEqualTo(q1);
        assertThat(listed.get(onMain).getCaseSetDigest()).as("fork 한 Branch 의 같은 Eval Case 는 raw id 가 달라도 같은 묶음")
                .isEqualTo(q1);
        assertThat(listed.get(otherCase).getCaseSetDigest()).as("건수가 같아도 다른 Eval Case").isNotEqualTo(q1);
        assertThat(listed.get(first).getSettingsVersionId()).isEqualTo(901L);
        assertThat(listed.get(afterEdit).getSettingsVersionId()).isEqualTo(902L);
        assertThat(listed.get(otherCase).getSettingsVersionId()).as("가리킴이 없는 run").isNull();
    }

    @Test
    void theRunListNamesWhoAnsweredEachRun() {
        seedMainWithThreeCases();
        Long byAgent = runOn(main, Map.of("q1", Bucket.PASS));
        Long byServer = runOn(main, Map.of("q1", Bucket.FAIL));
        recordConditions(byAgent, """
                {"mode":"agentDriven","client":{"name":"cli","version":"1.0","model":"model-a","effort":"high"}}""");
        recordConditions(byServer, """
                {"mode":"continuous","llmModelName":"m"}""");

        Map<Long, EvalRunSummaryDto> listed = comparisonService.runPage(universeId, null, null, 0, 20).getContent()
                .stream().collect(Collectors.toMap(EvalRunSummaryDto::getId, r -> r));

        assertThat(listed.get(byAgent).getMode()).isEqualTo(EvalRunConditionDto.MODE_AGENT_DRIVEN);
        assertThat(listed.get(byAgent).getClient())
                .isEqualTo(new EvalRunConditionDto.Client("cli", "1.0", "model-a", "high"));
        assertThat(listed.get(byServer).getMode()).isEqualTo("continuous");
        assertThat(listed.get(byServer).getClient()).isNull();
    }

    @Test
    void aCaseOnlyTheBaseRanCarriesTheBaseNumberAndTheBaseReason() {
        seedMainWithThreeCases();
        Long mainRun = runOn(main, Map.of("q1", Bucket.PASS, "q2", Bucket.FAIL, "q3", Bucket.FAIL));
        failReason(mainRun, caseId(main, "q2"), "q2 rows differ");
        failReason(mainRun, caseId(main, "q3"), "q3 rows differ");
        LayerVersion work = branch("work");
        Long branchRun = runOn(work, Map.of("q1", Bucket.PASS, "q2", Bucket.FAIL));

        EvalRunCaseComparisonDto cmp = comparisonService.compareCases(branchRun, mainRun, null, null);

        EvalRunCaseComparisonDto.Row gone = cmp.getRows().stream()
                .filter(r -> r.getChange() == Change.ONLY_BEFORE).findFirst().orElseThrow();
        assertThat(gone.getBaseDisplayNo())
                .isEqualTo(evalCaseRepository.findById(caseId(main, "q3")).orElseThrow().getDisplayNo());
        assertThat(gone.getBefore().getResultFailReason()).isEqualTo("q3 rows differ");
        EvalRunCaseComparisonDto.Row paired = byQuestion(work, cmp.getRows()).get("q2");
        assertThat(paired.getBefore().getResultFailReason()).as("짝이 있으면 사유는 이 run 쪽만").isNull();
    }

    @Test
    void aVerdictThatWentAndCameBackFlipsButASingleChangeDoesNot() {
        seedMainWithThreeCases();
        // 다른 version 의 run 은 창에 들지 않는다 — 들면 q2 도 Fail→Pass→Pass→Fail 로 뒤집힘이 된다.
        runOn(main, Map.of("q2", Bucket.FAIL));
        LayerVersion work = branch("work");
        runOn(work, Map.of("q1", Bucket.PASS, "q2", Bucket.PASS));
        runOn(work, Map.of("q1", Bucket.FAIL, "q2", Bucket.PASS));
        Long latest = runOn(work, Map.of("q1", Bucket.PASS, "q2", Bucket.FAIL));

        Map<String, EvalRunCaseComparisonDto.Row> rows =
                byQuestion(work, comparisonService.compareCases(latest, null, null, null).getRows());

        assertThat(rows.get("q1").getRecentBuckets()).containsExactly(Bucket.PASS, Bucket.FAIL, Bucket.PASS);
        assertThat(rows.get("q1").isFlips()).isTrue();
        assertThat(rows.get("q2").getRecentBuckets()).containsExactly(Bucket.PASS, Bucket.PASS, Bucket.FAIL);
        assertThat(rows.get("q2").isFlips()).isFalse();
        assertThat(rows.get("q2").getChange()).isEqualTo(Change.WORSE);
    }

    @Test
    void theScreenAndTheAgentJudgeAFlipOverTheSameFlipWindowOfRuns() {
        seedMainWithThreeCases();
        LayerVersion work = branch("work");
        // q1 은 창보다 한 run 넓게 보면 뒤집힘이고, q2 는 창보다 한 run 좁게 보면 뒤집힘이 아니다.
        List<Bucket> q1 = List.of(
                Bucket.FAIL, Bucket.PASS, Bucket.FAIL, Bucket.PASS, Bucket.PASS, Bucket.PASS, Bucket.PASS);
        List<Bucket> q2 = List.of(
                Bucket.PASS, Bucket.PASS, Bucket.PASS, Bucket.FAIL, Bucket.PASS, Bucket.PASS, Bucket.PASS);
        Long latest = null;
        for (int i = 0; i < q1.size(); i++) {
            latest = runOn(work, Map.of("q1", q1.get(i), "q2", q2.get(i)));
        }

        Map<String, EvalRunCaseComparisonDto.Row> rows =
                byQuestion(work, comparisonService.compareCases(latest, null, null, null).getRows());

        assertThat(rows.get("q1").getRecentBuckets()).hasSize(EvalRunComparisonService.FLIP_WINDOW);
        assertThat(rows.get("q1").isFlips()).isFalse();
        assertThat(rows.get("q2").isFlips()).isTrue();
        assertThat(comparisonService.flipsOf(caseId(work, "q1"))).isFalse();
        assertThat(comparisonService.flipsOf(caseId(work, "q2"))).isTrue();
    }

    @Test
    void aCaseHistoryFollowsTheVersionChainAndLeavesOutASiblingBranch() {
        seedMainWithThreeCases();
        Long mainRun = runOn(main, Map.of("q1", Bucket.PASS));
        LayerVersion mine = branch("mine");
        LayerVersion sibling = branch("sibling");
        Long mineRun = runOn(mine, Map.of("q1", Bucket.FAIL));
        Long siblingRun = runOn(sibling, Map.of("q1", Bucket.GRAIN));

        List<EvalCaseHistoryEntryDto> history = comparisonService.caseHistory(caseId(mine, "q1"), 12);

        assertThat(history).extracting(EvalCaseHistoryEntryDto::getRunId)
                .containsExactly(mainRun, mineRun)
                .doesNotContain(siblingRun);
        assertThat(history).extracting(EvalCaseHistoryEntryDto::getBucket).containsExactly(Bucket.PASS, Bucket.FAIL);
    }

    @Test
    void aRowShowsTheQuestionTheResultKeptAndElseTheQuestionOfItsCase() {
        seedMainWithThreeCases();
        Long run = runOn(main, Map.of("q1", Bucket.FAIL, "q2", Bucket.PASS));
        EvalRunResult kept = evalRunResultRepository.findByRunIdOrderByIdAsc(run).stream()
                .filter(r -> r.getEvalCaseId().equals(caseId(main, "q1"))).findFirst().orElseThrow();
        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(kept.getId()),
                EvalRunService.FIELD_INPUT_QUESTION, "q1 as asked then");

        Map<String, EvalRunCaseComparisonDto.Row> rows =
                byQuestion(main, comparisonService.compareCases(run, null, null, null).getRows());

        assertThat(rows.get("q1").getQuestion()).isEqualTo("q1 as asked then");
        assertThat(rows.get("q1").isQuestionFromCase()).isFalse();
        assertThat(rows.get("q2").getQuestion()).as("결과에 질문이 없으면 Eval Case 의 질문").isEqualTo("q2");
        assertThat(rows.get("q2").isQuestionFromCase()).as("Eval Case 의 질문으로 채웠다고 밝힌다").isTrue();
    }

    @Test
    void aRowOpensItsCaseOnTheRunsVersion_andAfterAMergeOnTheRowItsResultNowPointsAt() {
        seedMainWithThreeCases();
        LayerVersion work = branch("work");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, work.getVersionId(),
                List.of(caseOf("q4", "SELECT 4"))));
        Long run = runOn(work, Map.of("q1", Bucket.PASS, "q4", Bucket.FAIL));

        Map<String, EvalRunCaseComparisonDto.Row> before = byAsked(
                comparisonService.compareCases(run, null, null, main.getVersionId()).getRows());
        assertThat(before.get("q4").getViewEvalCaseId()).as("지금 Branch(main)에는 없는 Eval Case").isNull();
        assertThat(before.get("q4").getOpenVersionId()).as("그래도 run 의 Version 에서 열린다")
                .isEqualTo(work.getVersionId());
        assertThat(before.get("q4").getOpenDisplayNo()).isEqualTo(before.get("q4").getDisplayNo());
        assertThat(before.get("q1").getOpenVersionId()).isEqualTo(work.getVersionId());

        LayerVersion merged = mergeService.merge("tester", work.getVersionId());
        Map<String, EvalRunCaseComparisonDto.Row> after = byAsked(
                comparisonService.compareCases(run, null, null, null).getRows());
        assertThat(after.get("q4").getEvalCaseId()).as("Branch 의 Eval Case 행은 merge 로 지워졌다").isNull();
        assertThat(after.get("q4").getOpenVersionId()).as("결과가 옮겨 간 새 main 의 행").isEqualTo(merged.getVersionId());
        assertThat(after.get("q4").getOpenDisplayNo()).isEqualTo(displayNo(merged, "q4"));
        assertThat(after.get("q4").getOpenEvalCaseId()).as("heldOut 을 가리는 쪽이 이 id 로 찾는다").isNotNull()
                .isNotEqualTo(before.get("q4").getEvalCaseId());
        assertThat(before.get("q4").getOpenEvalCaseId()).isEqualTo(before.get("q4").getEvalCaseId());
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

    private Map<String, EvalRunCaseComparisonDto.Row> byQuestion(LayerVersion version,
                                                                 List<EvalRunCaseComparisonDto.Row> rows) {
        Map<Integer, String> questionOf = evalCrudService.getEvalCases(universeId, version.getVersionId()).get(0)
                .getTests().stream().collect(Collectors.toMap(t -> t.getId(), t -> t.getInputQuestion()));
        return rows.stream().collect(Collectors.toMap(r -> questionOf.get(r.getEvalCaseId()), r -> r));
    }

    private Integer displayNo(LayerVersion version, String question) {
        return evalCrudService.getEvalCases(universeId, version.getVersionId()).get(0).getTests().stream()
                .filter(t -> question.equals(t.getInputQuestion()))
                .findFirst().orElseThrow().getDisplayNo();
    }

    private static Map<String, EvalRunCaseComparisonDto.Row> byAsked(List<EvalRunCaseComparisonDto.Row> rows) {
        return rows.stream().collect(Collectors.toMap(EvalRunCaseComparisonDto.Row::getQuestion, r -> r));
    }

    private void pointSettingsAt(Long runId, Long settingsVersionId) {
        evalRunRepository.fillSettingsVersionId(List.of(runId), settingsVersionId);
    }

    private void recordConditions(Long runId, String json) {
        textStoreService.write(TextStoreEntityType.EVAL_RUN, String.valueOf(runId),
                EvalRunService.FIELD_EVAL_SETTINGS, json);
    }

    private void failReason(Long runId, Integer evalCaseId, String reason) {
        EvalRunResult result = evalRunResultRepository.findByRunIdOrderByIdAsc(runId).stream()
                .filter(r -> evalCaseId.equals(r.getEvalCaseId())).findFirst().orElseThrow();
        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(result.getId()),
                EvalRunService.FIELD_RESULT_FAIL_REASON, reason);
    }

    private Long runOn(LayerVersion version, Map<String, Bucket> bucketByQuestion) {
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .universeId(universeId).versionId(version.getVersionId()).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(bucketByQuestion.size()).passCount(0).failCount(0).build());
        bucketByQuestion.forEach((question, bucket) -> evalRunResultRepository.save(EvalRunResult.builder()
                .runId(run.getId()).evalCaseId(caseId(version, question))
                .overallPassed(bucket == Bucket.PASS)
                .resultPassed(bucket == Bucket.PASS)
                .resultVerdict(switch (bucket) {
                    case PASS -> Verdict.PASS;
                    case GRAIN -> Verdict.GRAIN_MISMATCH;
                    default -> Verdict.FAIL;
                })
                .build()));
        return run.getId();
    }
}
