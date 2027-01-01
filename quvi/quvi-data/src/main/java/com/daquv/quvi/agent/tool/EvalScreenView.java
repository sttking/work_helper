package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.agent.tool.CodeMappingReadHandler.dataOf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import com.daquv.quvi.agent.tool.dto.ReadEvalArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.dto.eval.ClassifyAxis;
import com.daquv.quvi.dto.eval.EvalCaseClassifyRequest;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesRequest;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto;
import com.daquv.quvi.dto.eval.EvalRunSettingsDiffDto;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffSummary;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * ReadEval 의 화면 view 하나 — Eval 화면들이 읽는 행을 화면과 같은 {@link EvalExecutionController} 메서드로, 대화의
 * Version 에서 그대로 돌려준다. status·runs 는 agent 가 읽는 모양으로 다시 짠 것이라 화면이 그리는 칸(run 별 조건·나빠진 수,
 * Eval Case 의 설정 전부, 결과표)을 다 싣지 않는다. Universe 는 부른 사람의 것으로 푼다.
 *
 * <p>Eval 도구가 서는 배포({@code splits} 가 있다)에서는 heldOut Eval Case 의 번호·내용이 어느 view 에도 나가지 않는다 —
 * 행에서 빼고 몇 개를 뺐는지 {@code heldOutNotShown} 으로 싣는다. Eval Case 가 지워져 쪽을 알 수 없는 결과도 heldOut 이었을 수 있어 같이 뺀다.
 */
final class EvalScreenView extends AbstractToolHandler<ToolState, ReadEvalArgs> {

    static final String RUN_PAGE = "runPage";
    static final String RUN_SUMMARY = "runSummary";
    static final String RUN_CASES = "runCases";
    static final String RUN_SETTINGS_DIFF = "runSettingsDiff";
    static final String PRESET_VERDICT = "presetVerdict";
    static final String RUN_RESULTS = "runResults";
    static final String CASES = "cases";
    static final String LATEST_RESULTS = "latestResults";
    static final String RESULT = "result";
    static final String CASE_HISTORY = "caseHistory";
    static final String CLASSIFY = "classify";
    static final String SL_REFERENCES = "slReferences";
    static final String REACH = "reach";

    /** view → 그 view 가 받는 칸 — {@code offset} 은 잘린 본문을 잇는 칸이라 모두 받는다. */
    static final Map<String, Set<String>> TAKES = takes();

    // 화면의 GET 은 Auditor 도 읽는다. 분류와 SL references 는 읽기지만 quvi-data 가 POST 로 받아 그 줄에 걸린다.
    private static final Set<QuviRole> READERS = QuviRole.CURATION_READERS;
    private static final Set<QuviRole> POST_READERS = QuviRole.CURATORS;

    private static final Set<String> POST_READERS_VIEWS = Set.of(CLASSIFY, SL_REFERENCES);

    private static final int DEFAULT_RESULT_PAGE = 20;
    private static final int DEFAULT_HISTORY = 12;

    private final String view;
    private final EvalExecutionController tests;
    private final SettingService settingService;
    // Eval 도구가 서는 배포에만 있다.
    private final EvalReadings splits;

    EvalScreenView(String view, EvalExecutionController tests, SettingService settingService,
                        EvalReadings splits) {
        super(ReadEvalArgs.class);
        if (!TAKES.containsKey(view)) {
            throw new IllegalArgumentException(view);
        }
        this.view = view;
        this.tests = tests;
        this.settingService = settingService;
        this.splits = splits;
    }

