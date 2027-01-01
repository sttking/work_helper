package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.EvalResultShape.Outcome;
import com.daquv.quvi.agent.tool.dto.ReadEvalStatusArgs;
import com.daquv.quvi.dto.eval.GlobalEvalSettings;
import com.daquv.quvi.dto.eval.ResultPreview;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.eval.EvalCaseHistoryEntryDto;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunResultDto.RecordedGold;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.ConditionColsConverter;
import com.daquv.quvi.service.eval.SqlRewriteAnnotator;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.GlobalEvalSettingsService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * ReadEval view status — 재실행 없이 판정 한 묶음을 읽는다. 모집단이 둘이다.
 *
 * <p><b>runId 없음 — 이 Branch 의 케이스별 최신 결과.</b> 이 Branch 에서 돌지 않은 케이스는 조상 Branch 의 결과로
 * 채워 보이고(표시 전용 baseline fallback), 케이스마다 출처 run 이 다르므로 sources 가 번호별 출처를 말한다 — Agent
 * Eval Case 목록이 행마다 배지로 말하는 것과 같다.
 *
 * <p><b>runId 지정 — 그 run 하나.</b> version 스코프도 baseline fallback 도 걸지 않는다 — 걸면 끝난 실행 하나가
 * 대화마다 다른 분모를 갖는다.
 */
@Slf4j
public class ReadEvalStatusHandler extends AbstractToolHandler<ToolState, ReadEvalStatusArgs> {

    static final int MAX_EVAL_CASE_IDS = 50;
    // 케이스마다 이력 12줄이 따라붙으므로 evalCaseIds 상한(50)보다 낮게 둔다.
    static final int MAX_HISTORY_CASES = 10;
    // Eval 화면의 케이스 이력과 같은 길이.
    private static final int HISTORY_RUNS = 12;

    // 케이스 값과 전역값을 한 줄에서 함께 읽는다 — 따로 적으면 한쪽에 빠진 설정이 에러 없이 null 이나 누락으로 나간다.
    private enum CompareSetting {
        TOLERANCE("tolerance", EvalCase::getTolerance, GlobalEvalSettings::getTolerance),
        IGNORE_ROW_ORDER("ignoreRowOrder", EvalCase::getIgnoreRowOrder, GlobalEvalSettings::getIgnoreRowOrder),
        IGNORE_COLUMN_ORDER("ignoreColumnOrder", EvalCase::getIgnoreColumnOrder,
                GlobalEvalSettings::getIgnoreColumnOrder),
        ALLOW_EXTRA_COLUMN("allowExtraColumn", EvalCase::getAllowExtraColumn, GlobalEvalSettings::getAllowExtraColumn),
        ALLOW_WIDER_RANGE("allowWiderRange", EvalCase::getAllowWiderRange, GlobalEvalSettings::getAllowWiderRange),
        CODE_LABEL_EQUIVALENT("codeLabelEquivalent", EvalCase::getCodeLabelEquivalent,
                GlobalEvalSettings::getCodeLabelEquivalent);

        private final String key;
        private final Function<EvalCase, Object> ofCase;
        private final Function<GlobalEvalSettings, Object> ofGlobal;

        CompareSetting(String key, Function<EvalCase, Object> ofCase, Function<GlobalEvalSettings, Object> ofGlobal) {
            this.key = key;
            this.ofCase = ofCase;
            this.ofGlobal = ofGlobal;
        }
    }

    private final EvalRunService evalRunService;
    private final SettingService quviSettingService;
    private final EvalCaseRepository quviEvalCaseRepository;
    private final TextStoreService textStoreService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final GlobalEvalSettingsService globalEvalSettings;
    private final EvalRunComparisonService evalRunComparisonService;
    // Eval 도구가 서는 배포(MCP 서버를 연 배포)에만 있다 — held-out 케이스는 건수로만 나가고 run 좌표는 직전 run 과의 차이를 잡음과
    // 함께 싣는다.
    private EvalReadings evalReadings;

    public ReadEvalStatusHandler(EvalRunService evalRunService,
            SettingService quviSettingService, EvalCaseRepository quviEvalCaseRepository,
            TextStoreService textStoreService,
            EvalCaseVersionService evalCaseVersionService,
            GlobalEvalSettingsService globalEvalSettings,
            EvalRunComparisonService evalRunComparisonService) {
        super(ReadEvalStatusArgs.class);
        this.evalRunService = evalRunService;
        this.quviSettingService = quviSettingService;
        this.quviEvalCaseRepository = quviEvalCaseRepository;
        this.textStoreService = textStoreService;
        this.evalCaseVersionService = evalCaseVersionService;
        this.globalEvalSettings = globalEvalSettings;
        this.evalRunComparisonService = evalRunComparisonService;
    }