    private static Map<String, Set<String>> takes() {
        Map<String, Set<String>> takes = new LinkedHashMap<>();
        takes.put(RUN_PAGE, Set.of("versionId", "triggeredBy", "sort", "page", "size", "offset"));
        takes.put(RUN_SUMMARY, Set.of("runId", "offset"));
        takes.put(RUN_CASES, Set.of("runId", "base", "baseVersion", "viewVersionId", "offset"));
        takes.put(RUN_SETTINGS_DIFF, Set.of("runId", "base", "baseVersion", "offset"));
        takes.put(PRESET_VERDICT, Set.of("runId", "offset"));
        takes.put(RUN_RESULTS, Set.of("runId", "after", "size", "offset"));
        takes.put(CASES, Set.of("versionId", "runId", "q", "searchIn", "evalCaseRange", "by", "group", "changed", "table",
                "column", "offset"));
        takes.put(LATEST_RESULTS, Set.of("versionId", "offset"));
        takes.put(RESULT, Set.of("resultId", "offset"));
        takes.put(CASE_HISTORY, Set.of("evalCaseId", "limit", "offset"));
        takes.put(CLASSIFY, Set.of("axis", "versionId", "offset"));
        takes.put(SL_REFERENCES, Set.of("evalCaseIds", "predSqls", "draftSqls", "versionId", "offset"));
        takes.put(REACH, Set.of("table", "column", "offset"));
        return Collections.unmodifiableMap(takes);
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
    protected String handle(ToolState state, String toolName, ReadEvalArgs args) {
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        Set<QuviRole> open = POST_READERS_VIEWS.contains(view) ? POST_READERS : READERS;
        if (QuviRole.expand(AuthContext.getCurrentRoles()).stream().noneMatch(open::contains)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "The Eval screen's " + view
                    + " read is open to " + QuviRole.labelsOf(open) + ".");
        }
        Map<String, Object> notes = new LinkedHashMap<>();
        try {
            return ReadToolResponse.read(view, args.offset(), () -> read(state, args, universeId, notes), notes);
        } catch (ReadToolResponse.Rejected r) {
            return r.response;
        }
    }

    private Object read(ToolState state, ReadEvalArgs args, Long universeId, Map<String, Object> notes) {
        return switch (view) {
            case RUN_PAGE -> dataOf(tests.getRunPage(universeId, args.versionId(), blankToNull(args.triggeredBy()),
                    blankToNull(args.sort()), args.page() == null ? 0 : args.page(),
                    args.size() == null ? DEFAULT_RESULT_PAGE : args.size()));
            case RUN_SUMMARY -> dataOf(tests.getRunSummary(need(args.runId(), "runId")));
            case RUN_CASES -> runCases(args, notes);
            case RUN_SETTINGS_DIFF -> runSettingsDiff(state, args, notes);
            case PRESET_VERDICT -> presetVerdict(args, notes);
            case RUN_RESULTS -> runResults(args, notes);
            case CASES -> cases(state, args, universeId, notes);
            case LATEST_RESULTS -> latestResults(state, args, universeId, notes);
            case RESULT -> result(args);
            case CASE_HISTORY -> caseHistory(args);
            case CLASSIFY -> classify(state, args, universeId, notes);
            case SL_REFERENCES -> slReferences(state, args);
            default -> reach(state, args, notes);
        };
    }

    // ── Eval Run ──

    private Object runCases(ReadEvalArgs args, Map<String, Object> notes) {
        Long runId = need(args.runId(), "runId");
        EvalRunCaseComparisonDto data = dataOf(tests.getRunCases(runId, args.base(), args.baseVersion(), args.viewVersionId()));
        if (splits == null) {
            return data;
        }
        JsonNode tree = JsonMappers.DATE_AS_STRING.valueToTree(data);
        JsonNode rows = tree.path("rows");
        // 기준에만 있거나 run 의 Version 에서 사라진 케이스도 행이 있다 — 여는 행의 id 로 쪽을 찾고, 찾지 못한 행은 heldOut 일 수 있어 뺀다.
        Map<Integer, EvalSplit> split = splits.pairSplits(runId, data.getBaseRunId(), idsOf(rows, "openEvalCaseId"));
        notShown(notes, dropHeldOut(rows, "openEvalCaseId", split));
        return tree;
    }

    private Object runSettingsDiff(ToolState state, ReadEvalArgs args, Map<String, Object> notes) {
        EvalRunSettingsDiffDto data = dataOf(tests.getRunSettingsDiff(need(args.runId(), "runId"), args.base(),
                args.baseVersion()));
        if (splits == null || data.getDiff() == null) {
            return data;
        }
        List<DiffEntry> entries = data.getDiff().getEntries();
        if (entries.stream().noneMatch(e -> e.getCategory() == DiffCategory.EVAL_CASE)) {
            return data;
        }
        // 항목은 두 쪽의 값을 다 싣는다 — 한쪽에서만, 또는 지금 대화의 Version 에서만 heldOut 이어도 뺀다.
        Set<String> train = splits.trainKeysIn(Arrays.asList(data.getFromVersionId(), data.getToVersionId(),
                state.getVersionId())).stream().map(EvalCaseVersionService::entryKey).collect(Collectors.toSet());
        List<DiffEntry> shown = entries.stream()
                .filter(e -> e.getCategory() != DiffCategory.EVAL_CASE || train.contains(e.getEntryKey())).toList();
        notShown(notes, entries.size() - shown.size());
        // 받은 diff 는 계산을 나눠 쓰는 객체일 수 있어 고치지 않고 새로 만든다.
        return data.toBuilder().diff(SlDiffResult.builder().summary(DiffSummary.of(shown)).entries(shown).build())
                .build();
    }

    private Object runResults(ReadEvalArgs args, Map<String, Object> notes) {
        Long runId = need(args.runId(), "runId");
        Object data = dataOf(tests.getRunResults(runId, args.after() == null ? 0L : args.after(),
                args.size() == null ? DEFAULT_RESULT_PAGE : args.size()));
        if (splits == null) {
            return data;
        }
        JsonNode tree = JsonMappers.DATE_AS_STRING.valueToTree(data);
        JsonNode results = tree.path("results");
        // Branch 가 merge 되면 결과는 새 main 의 Eval Case 를 가리켜 run 을 연 때의 대상에 없다 — 그때는 지금의 쪽으로 찾는다.
        notShown(notes, dropHeldOut(results, "evalCaseId",
                splits.pairSplits(runId, null, idsOf(results, "evalCaseId"))));
        return tree;
    }

    // 단계 판정이 든 번호는 그 run 이 돈 Version 의 표시 번호라 heldOut 인 것을 가릴 수 없다 — 건수만 남기고 번호는 뺀다.
    private Object presetVerdict(ReadEvalArgs args, Map<String, Object> notes) {
        Object data = dataOf(tests.getPresetVerdict(need(args.runId(), "runId")));
        if (splits == null) {
            return data;
        }
        JsonNode tree = JsonMappers.DATE_AS_STRING.valueToTree(data);
        for (JsonNode row : tree.path("rows")) {
            for (JsonNode level : row.path("byLevel")) {
                if (level instanceof ObjectNode o) {
                    o.putNull("notPassed");
                    o.putNull("toReview");
                }
            }
        }
        notes.put("caseNumbersNotShown", true);
        return tree;
    }

    // ── Eval Case ──

    private Object cases(ToolState state, ReadEvalArgs args, Long universeId, Map<String, Object> notes) {
        Object data = dataOf(tests.getEvalCases(universeId, readVersion(state, args), search(args)));
        if (splits == null) {
            return data;
        }
        JsonNode tree = JsonMappers.DATE_AS_STRING.valueToTree(data);
        int hidden = 0;
        for (JsonNode list : tree) {
            JsonNode rows = list.path("tests");
            hidden += dropHeldOut(rows, "id", splits.splitsOf(idsOf(rows, "id")));
        }
        notShown(notes, hidden);
        return tree;
    }

    private Object latestResults(ToolState state, ReadEvalArgs args, Long universeId,
                                 Map<String, Object> notes) {
        Object data = dataOf(tests.getLatestResults(universeId, readVersion(state, args)));
        if (splits == null) {
            return data;
        }
        JsonNode tree = JsonMappers.DATE_AS_STRING.valueToTree(data);
        notShown(notes, dropHeldOut(tree, "evalCaseId", splits.splitsOf(idsOf(tree, "evalCaseId"))));
        return tree;
    }