    public ReadEvalStatusHandler withEvalSplits(EvalReadings evalReadings) {
        this.evalReadings = evalReadings;
        return this;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_EVAL.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadEvalStatusArgs args) {
        Long universeId = UniverseScope.universeIdOf(state, quviSettingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        try {
            args = withRangeExpanded(args);
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
        if (args.evalCaseIds() != null && args.evalCaseIds().size() > MAX_EVAL_CASE_IDS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "evalCaseIds·evalCaseRange 를 합쳐 " + args.evalCaseIds().size() + "개입니다. 한 번에 " + MAX_EVAL_CASE_IDS
                            + "개까지입니다 — evalCaseRange 를 '1-" + MAX_EVAL_CASE_IDS + "' 다음 '" + (MAX_EVAL_CASE_IDS + 1)
                            + "-…' 처럼 나눠서 부르세요.");
        }
        if (Boolean.TRUE.equals(args.withHistory())
                && (args.evalCaseIds() == null || args.evalCaseIds().isEmpty() || args.evalCaseIds().size() > MAX_HISTORY_CASES)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "withHistory 는 evalCaseIds 가 1~" + MAX_HISTORY_CASES + "개일 때만 됩니다.");
        }
        return args.runId() != null
                ? handleRun(state, args, universeId)
                : handleLatest(state, args, universeId);
    }

    /** evalCaseRange 를 펼쳐 evalCaseIds 에 합친다 — 이후 코드는 evalCaseIds 하나만 본다. */
    private static ReadEvalStatusArgs withRangeExpanded(ReadEvalStatusArgs args) {
        if (args.evalCaseRange() == null || args.evalCaseRange().isBlank()) return args;
        Set<Integer> merged = new LinkedHashSet<>();
        if (args.evalCaseIds() != null) merged.addAll(args.evalCaseIds());
        merged.addAll(EvalNoRange.parse(args.evalCaseRange()));
        return new ReadEvalStatusArgs(args.runId(), new ArrayList<>(merged), null,
                args.withQuestions(), args.withResultPreview(), args.withHistory());
    }

    // ── 이 Branch 의 케이스별 최신 결과 ─────────────────────────

    private String handleLatest(ToolState state, ReadEvalStatusArgs args, Long universeId) {
        Long versionId = state.getVersionId();
        Long caseVersionId = evalCaseVersionService.readVersion(versionId, universeId);
        List<EvalCase> branchTests = caseVersionId == null ? List.of()
                : quviEvalCaseRepository.findByVersionIdWithToolLimits(caseVersionId);
        if (branchTests.isEmpty()) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED,
                    "No Eval Cases found for universeId: " + universeId);
        }
        List<EvalCase> ordered = new ArrayList<>(branchTests);
        ordered.sort(Comparator.comparing(EvalCase::getDisplayNo, Comparator.nullsLast(Comparator.naturalOrder())));

        // 모집단에는 판정·출처만 쓴다 — 결과 행 미리보기는 evalCaseIds 로 고른 케이스 것만 아래에서 읽는다(Branch 전체를 읽지 않게).
        Map<Integer, EvalRunResultDto> latestByEvalCaseId = new HashMap<>();
        for (EvalRunResultDto dto : evalRunService.getLatestResultsPerTestWithBaseline(universeId, versionId,
                EvalRunService.ResultLoad.NONE)) {
            if (dto.getEvalCaseId() != null) latestByEvalCaseId.put(dto.getEvalCaseId(), dto);
        }

        List<Outcome> outcomes = new ArrayList<>();
        Map<Integer, EvalRunResultDto> resultByNo = new LinkedHashMap<>();
        Map<Integer, EvalCase> caseByNo = new LinkedHashMap<>();
        for (EvalCase t : ordered) {
            caseByNo.put(t.getDisplayNo(), t);
            EvalRunResultDto dto = latestByEvalCaseId.get(t.getId());
            if (dto == null) {
                outcomes.add(new Outcome(t.getDisplayNo(), EvalResultShape.NOT_RUN, List.of()));
            } else {
                outcomes.add(Outcome.of(t.getDisplayNo(), dto));
                resultByNo.put(t.getDisplayNo(), dto);
            }
        }

        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("kind", "latest");
        scope.put("branch", evalRunService.branchNameOf(versionId));
        body.put("scope", scope);
        EvalResultShape.putCountsAndCases(body, outcomes, true);
        Long latestRunId = latestRunIdOf(resultByNo);
        Map<Integer, EvalSplit> splitByNo = null;
        if (evalReadings != null) {
            splitByNo = new HashMap<>();
            for (Map.Entry<Integer, EvalCase> e : caseByNo.entrySet()) {
                splitByNo.put(e.getKey(), EvalReadings.splitOf(e.getValue()));
            }
            body.put("cases", EvalReadings.trainCases(outcomes, splitByNo, true));
            body.put("splits", EvalReadings.splitCounts(outcomes, splitByNo, true, null));
        }
        body.put("sources", sourcesOf(trainOnly(resultByNo, splitByNo), latestRunId));

        Set<Integer> wanted = withoutHeldOut(wantedNos(args, caseByNo.keySet(), body), splitByNo, body);
        Map<Integer, EvalCase> asked = trainOnly(caseByNo, splitByNo);
        Map<String, String> caseQuestions = readCaseText(asked.values(),
                Boolean.TRUE.equals(args.withQuestions()) ? asked.keySet() : wanted, EvalCrudService.FIELD_INPUT_QUESTION);
        if (Boolean.TRUE.equals(args.withQuestions())) {
            body.put("questions", questionsByNo(asked, caseQuestions));
        }
        if (!wanted.isEmpty()) {
            Map<String, String> caseGolds = readCaseText(caseByNo.values(), wanted, EvalCrudService.FIELD_GOLD_SQL);
            Map<String, Object> global = globalOf(globalEvalSettings.globalEvalSettings(
                    state.getUserId(), universeId, versionId));
            Map<String, Integer> altGolds = altGoldCounts(caseByNo, wanted);
            Map<Long, EvalRunResultDto> previewById = withPreviews(wanted, resultByNo);
            List<Map<String, Object>> details = new ArrayList<>();
            for (Integer no : wanted) {
                EvalCase t = caseByNo.get(no);
                String id = String.valueOf(t.getId());
                EvalRunResultDto dto = resultByNo.get(no);
                EvalRunResultDto shown = dto == null ? null : previewById.getOrDefault(dto.getId(), dto);
                Map<String, Object> d = detail(no, statusOf(outcomes, no), shown,
                        caseQuestions.get(id), caseGolds.get(id), args);
                if (dto != null) d.put("source", sourceOf(dto, latestRunId));
                d.put("compare", compareOf(t, global, altGolds.get(id)));
                putPassLevel(d, t.getPassLevel());
                if (splitByNo != null) d.put("split", EvalSplit.TRAIN.wire());
                putHistory(d, t, args);
                details.add(d);
            }
            body.put("details", details);
        }
        return ToolResponse.success(body);
    }

    // ── run 하나 ──────────────────────────────────────────────

    private String handleRun(ToolState state, ReadEvalStatusArgs args, Long universeId) {
        EvalRun run = evalRunService.getRun(args.runId());
        if (!universeId.equals(run.getUniverseId())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "run " + args.runId() + " 은 현재 Universe 의 실행이 아닙니다.");
        }
        EvalRunSummaryDto summary = evalRunService.getRunSummary(run.getId());
        boolean needDetail = args.evalCaseIds() != null && !args.evalCaseIds().isEmpty();
        List<EvalRunResultDto> runResults = evalRunService.getRunResults(run.getId(),
                needDetail ? EvalRunService.ResultLoad.PREVIEW : EvalRunService.ResultLoad.NONE);

        // 결과는 그 run 의 version 행을 가리킨다 — 사람이 지금 부르는 번호(이 대화의 version)로 옮겨 보인다.
        Long caseVersionId = evalCaseVersionService.readVersion(state.getVersionId(), universeId);
        Map<Integer, Integer> displayNoByEvalCaseId = evalCaseVersionService.displayNosInVersion(
                runResults.stream().map(EvalRunResultDto::getEvalCaseId).filter(Objects::nonNull).toList(),
                caseVersionId);

        TreeMap<Integer, EvalRunResultDto> resultByNo = new TreeMap<>();
        List<EvalRunResultDto> unnumbered = new ArrayList<>();
        for (EvalRunResultDto dto : runResults) {
            Integer no = dto.getEvalCaseId() == null ? null : displayNoByEvalCaseId.get(dto.getEvalCaseId());
            if (no == null) {
                unnumbered.add(dto);   // 그 사이 삭제된 케이스 — 가리킬 번호가 없다
                continue;
            }
            resultByNo.put(no, dto);
        }
        List<Outcome> outcomes = resultByNo.entrySet().stream()
                .map(e -> Outcome.of(e.getKey(), e.getValue())).toList();
        Map<Integer, EvalSplit> splitByNo = null;
        if (evalReadings != null) {
            Map<Integer, EvalSplit> byId = evalReadings.runSplits(run.getId(),
                    runResults.stream().map(EvalRunResultDto::getEvalCaseId).filter(Objects::nonNull).toList());
            splitByNo = new HashMap<>();
            for (Map.Entry<Integer, EvalRunResultDto> e : resultByNo.entrySet()) {
                EvalSplit split = byId.get(e.getValue().getEvalCaseId());
                if (split != null) splitByNo.put(e.getKey(), split);
            }
        }

        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("kind", "run");
        scope.put("runId", run.getId());
        scope.put("branch", summary.getBranchName());
        scope.put("startedAt", run.getStartedAt());
        scope.put("label", run.getLabel());
        scope.put("status", run.getStatus());
        String runPreset = evalRunService.effortPresetOf(run.getId());
        if (runPreset != null) scope.put("effortPreset", runPreset);
        body.put("scope", scope);
        EvalResultShape.putCountsAndCases(body, outcomes, false);
        // 분모는 그 run 의 대상 수다 — 그 사이 지워진 케이스와 결과 행조차 남지 않은 건(취소·부분 저장 실패)도 든다.
        // 지워진 케이스의 판정도 건수·정답률에 센다 — 빼면 같은 run 의 숫자가 조회하는 대화의 Version 에 따라 달라져
        // ReadEval view runs 와 어긋난다. 번호가 없어 cases 에서만 빠지고, 그 몫은 deleted 로 밝힌다.
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) body.get("counts");
        for (EvalRunResultDto dto : unnumbered) {
            counts.merge(EvalResultShape.statusOf(dto), 1, (a, b) -> (Integer) a + (Integer) b);
        }
        int recorded = outcomes.size() + unnumbered.size();
        int total = Math.max(run.getTotalCount() != null ? run.getTotalCount() : 0, recorded);
        // 결과 행조차 남지 않은 대상도 그 run 이 판정하지 못한 것이다 — 따로 이름을 붙이면 같은 run 의 판정 없음이
        // ReadEval view runs 의 notJudged 와 다른 칸으로 갈라진다. 번호가 없어 cases 에서 빠지는 몫만 개수로 밝힌다.
        int noResultRow = total - recorded;
        if (noResultRow > 0) {
            counts.merge(EvalResultShape.NOT_JUDGED, noResultRow, (a, b) -> (Integer) a + (Integer) b);
            body.put("noResultRow", noResultRow);
        }
        if (!unnumbered.isEmpty()) body.put("deleted", unnumbered.size());
        body.put("total", total);
        body.put("successRate", EvalResultShape.successRate((Integer) counts.get(EvalResultShape.PASSED), total));
        if (splitByNo != null) {
            body.put("cases", EvalReadings.trainCases(outcomes, splitByNo, false));
            Map<String, Object> splits = EvalReadings.splitCounts(outcomes, splitByNo, false,
                    evalReadings.unansweredOf(run.getId(), runResults.stream()
                            .map(EvalRunResultDto::getEvalCaseId).filter(Objects::nonNull).toList()));
            // 서버가 돈 run 은 밝힌 비용이 없다 — 그 run 의 시간은 서버가 잰 것이라 비용 칸에 섞지 않는다.
            if (evalReadings.agentDriven(run.getId())) putCost(splits, resultByNo, splitByNo);
            body.put("splits", splits);
        }

        Map<Integer, EvalRunResultDto> askedResults = trainOnly(resultByNo, splitByNo);
        if (Boolean.TRUE.equals(args.withQuestions())) {
            Map<String, String> questions = new LinkedHashMap<>();
            askedResults.forEach((no, dto) -> questions.put(String.valueOf(no), dto.getInputQuestion()));
            body.put("questions", questions);
        }
        if (evalReadings != null) {
            body.put("vsPrevious", versusPrevious(run, universeId, caseVersionId, outcomes, splitByNo));
        }
        Set<Integer> wanted = withoutHeldOut(wantedNos(args, resultByNo.keySet(), body), splitByNo, body);
        if (!wanted.isEmpty()) {
            Map<Integer, EvalCase> caseByNo = casesByNo(caseVersionId, wanted);
            EvalRunConditionDto condition = evalRunService.readRunConditions(List.of(run.getId())).get(run.getId());
            Map<String, Object> global = condition != null && condition.getCompare() != null
                    ? condition.getCompare() : Map.of();
            Map<String, Integer> altGolds = altGoldCounts(caseByNo, wanted);
            List<Map<String, Object>> details = new ArrayList<>();
            for (Integer no : wanted) {
                EvalRunResultDto dto = resultByNo.get(no);
                // run 좌표의 질문·gold 는 그 run 에 기록된 것이다 — 그 run 시점이 모집단이다.
                Map<String, Object> d = detail(no, statusOf(outcomes, no), dto, dto.getInputQuestion(), null, args);
                EvalCase t = caseByNo.get(no);
                if (t != null) {
                    Map<String, Object> compare = compareOf(t, global, altGolds.get(String.valueOf(t.getId())));
                    // run 은 케이스 값을 남기지 않는다 — 케이스 값은 지금 값이고, 전역값만 그 run 의 것이다.
                    compare.put("caseValuesAsOf", "now");
                    d.put("compare", compare);
                    putPassLevel(d, t.getPassLevel());
                    putHistory(d, t, args);
                }
                if (splitByNo != null) {
                    d.put("split", EvalSplit.TRAIN.wire());
                    putCaseCost(d, dto);
                }
                details.add(d);
            }
            body.put("details", details);
        }
        return ToolResponse.success(body);
    }

    // ── train·held-out (Eval 도구가 서는 배포) ──────────────────────

    /** {@code splitByNo} 가 null 이면(꺼진 배포) 그대로, 아니면 held-out 번호를 뺀다. */
    private static <T> Map<Integer, T> trainOnly(Map<Integer, T> byNo, Map<Integer, EvalSplit> splitByNo) {
        if (splitByNo == null) return byNo;
        Map<Integer, T> out = new LinkedHashMap<>();
        byNo.forEach((no, v) -> {
            if (splitByNo.get(no) == EvalSplit.TRAIN) out.put(no, v);
        });
        return out;
    }

    // 고른 번호 중 held-out 은 상세를 싣지 않는다 — 판정·사유·SQL 이 그 케이스에 맞춰 고치는 재료가 되면 held-out 이 재는 것이 무너진다.
    private static Set<Integer> withoutHeldOut(Set<Integer> wanted, Map<Integer, EvalSplit> splitByNo,
                                               Map<String, Object> body) {
        if (splitByNo == null) return wanted;
        Set<Integer> out = new LinkedHashSet<>();
        List<Integer> heldOut = new ArrayList<>();
        for (Integer no : wanted) {
            if (splitByNo.get(no) == EvalSplit.TRAIN) out.add(no);
            else heldOut.add(no);
        }
        if (!heldOut.isEmpty()) body.put("heldOutNotShown", heldOut);
        return out;
    }

    private Map<String, Object> versusPrevious(EvalRun run, Long universeId, Long caseVersionId,
                                               List<Outcome> outcomes, Map<Integer, EvalSplit> splitByNo) {
        Long previousRunId = evalRunService.findPreviousCompletedRunId(universeId, run.getVersionId(), run.getId());
        if (previousRunId == null) return null;
        List<EvalRunResultDto> previous = evalRunService.getRunResults(previousRunId, EvalRunService.ResultLoad.NONE);
        Map<Integer, Integer> displayNoByEvalCaseId = evalCaseVersionService.displayNosInVersion(
                previous.stream().map(EvalRunResultDto::getEvalCaseId).filter(Objects::nonNull).toList(),
                caseVersionId);
        Map<Integer, String> previousStatus = new HashMap<>();
        for (EvalRunResultDto dto : previous) {
            Integer no = dto.getEvalCaseId() == null ? null : displayNoByEvalCaseId.get(dto.getEvalCaseId());
            if (no != null) previousStatus.put(no, EvalResultShape.statusOf(dto));
        }
        return evalReadings.versus(run, previousRunId, outcomes, splitByNo, previousStatus);
    }

    // 밖의 agent 가 밝힌 비용 — 밝힌 값만 더하고 몇 케이스가 밝혔는지 함께 싣는다: 모르는 비용을 0 으로 더하면 싸게 읽힌다.
    private static void putCost(Map<String, Object> splits, Map<Integer, EvalRunResultDto> resultByNo,
                                Map<Integer, EvalSplit> splitByNo) {
        for (EvalSplit split : EvalSplit.values()) {
            long[] sums = new long[3];
            int[] known = new int[3];
            int cases = 0;
            for (Map.Entry<Integer, EvalRunResultDto> e : resultByNo.entrySet()) {
                if (splitByNo.get(e.getKey()) != split) continue;
                EvalRunResultDto d = e.getValue();
                cases++;
                Long[] values = {d.getInputTokens(), d.getOutputTokens(), d.getTotalTimeMs()};
                for (int i = 0; i < values.length; i++) {
                    if (values[i] == null) continue;
                    sums[i] += values[i];
                    known[i]++;
                }
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> side = (Map<String, Object>) splits.get(split.wire());
            Map<String, Object> cost = new LinkedHashMap<>();
            cost.put("cases", cases);
            cost.put("inputTokens", sums[0]);
            cost.put("inputTokensKnown", known[0]);
            cost.put("outputTokens", sums[1]);
            cost.put("outputTokensKnown", known[1]);
            cost.put("elapsedMs", sums[2]);
            cost.put("elapsedMsKnown", known[2]);
            side.put("cost", cost);
        }
    }

    private static void putCaseCost(Map<String, Object> d, EvalRunResultDto dto) {
        if (dto.getInputTokens() != null) d.put("inputTokens", dto.getInputTokens());
        if (dto.getOutputTokens() != null) d.put("outputTokens", dto.getOutputTokens());
    }

    // ── 공통 ──────────────────────────────────────────────────

    /** evalCaseIds 중 이 모집단에 있는 번호 — 없는 번호는 notFound 로 밝힌다. */
    private static Set<Integer> wantedNos(ReadEvalStatusArgs args, Set<Integer> population, Map<String, Object> body) {
        Set<Integer> wanted = new LinkedHashSet<>();
        if (args.evalCaseIds() == null) return wanted;
        List<Integer> notFound = new ArrayList<>();
        for (Integer no : args.evalCaseIds()) {
            if (no == null) continue;
            if (population.contains(no)) wanted.add(no);
            else notFound.add(no);
        }
        if (!notFound.isEmpty()) body.put("notFound", notFound);
        return wanted;
    }

    private static String statusOf(List<Outcome> outcomes, Integer no) {
        for (Outcome o : outcomes) if (o.displayNo() == no) return o.status();
        return null;
    }

    /**
     * 이 Branch 의 가장 최근 run. 이 Branch 의 결과만으로 정한다 — 조상 Branch 에서 더 늦게 돈 run 이 끼면 이 Branch 의
     * 최신 결과가 지난 것으로 읽힌다.
     */
    private static Long latestRunIdOf(Map<Integer, EvalRunResultDto> resultByNo) {
        return resultByNo.values().stream()
                .filter(d -> EvalRunResultDto.ORIGIN_CURRENT.equals(d.getOrigin()) && d.getRunId() != null)
                .map(EvalRunResultDto::getRunId).max(Long::compare).orElse(null);
    }

    /** 최신 결과의 출처 — 이 Branch 의 가장 최근 run, 이 Branch 의 그 전 run, 조상 Branch 에서 빌려 온 것. */
    private static Map<String, Object> sourcesOf(Map<Integer, EvalRunResultDto> resultByNo, Long latestRunId) {
        Map<Long, Map<String, Object>> earlier = new TreeMap<>(Comparator.reverseOrder());
        Map<Long, Map<String, Object>> inherited = new TreeMap<>(Comparator.reverseOrder());
        Map<String, Object> latest = null;
        for (Map.Entry<Integer, EvalRunResultDto> e : resultByNo.entrySet()) {
            EvalRunResultDto d = e.getValue();
            boolean current = EvalRunResultDto.ORIGIN_CURRENT.equals(d.getOrigin());
            Map<String, Object> group;
            if (current && Objects.equals(d.getRunId(), latestRunId)) {
                if (latest == null) latest = runGroup(d, false);
                group = latest;
            } else {
                group = (current ? earlier : inherited).computeIfAbsent(d.getRunId(), k -> runGroup(d, !current));
            }
            @SuppressWarnings("unchecked")
            List<Integer> nos = (List<Integer>) group.get("displayNos");
            nos.add(e.getKey());
        }
        Map<String, Object> sources = new LinkedHashMap<>();
        sources.put("latestRun", latest);
        sources.put("earlierRun", new ArrayList<>(earlier.values()));
        sources.put("inherited", new ArrayList<>(inherited.values()));
        return sources;
    }

    private static Map<String, Object> runGroup(EvalRunResultDto d, boolean withBranch) {
        Map<String, Object> g = new LinkedHashMap<>();
        if (withBranch) g.put("branch", d.getOriginBranch());
        g.put("runId", d.getRunId());
        g.put("startedAt", d.getRunStartedAt());
        g.put("displayNos", new ArrayList<Integer>());
        return g;
    }

    private static Map<String, Object> sourceOf(EvalRunResultDto d, Long latestRunId) {
        Map<String, Object> s = new LinkedHashMap<>();
        if (!EvalRunResultDto.ORIGIN_CURRENT.equals(d.getOrigin())) {
            s.put("kind", "inherited");
            s.put("branch", d.getOriginBranch());
        } else {
            s.put("kind", Objects.equals(d.getRunId(), latestRunId) ? "latestRun" : "earlierRun");
        }
        s.put("runId", d.getRunId());
        return s;
    }

    /** 이력은 이 Branch 의 사슬 기준이다 — 목록 도구가 모든 Branch 의 run 을 섞어 보이는 것과 다르다. */
    private void putHistory(Map<String, Object> detail, EvalCase evalCase, ReadEvalStatusArgs args) {
        if (!Boolean.TRUE.equals(args.withHistory())) return;
        List<EvalCaseHistoryEntryDto> history = evalRunComparisonService.caseHistory(evalCase.getId(), HISTORY_RUNS);
        detail.put("flips", evalRunComparisonService.flipsOf(evalCase.getId()));
        List<Map<String, Object>> entries = new ArrayList<>();
        for (EvalCaseHistoryEntryDto e : history) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("runId", e.getRunId());
            entry.put("status", EvalResultShape.statusOf(e.getBucket()));
            entries.add(entry);
        }
        detail.put("history", entries);
    }

    /** 케이스 하나의 내용. 결과가 없는(notRun) 케이스는 질문·gold 만. */
    private static Map<String, Object> detail(Integer no, String status, EvalRunResultDto dto,
            String question, String caseGold, ReadEvalStatusArgs args) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("displayNo", no);
        d.put("status", status);
        d.put("question", question != null ? question : dto != null ? dto.getInputQuestion() : null);
        // 케이스의 gold 와 기록된 질문은 turn-0 것이다 — 멀티턴 결과의 top-level gold(마지막 턴)와 견주면 고치지 않은
        // 멀티턴 케이스가 매번 "고친 케이스" 로 읽힌다.
        RecordedGold atRun = dto == null ? null : dto.recordedGold(0);
        if (caseGold != null) {
            d.put("goldSql", caseGold);
            // 판정에 쓰인 gold 가 지금 gold 와 다를 때만 — 그 뒤 고친 케이스(또는 대체 gold 로 통과한 판정)를 가린다.
            if (atRun != null && goldDiffersFromRun(caseGold, atRun)) d.put("goldSqlAtRun", atRun.sql());
        } else if (dto != null) {
            d.put("goldSql", atRun != null ? atRun.sql() : null);
        }
        if (dto == null) return d;
        d.put("predSql", dto.getPredSql());
        if (dto.getResultVerdict() != null) d.put("verdict", dto.getResultVerdict().name());
        if (dto.getMatchedGoldVariant() != null) {
            d.put("matchedAltGold", dto.getMatchedGoldVariant());
            if (dto.getMatchedGoldReason() != null) d.put("matchedAltGoldReason", dto.getMatchedGoldReason());
        }
        if (EvalResultShape.UNDECIDABLE.equals(status)) d.put("verdictKinds", EvalResultShape.kindsOf(dto.getVerdictDetail()));
        if (EvalResultShape.GRAIN.equals(status) || EvalResultShape.RANGE.equals(status)
                || EvalResultShape.UNDECIDABLE.equals(status)) {
            d.put("verdictDetail", dto.getVerdictDetail());
        }
        if (!EvalResultShape.PASSED.equals(status)) {
            d.put("reason", firstReason(dto));
            d.put("goldRows", previewTotal(dto.getGoldResultPreview()));
            d.put("predRows", previewTotal(dto.getPredResultPreview()));
        }
        if (dto.getNormalizations() != null && !dto.getNormalizations().isEmpty()) {
            d.put("normalizations", dto.getNormalizations());
        }
        d.put("totalTimeMs", dto.getTotalTimeMs());
        if (dto.getWorkflowId() != null) d.put("workflowId", dto.getWorkflowId());
        if (Boolean.TRUE.equals(args.withResultPreview())) {
            d.put("goldResult", dto.getGoldResultPreview());
            d.put("predResult", dto.getPredResultPreview());
        }
        return d;
    }

    /**
     * 케이스에 실제로 걸리는 결과 비교 설정 — 케이스가 정한 값이면 from=case, 아니면 전역값(from=global). Eval 화면이
     * "전역 따름 (값)" 으로 그리는 것과 같은 해소다.
     */
    private static Map<String, Object> compareOf(EvalCase t, Map<String, Object> global, Integer altGoldCount) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (CompareSetting s : CompareSetting.values()) {
            Object own = s.ofCase.apply(t);
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("value", own != null ? own : global.get(s.key));
            v.put("from", own != null ? "case" : "global");
            out.put(s.key, v);
        }
        out.put("conditionCols", ConditionColsConverter.parse(t.getConditionCols()));
        out.put("altGoldCount", altGoldCount != null ? altGoldCount : 0);
        return out;
    }

    private static Map<String, Object> globalOf(GlobalEvalSettings g) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (g == null) return out;
        for (CompareSetting s : CompareSetting.values()) out.put(s.key, s.ofGlobal.apply(g));
        return out;
    }

    private Map<Integer, EvalCase> casesByNo(Long caseVersionId, Set<Integer> nos) {
        Map<Integer, EvalCase> out = new LinkedHashMap<>();
        if (caseVersionId == null) return out;
        for (EvalCase t : quviEvalCaseRepository.findByVersionIdWithToolLimits(caseVersionId)) {
            if (nos.contains(t.getDisplayNo())) out.put(t.getDisplayNo(), t);
        }
        return out;
    }

    // 고른 케이스의 결과를 미리보기까지 다시 읽는다 — 출처 표시는 모집단 DTO 의 것을 그대로 쓴다.
    private Map<Long, EvalRunResultDto> withPreviews(Set<Integer> nos, Map<Integer, EvalRunResultDto> resultByNo) {
        List<Long> resultIds = nos.stream().map(resultByNo::get).filter(Objects::nonNull)
                .map(EvalRunResultDto::getId).filter(Objects::nonNull).toList();
        Map<Long, EvalRunResultDto> out = new HashMap<>();
        if (resultIds.isEmpty()) return out;
        for (EvalRunResultDto d : evalRunService.getResultsByIds(resultIds, EvalRunService.ResultLoad.PREVIEW)) {
            out.put(d.getId(), d);
        }
        return out;
    }

    private Map<String, String> readCaseText(Collection<EvalCase> cases, Set<Integer> nos, String field) {
        List<String> ids = cases.stream().filter(t -> nos.contains(t.getDisplayNo()))
                .map(t -> String.valueOf(t.getId())).toList();
        return ids.isEmpty() ? Map.of() : textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, ids, field);
    }

    private static Map<String, String> questionsByNo(Map<Integer, EvalCase> caseByNo, Map<String, String> byId) {
        Map<String, String> out = new LinkedHashMap<>();
        caseByNo.forEach((no, t) -> out.put(String.valueOf(no), byId.get(String.valueOf(t.getId()))));
        return out;
    }

    // 단계 판정에 드는 케이스만 싣는다 — 정하지 않은 케이스의 빈 칸은 판정과 무관하다.
    private static void putPassLevel(Map<String, Object> d, String stored) {
        String level = EvalCrudService.passLevelOf(stored);
        if (level != null) d.put("passLevel", level);
    }

    private Map<String, Integer> altGoldCounts(Map<Integer, EvalCase> caseByNo, Set<Integer> nos) {
        Map<String, String> raw = readCaseText(caseByNo.values(), nos, EvalCrudService.FIELD_ALT_GOLD_SQLS);
        Map<String, Integer> out = new HashMap<>();
        raw.forEach((id, json) -> {
            try {
                JsonNode node = JsonMappers.DEFAULT.readTree(json);
                out.put(id, node.isArray() ? node.size() : 0);
            } catch (Exception e) {
                out.put(id, 0);
            }
        });
        return out;
    }

    // 실행 당시 gold 는 날짜 template 이 그날 값으로 풀리고 실행 직전 변형 주석이 붙은 꼴이라, 글자로 견주면
    // 고치지 않은 케이스도 매번 달라 보인다. 지금 gold 에 그 run 의 날짜 값과 주석을 똑같이 입혀 견준다.
    private static boolean goldDiffersFromRun(String caseGold, RecordedGold atRun) {
        if (atRun.sql() == null) return false;
        List<ExecutionRewrite> rewrites = atRun.rewrites() != null ? atRun.rewrites() : List.of();
        String resolved = caseGold;
        for (ExecutionRewrite r : rewrites) {
            if (r != null && r.kind() == ExecutionRewrite.Kind.DATE && r.from() != null && r.to() != null) {
                resolved = resolved.replace(r.from(), r.to());
            }
        }
        return !atRun.sql().equals(SqlRewriteAnnotator.annotate(resolved, rewrites));
    }

    private static String firstReason(EvalRunResultDto dto) {
        if (notBlank(dto.getResultFailReasonText())) return dto.getResultFailReasonText();
        if (notBlank(dto.getTimeFailReasonText())) return dto.getTimeFailReasonText();
        if (notBlank(dto.getTrajectoryFailReasonText())) return dto.getTrajectoryFailReasonText();
        if (notBlank(dto.getErrorMessage())) return dto.getErrorMessage();
        return null;
    }

    // 목록 경로 DTO 는 full 배열 대신 preview 만 싣는다 — 개수는 preview.totalRows 단일 소스.
    private static int previewTotal(ResultPreview p) {
        return p == null ? 0 : p.getTotalRows();
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