    private Object result(ReadEvalArgs args) {
        Object data = dataOf(tests.getResultDetail(need(args.resultId(), "resultId")));
        if (splits == null) {
            return data;
        }
        JsonNode tree = JsonMappers.DATE_AS_STRING.valueToTree(data);
        JsonNode evalCaseId = tree.path("evalCaseId");
        EvalSplit split = evalCaseId.isInt()
                ? splits.splitsOf(List.of(evalCaseId.asInt())).get(evalCaseId.asInt()) : null;
        if (split == null) {
            throw splitUnknown();
        }
        if (split == EvalSplit.HELD_OUT) {
            throw heldOut();
        }
        return tree;
    }

    private Object caseHistory(ReadEvalArgs args) {
        Integer evalCaseId = need(args.evalCaseId(), "evalCaseId");
        if (splits != null && splits.splitsOf(List.of(evalCaseId)).get(evalCaseId) == EvalSplit.HELD_OUT) {
            throw heldOut();
        }
        return dataOf(tests.getCaseHistory(evalCaseId, args.limit() == null ? DEFAULT_HISTORY : args.limit()));
    }

    private Object classify(ToolState state, ReadEvalArgs args, Long universeId,
                            Map<String, Object> notes) {
        ClassifyAxis axis = axis(need(blankToNull(args.axis()), "axis"));
        Object data = dataOf(tests.classifyEvalCases(
                new EvalCaseClassifyRequest(universeId, readVersion(state, args), axis)));
        if (splits == null) {
            return data;
        }
        JsonNode tree = JsonMappers.DATE_AS_STRING.valueToTree(data);
        Map<Integer, EvalSplit> split = splits.splitsOf(classifiedIds(tree));
        int hidden = 0;
        Iterator<JsonNode> groups = tree.path("groups").iterator();
        while (groups.hasNext()) {
            JsonNode group = groups.next();
            JsonNode ids = group.path("evalCaseIds");
            int dropped = dropHeldOutInts(ids, split);
            hidden += dropped;
            if (dropped > 0 && group instanceof ObjectNode g) {
                g.put("testCount", ids.size());
                if (ids.isEmpty()) {
                    groups.remove();
                }
            }
        }
        if (tree.path("evalCaseIdToGroupKey") instanceof ObjectNode byId) {
            List<String> keys = new ArrayList<>();
            byId.fieldNames().forEachRemaining(keys::add);
            keys.stream().filter(key -> split.get(Integer.valueOf(key)) != EvalSplit.TRAIN)
                    .forEach(byId::remove);
        }
        notShown(notes, hidden);
        return tree;
    }

    private Object slReferences(ToolState state, ReadEvalArgs args) {
        Map<Integer, List<String>> predSqls = predSqls(args.predSqls());
        if (splits != null) {
            Set<Integer> named = new LinkedHashSet<>();
            if (args.evalCaseIds() != null) {
                named.addAll(args.evalCaseIds());
            }
            if (predSqls != null) {
                named.addAll(predSqls.keySet());
            }
            if (splits.splitsOf(named).containsValue(EvalSplit.HELD_OUT)) {
                throw heldOut();
            }
        }
        return dataOf(tests.getEvalCaseSlReferences(new EvalCaseSlReferencesRequest(readVersion(state, args),
                args.evalCaseIds(), predSqls, args.draftSqls())));
    }

    private Object reach(ToolState state, ReadEvalArgs args, Map<String, Object> notes) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.NOT_CONFIGURED, "No Version is set for this conversation.");
        }
        String table = blankToNull(args.table());
        String column = blankToNull(args.column());
        if ((table == null) != (column == null)) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    "view reach takes table and column together, or neither for the Branch's change");
        }
        Object data = table == null ? dataOf(tests.reachOfBranchChange(versionId))
                : dataOf(tests.reachOfColumn(versionId, table, column));
        if (splits == null) {
            return data;
        }
        JsonNode tree = JsonMappers.DATE_AS_STRING.valueToTree(data);
        JsonNode ids = tree.path("evalCaseIds");
        List<Integer> asked = new ArrayList<>();
        ids.forEach(id -> asked.add(id.asInt()));
        notShown(notes, dropHeldOutInts(ids, splits.splitsOf(asked)));
        return tree;
    }

    // ── 인자 ──

    private Long readVersion(ToolState state, ReadEvalArgs args) {
        Long versionId = args.versionId() != null ? args.versionId() : state.getVersionId();
        if (versionId == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.NOT_CONFIGURED,
                    "No Version is set for this conversation; name one with versionId.");
        }
        return versionId;
    }

    private <T> T need(T value, String field) {
        return ReadToolResponse.require(view, field, value);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static ClassifyAxis axis(String value) {
        try {
            return ClassifyAxis.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    "axis `" + value + "` is not one of " + Arrays.toString(ClassifyAxis.values()));
        }
    }

    // 화면 주소와 같은 이름으로 싣는다 — 컨트롤러가 그 이름으로 읽는다(EvalCaseSearch#of).
    private static MultiValueMap<String, String> search(ReadEvalArgs args) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        put(params, "q", args.q());
        put(params, "searchIn", args.searchIn());
        put(params, "evalCaseIds", args.evalCaseRange());
        put(params, "by", args.by());
        put(params, "table", args.table());
        put(params, "column", args.column());
        if (args.group() != null) {
            params.put("group", new ArrayList<>(args.group()));
        }
        if (Boolean.TRUE.equals(args.changed())) {
            params.add("changed", "1");
        }
        if (args.runId() != null) {
            params.add("run", String.valueOf(args.runId()));
        }
        return params;
    }

    private static void put(MultiValueMap<String, String> params, String key, String value) {
        if (blankToNull(value) != null) {
            params.add(key, value);
        }
    }

    // JSON 객체의 키로 온 id 는 글자다.
    private static Map<Integer, List<String>> predSqls(Map<String, List<String>> given) {
        if (given == null) {
            return null;
        }
        Map<Integer, List<String>> out = new LinkedHashMap<>();
        given.forEach((evalCaseId, sqls) -> {
            try {
                out.put(Integer.valueOf(evalCaseId.strip()), sqls);
            } catch (NumberFormatException e) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                        "predSqls keys are Eval Case ids; `" + evalCaseId + "` is not one");
            }
        });
        return out;
    }

    // ── heldOut ──

    private static ReadToolResponse.Rejected heldOut() {
        return new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "That Eval Case is heldOut: where Eval "
                + "tools stand its details are not shown, only its share of the counts in view status.");
    }

    private static ReadToolResponse.Rejected splitUnknown() {
        return new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "That result's Eval Case is deleted, so "
                + "whether it was heldOut cannot be told: where Eval tools stand its details are not shown.");
    }

    private static void notShown(Map<String, Object> notes, int hidden) {
        if (hidden > 0) {
            notes.put("heldOutNotShown", hidden);
        }
    }

    private static List<Integer> idsOf(JsonNode rows, String field) {
        List<Integer> ids = new ArrayList<>();
        for (JsonNode row : rows) {
            if (row.path(field).isInt()) {
                ids.add(row.path(field).asInt());
            }
        }
        return ids;
    }

    private static List<Integer> classifiedIds(JsonNode tree) {
        List<Integer> ids = new ArrayList<>();
        for (JsonNode group : tree.path("groups")) {
            group.path("evalCaseIds").forEach(id -> ids.add(id.asInt()));
        }
        return ids;
    }

    /**
     * train 으로 확인된 행만 남긴다 — id 가 비었거나 쪽을 찾지 못한 행은 heldOut 이었을 수 있다.
     *
     * @return 뺀 행 수
     */
    private static int dropHeldOut(JsonNode rows, String field, Map<Integer, EvalSplit> split) {
        int dropped = 0;
        for (Iterator<JsonNode> it = rows.iterator(); it.hasNext(); ) {
            JsonNode id = it.next().path(field);
            if (!id.isInt() || split.get(id.asInt()) != EvalSplit.TRAIN) {
                it.remove();
                dropped++;
            }
        }
        return dropped;
    }

    private static int dropHeldOutInts(JsonNode ids, Map<Integer, EvalSplit> split) {
        int dropped = 0;
        if (ids instanceof ArrayNode) {
            for (Iterator<JsonNode> it = ids.iterator(); it.hasNext(); ) {
                if (split.get(it.next().asInt()) != EvalSplit.TRAIN) {
                    it.remove();
                    dropped++;
                }
            }
        }
        return dropped;
    }
}
