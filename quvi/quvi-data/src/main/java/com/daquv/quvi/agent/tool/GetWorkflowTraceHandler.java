package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.GetWorkflowTraceArgs;
import com.daquv.quvi.dto.trace.WorkflowTraceDto;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.trace.TraceReading;
import com.daquv.quvi.service.workflow.AfterTurnNodes;
import com.daquv.quvi.service.agent.NodeEffort;
import com.daquv.quvi.service.workflow.GenerationInput;
import com.daquv.quvi.service.workflow.GenerationView;
import com.daquv.quvi.service.workflow.TraceNodeNames;
import com.daquv.quvi.service.workflow.TurnRecords;
import com.daquv.quvi.service.workflow.WorkflowProfileRecorder;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * getWorkflowTrace — workflow 한 건이 기록한 Node 와 Generation 을 시작 순서대로 전부 싣는다. 반복 Node 를 줄이거나
 * 이름으로 골라 빼지 않는다 — 좁히는 것은 읽는 이가 인자로 고를 때뿐이고(기본은 전부), 고른 값이 범위를 벗어나면
 * 보정하지 않고 거절한다. 읽는 인자(아래 {@code readsBodies})가 하나도 없으면 본문 없이 좌표·소요시간·SQL 시도만 준다.
 *
 * <p><b>한 호출이 싣는 양은 모델 창의 몫이다</b>({@link ReadBudget}) — 개수가 아니라 글자로 잰다. Generation 은 입력을
 * 항목(systemPrompt · tools · messages[i] · output)으로 나눠 이 순서로 담다가 예산에 못 드는 항목 앞에서 멈추고
 * {@code next} 로 이어 읽을 자리를 준다. 첫 항목 하나가 예산을 넘으면 어느 종류든 그 안에서 예산만큼 끊는다 — 끊어도
 * 원문에 닿는 길이 남아야 한다. systemPrompt 와 본문이 대부분인 메시지는 글을, tool 정의·output·tool call 이 대부분인
 * 메시지는 JSON 글을 끊는다({@code text} + {@code cut}).
 *
 * <p>{@code prompt.messages=new} 는 같은 루프의 직전 Generation 과 글자까지 같은 앞부분 메시지만 뺀다({@code reused}).
 * 어느 Generation 이 "마지막" 인지에 기대지 않으므로 진행 중인 workflow 에서도 내용이 바뀌지 않는다.
 *
 * <p><b>범위 판정은 운영자 화면과 같은 자리를 탄다</b>({@link TraceReadService}) — 이 도구가 내주는 것이 prompt·messages·
 * 결과 전량이라 표면 중 가장 넓은데, 목록에만 범위를 걸면 workflowId 하나로 그 문이 그대로 열린다.
 */
@Slf4j
public class GetWorkflowTraceHandler extends AbstractToolHandler<ToolState, GetWorkflowTraceArgs> {

    static final String MESSAGES_NEW = "new";
    static final String MESSAGES_ALL = "all";
    static final String MESSAGES_NONE = "none";
    static final List<String> MESSAGES_MODES = List.of(MESSAGES_NEW, MESSAGES_ALL, MESSAGES_NONE);

    static final String PART_PROMPT = "prompt";
    static final String PART_OUTPUT = "output";
    static final List<String> PARTS = List.of(PART_PROMPT, PART_OUTPUT);

    static final List<String> ROLES = List.of("system", "user", "assistant", "tool");
    static final List<String> OUTPUT_FIELDS = List.of("finishReason", "thinking", "content", "toolCalls");

    static final String INCLUDE_SYSTEM_PROMPT = "systemPrompt";
    static final String INCLUDE_TOOL_DEFINITIONS = "toolDefinitions";
    static final List<String> INCLUDES = List.of(INCLUDE_SYSTEM_PROMPT, INCLUDE_TOOL_DEFINITIONS);

    /** 대화 압축 node — 이유와 크기가 node state 에 있다. */
    static final String COMPACT_NODE_NAME = "contextCompact";
    static final String SCHEMA_LINKING_NODE_NAME = NodeType.SCHEMA_LINKING.getNodeName();

    private static final String ITEM_SYSTEM_PROMPT = "systemPrompt";
    private static final String ITEM_TOOLS = "tools";
    private static final String ITEM_OUTPUT = "output";
    private static final Pattern ITEM = Pattern.compile("^(systemPrompt|tools|output|messages\\[(\\d+)\\])$");

    // index 의 llmCalls 순서와 read 가 resume 으로 이어 걷는 순서가 같아야 한 호출의 next 가 다음 호출에서 같은 곳을 가리킨다
    private static final Comparator<Generation> GENERATION_ORDER = Comparator.comparing(Generation::getGenerationStart,
            Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(Generation::getId);

    static final String TRACE_VIEW = "trace";

    private final WorkflowTraceReader workflowTraceReader;
    private final TraceReadService traceReadService;
    private final ReadBudget fallbackBudget;
    private final WorkflowTraceViews screenViews;

    /** @param fallbackBudget turn 시작에 모델의 예산이 정해지지 않은 호출(MCP 등)이 쓰는 예산(fallback 창) */
    public GetWorkflowTraceHandler(WorkflowTraceReader workflowTraceReader,
            TraceReadService traceReadService, ReadBudget fallbackBudget) {
        this(workflowTraceReader, traceReadService, fallbackBudget, null);
    }

    /** @param screenViews null 이면 view timeline·result·state·record·llmCall·vocs 를 거절한다 */
    public GetWorkflowTraceHandler(WorkflowTraceReader workflowTraceReader,
            TraceReadService traceReadService, ReadBudget fallbackBudget, WorkflowTraceViews screenViews) {
        super(GetWorkflowTraceArgs.class);
        this.workflowTraceReader = workflowTraceReader;
        this.traceReadService = traceReadService;
        this.fallbackBudget = fallbackBudget;
        this.screenViews = screenViews;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.GET_WORKFLOW_TRACE.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, GetWorkflowTraceArgs args) throws Exception {
        if (args.workflowId() == null || args.workflowId().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'workflowId' is required");
        }
        String workflowId = args.workflowId().trim();

        String view = args.view() == null || args.view().isBlank() ? TRACE_VIEW : args.view().trim();
        if (!TRACE_VIEW.equals(view)) {
            ReadBudget budget = state.getReadBudget() != null ? state.getReadBudget() : fallbackBudget;
            return screenView(view, workflowId, args, Math.max(ReadToolResponse.WINDOW, budget.chars()));
        }
        if (args.nodeId() != null || args.field() != null || args.byField() != null || args.offset() != null) {
            return invalid("'nodeId', 'field', 'byField' and 'offset' go only with the views state, record, llmCall "
                    + "and the windowed ones; this view reads bodies with 'node' and 'llmCalls'");
        }

        GetWorkflowTraceArgs.Prompt prompt = args.prompt();
        String rawMessages = prompt == null ? null : prompt.messages();
        String mode = rawMessages == null || rawMessages.isBlank() ? MESSAGES_NEW : rawMessages.trim();
        if (!MESSAGES_MODES.contains(mode)) {
            return invalid("'prompt.messages' takes only " + MESSAGES_MODES + " (got '" + rawMessages + "')");
        }
        List<String> include = prompt == null || prompt.include() == null ? List.of() : prompt.include();
        for (String i : include) {
            if (!INCLUDES.contains(i)) {
                return invalid("'prompt.include' takes only " + INCLUDES + " (got '" + i + "')");
            }
        }
        List<String> roles = prompt == null || prompt.role() == null ? List.of() : prompt.role();
        String badRole = firstOutside(roles, ROLES);
        if (badRole != null) {
            return invalid("'prompt.role' takes only " + ROLES + " (got '" + badRole + "')");
        }
        List<String> outputFields = args.output() == null ? List.of() : args.output();
        String badField = firstOutside(outputFields, OUTPUT_FIELDS);
        if (badField != null) {
            return invalid("'output' takes only " + OUTPUT_FIELDS + " (got '" + badField + "')");
        }
        boolean partsGiven = args.parts() != null && !args.parts().isEmpty();
        List<String> parts = partsGiven ? args.parts() : PARTS;
        String badPart = firstOutside(parts, PARTS);
        if (badPart != null) {
            return invalid("'parts' takes only " + PARTS + " (got '" + badPart + "')");
        }
        if (prompt != null && !parts.contains(PART_PROMPT)) {
            return invalid("'prompt' narrows the prompt that 'parts' leaves out");
        }
        if (!outputFields.isEmpty() && !parts.contains(PART_OUTPUT)) {
            return invalid("'output' narrows the output that 'parts' leaves out");
        }
        if (!roles.isEmpty() && MESSAGES_NONE.equals(mode)) {
            return invalid("'prompt.role' narrows the messages that 'prompt.messages' returns — "
                    + "prompt.messages=none returns none");
        }
        Resume resume = parseResume(args.resume());
        if (resume != null && resume.error() != null) {
            return invalid(resume.error());
        }
        String nodeFilter = args.node() == null || args.node().isBlank() ? null : args.node().trim();
        List<String> llmCalls = args.llmCalls() == null ? List.of() : args.llmCalls();
        if (llmCalls.stream().anyMatch(g -> g == null || g.isBlank())) {
            return invalid("'llmCalls' takes ids from the index of a previous response");
        }
        boolean readsBodies = nodeFilter != null || !llmCalls.isEmpty() || partsGiven || prompt != null
                || !outputFields.isEmpty() || resume != null;

        String requesterId = state.getUserId();
        if (requesterId == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "userId is not set in AgentState");
        }
        Workflow workflow;
        try {
            workflow = traceReadService.authorizeWorkflowForAgent(requesterId, workflowId);
        } catch (BusinessException e) {
            if (e.getHttpStatus() == null || e.getHttpStatus().is5xxServerError()) {
                throw e;
            }
            // 없는 id 와 범위 밖 id 를 가른다 — 둘을 뭉치면 호출자가 오타를 고치다 시간을 버린다.
            return ToolResponse.error(
                    e.getHttpStatus() == HttpStatus.FORBIDDEN
                            ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT,
                    e.getMessage() + " (workflowId=" + workflowId + ")");
        }

        List<Node> nodes = ordered(workflowTraceReader.nodesOf(workflowId));
        TraceReadService.Spawn spawn = traceReadService.spawnForAgent(requesterId, workflowId);
        List<WorkflowTraceDto.ChildDto> subRuns = spawn == null ? List.of() : spawn.children();
        TraceReading reading = traceReadService.readingOf(workflow, nodes, subRuns);
        if (!readsBodies) {
            Map<String, Object> data = header(workflow, workflowId, nodes);
            putEffortPreset(data, workflow);
            putSpawn(data, spawn, reading);
            data.put("index", index(workflowId, nodes, true, reading));
            putRetrieval(data, workflowId, Boolean.TRUE.equals(args.retrieval()));
            data.put("bodies", "not included — pass node or llmCalls from index to read them");
            putRecordedTimings(data, workflowId, reading);
            putEmptyNote(data, nodes);
            return ToolResponse.success(data);
        }
        List<Node> matching = nodeFilter == null ? nodes : nodes.stream()
                .filter(n -> TraceNodeNames.baseName(n.getNodeName()).equalsIgnoreCase(nodeFilter)).toList();
        if (nodeFilter != null && matching.isEmpty() && !nodes.isEmpty()) {
            return invalid("No Node is named '" + nodeFilter + "' — this workflow recorded " + nodeNames(nodes));
        }
        Set<String> covered = new HashSet<>();
        matching.forEach(n -> n.getGenerations().forEach(g -> covered.add(g.getId())));
        List<String> unknown = llmCalls.stream().filter(g -> !covered.contains(g.trim())).toList();
        if (!unknown.isEmpty()) {
            return invalid("'llmCalls' " + unknown + " is not an LLM call of the Nodes this read covers"
                    + (nodeFilter == null ? "" : " (node '" + nodeFilter + "' narrows them)")
                    + " — index lists every id");
        }

        ReadBudget budget = state.getReadBudget() != null ? state.getReadBudget() : fallbackBudget;
        Reader reader = new Reader(workflowId, nodes, mode, include, budget.chars(),
                llmCalls.stream().map(String::trim).collect(Collectors.toSet()), Set.copyOf(roles), outputFields,
                parts.contains(PART_PROMPT), parts.contains(PART_OUTPUT));
        Page page = reader.read(matching, resume);
        if (page.error() != null) {
            return invalid(page.error());
        }

        Map<String, Object> data = header(workflow, workflowId, nodes);
        putEffortPreset(data, workflow);
        putSpawn(data, spawn, reading);
        data.put("matchedNodes", matching.size());
        if (resume == null) {
            putRetrieval(data, workflowId, Boolean.TRUE.equals(args.retrieval()));
        }
        if (resume == null) {
            data.put("index", index(workflowId, nodes, false, reading));
        }
        data.put("llmCalls", page.llmCalls());
        data.put("next", page.next());
        // 구간별 소요시간과 SQL 시도 전량 — 운영자 화면이 보는 것과 같은 기록이다. 이어 읽는 호출에는 또 싣지 않는다.
        if (resume == null) {
            putRecordedTimings(data, workflowId, reading);
        }
        putEmptyNote(data, nodes);
        return ToolResponse.success(data);
    }

    private String screenView(String view, String workflowId, GetWorkflowTraceArgs args, int window) {
        if (!WorkflowTraceViews.VIEWS.contains(view)) {
            return invalid("'view' takes only " + TRACE_VIEW + " and " + new TreeSet<>(WorkflowTraceViews.VIEWS)
                    + " (got '" + view + "')");
        }
        if (screenViews == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "view " + view + " is not available on this server.");
        }
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("view", args.view());
        given.put("workflowId", args.workflowId());
        given.put("node", args.node());
        given.put("llmCalls", args.llmCalls() == null || args.llmCalls().isEmpty() ? null : args.llmCalls());
        given.put("parts", args.parts());
        given.put("prompt", args.prompt());
        given.put("output", args.output());
        given.put("resume", args.resume());
        given.put("retrieval", args.retrieval());
        given.put("nodeId", args.nodeId());
        given.put("field", args.field());
        given.put("byField", args.byField());
        given.put("offset", args.offset());
        try {
            ReadToolResponse.rejectUntaken(view, given, WorkflowTraceViews.takes(view));
            return switch (view) {
                case WorkflowTraceViews.TIMELINE -> screenViews.timeline(workflowId, args.offset(), window);
                case WorkflowTraceViews.RESULT -> screenViews.result(workflowId, args.offset(), window);
                case WorkflowTraceViews.STATE -> screenViews.state(workflowId, stripped(args.nodeId()), args.offset(), window);
                case WorkflowTraceViews.RECORD -> screenViews.record(workflowId, stripped(args.field()), args.offset(), window);
                case WorkflowTraceViews.LLM_CALL -> {
                    List<String> calls = args.llmCalls() == null ? List.of() : args.llmCalls();
                    if (calls.size() != 1) {
                        yield invalid("view llmCall reads one LLM call: 'llmCalls' takes exactly one id from the index");
                    }
                    yield screenViews.llmCall(workflowId, stripped(calls.get(0)), Boolean.TRUE.equals(args.byField()),
                            args.offset(), window);
                }
                default -> screenViews.vocs(workflowId);
            };
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    private static String stripped(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String invalid(String message) {
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, message);
    }

    private static String firstOutside(List<String> values, List<String> allowed) {
        return values.stream().filter(v -> !allowed.contains(v)).findFirst().orElse(null);
    }

    private static Map<String, Object> header(Workflow workflow, String workflowId, List<Node> nodes) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("workflowId", workflowId);
        data.put("sessionId", workflow.getSessionId());
        data.put("userId", workflow.getUserId());
        data.put("workflowType", workflow.getWorkflowType());
        data.put("startedAt", workflow.getWorkflowStart());
        data.put("endedAt", workflow.getWorkflowEnd());
        data.put("status", workflow.getWorkflowStatus() != null ? workflow.getWorkflowStatus().name() : null);
        data.put("totalNodes", nodes.size());
        return data;
    }

    // 상세 화면이 부모 링크와 하위 발화 목록(각각 붙는 Node 아래 펼침)으로 보이는 것과 같은 사실이다 — 범위 판정도 같다.
    private static void putSpawn(Map<String, Object> data, TraceReadService.Spawn spawn, TraceReading reading) {
        if (spawn == null) {
            return;
        }
        if (spawn.parentWorkflowId() != null) {
            data.put("parentWorkflowId", spawn.parentWorkflowId());
        }
        if (spawn.children().isEmpty()) {
            return;
        }
        List<Map<String, Object>> subRuns = new ArrayList<>();
        for (WorkflowTraceDto.ChildDto child : spawn.children()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("workflowId", child.workflowId());
            row.put("status", child.workflowStatus());
            row.put("startedAt", child.workflowStart());
            row.put("endedAt", child.workflowEnd());
            row.put("question", child.inputQuestion());
            String owner = reading == null ? null : reading.subRunOwners().get(child.workflowId());
            if (owner != null) {
                row.put("nodeId", owner);
            }
            subRuns.add(row);
        }
        data.put("subRuns", subRuns);
    }

    // 화면의 머리와 같은 사실이다. 단계 이름만으로는 그 단계가 아무 node 도 바꾸지 않았는지 모른다 — nodeEfforts 의 byPreset 이 말한다.
    private void putEffortPreset(Map<String, Object> data, Workflow workflow) {
        if (workflow.getEffortPreset() == null) {
            return;
        }
        data.put("effortPreset", workflow.getEffortPreset());
        List<NodeEffort> nodeEfforts = traceReadService.nodeEffortsOf(workflow);
        if (nodeEfforts != null) {
            data.put("nodeEfforts", nodeEfforts);
        }
    }

    // Workflow 가 끝난 뒤에만 존재하므로(종단에 한 번 기록) 진행 중이면 그냥 빠진다.
    // sqlAttempts 의 각 시도에 quvi-data 의 판독(품은 Node·사용자가 받은 표의 결과 항목 번호)을 더하고, 답의 표가 된 결과 항목 번호와
    // 오류 turn 이면 실패 지점을 싣는다 —
    // 운영자 화면이 보는 것과 같은 판독이다.
    private void putRecordedTimings(Map<String, Object> data, String workflowId, TraceReading reading) {
        putJsonIfPresent(data, "profile", workflowId, WorkflowProfileRecorder.PROFILE_FIELD);
        putJsonIfPresent(data, "sqlAttempts", workflowId, WorkflowProfileRecorder.SQL_ATTEMPTS_FIELD);
        if (reading == null) {
            return;
        }
        if (data.get("sqlAttempts") instanceof JsonNode attempts && attempts.isArray()) {
            for (TraceReading.AttemptReading r : reading.attempts()) {
                if (r.index() <= attempts.size() && attempts.get(r.index() - 1) instanceof ObjectNode attempt) {
                    attempt.put("attempt", r.index());
                    if (r.nodeId() != null) {
                        attempt.put("nodeId", r.nodeId());
                    }
                    if (r.receivedItem() != null) {
                        attempt.put("receivedItem", r.receivedItem());
                    }
                }
            }
        }
        if (reading.answerItem() != null) {
            data.put("answerItem", reading.answerItem());
        }
        if (reading.failedAt() != null) {
            data.put("failedAt", reading.failedAt());
        }
    }

    private static void putEmptyNote(Map<String, Object> data, List<Node> nodes) {
        if (nodes.isEmpty()) {
            data.put("message", "This workflow has no Node rows yet — it may still be starting, or the run "
                    + "died before recording anything. status tells which.");
        } else if (nodes.stream().allMatch(n -> n.getGenerations().isEmpty())) {
            data.put("message", "This turn made no LLM call (for REPORT: saving, refreshing data, or previewing "
                    + "a SQL or period change), so there is no prompt or output to show. nodes lists what it ran "
                    + "with their status; if it failed, look the workflowId up with GetLog.");
        }
    }

    // ── 이어 읽기 ──

    /** {@code error} 가 null 이 아니면 잘못된 값이다. */
    private record Resume(String llmCallId, String item, int offset, String error) {}

    private static Resume parseResume(GetWorkflowTraceArgs.Resume raw) {
        if (raw == null) {
            return null;
        }
        if (raw.llmCallId() == null || raw.llmCallId().isBlank() || raw.item() == null) {
            return new Resume(null, null, 0, "'resume' needs llmCallId and item — pass the 'next' of the "
                    + "previous response, unchanged");
        }
        Matcher m = ITEM.matcher(raw.item());
        int offset = raw.offset() == null ? 0 : raw.offset();
        if (!m.matches() || offset < 0) {
            return new Resume(null, null, 0, "'resume' is not a 'next' of a previous response (item '" + raw.item()
                    + "', offset " + offset + ") — pass it unchanged");
        }
        return new Resume(raw.llmCallId().trim(), raw.item(), offset, null);
    }

    private record Page(List<Map<String, Object>> llmCalls, Map<String, Object> next, String error) {}

    // ── 한 호출의 읽기 ──

    private enum Kind { SYSTEM_PROMPT, TOOLS, MESSAGE, OUTPUT }

    /** 담는 단위. {@code index} 는 메시지일 때의 번호. */
    private record Item(Kind kind, String name, int index) {}

    private final class Reader {
        private final String workflowId;
        private final List<Node> allNodes;
        private final String mode;
        private final List<String> include;
        private final int budget;
        private final Set<String> llmCalls;
        private final Set<String> roles;
        private final List<String> outputFields;
        private final boolean withPrompt;
        private final boolean withOutput;
        private final Map<String, GenerationView> views = new HashMap<>();
        // 저장된 LLM 입력·출력은 모두에게 가림만 거쳤다 — 이 도구는 바깥 agent(MCP)에게도 나가므로 일반 사용자 판정으로
        // 마저 가린다(실행 상태와 같은 판정). 무엇을 가려야 할지 모르는 turn 이면 본문을 내지 않는다.
        private Map<String, String> maskValues;
        private boolean maskValuesLoaded;
        private int used;
        private int emittedItems;

        /** 비어 있는 {@code llmCalls}·{@code roles}·{@code outputFields} 는 좁히지 않는다. */
        Reader(String workflowId, List<Node> allNodes, String mode, List<String> include, int budget,
                Set<String> llmCalls, Set<String> roles, List<String> outputFields,
                boolean withPrompt, boolean withOutput) {
            this.workflowId = workflowId;
            this.allNodes = allNodes;
            this.mode = mode;
            this.include = include;
            this.budget = budget;
            this.llmCalls = llmCalls;
            this.roles = roles;
            this.outputFields = outputFields;
            this.withPrompt = withPrompt;
            this.withOutput = withOutput;
        }

        Page read(List<Node> matching, Resume resume) throws JsonProcessingException {
            List<Map<String, Object>> out = new ArrayList<>();
            Map<String, Object> next = null;
            boolean resumeFound = resume == null;
            boolean full = false;

            for (Node node : matching) {
                if (full) {
                    break;
                }
                List<Generation> recorded = node.getGenerations().stream()
                        .sorted(GENERATION_ORDER)
                        .toList();
                List<Generation> gens = llmCalls.isEmpty() ? recorded
                        : recorded.stream().filter(g -> llmCalls.contains(g.getId())).toList();
                for (Generation gen : gens) {
                    boolean resuming = !resumeFound && gen.getId().equals(resume.llmCallId());
                    if (!resumeFound && !resuming) {
                        continue;
                    }
                    GenerationView view = view(gen.getId());
                    GenerationView.Delta delta = view.deltaFrom(previousView(gen.getId(), node));
                    List<Item> items = itemsOf(view, delta);
                    int startItem = 0;
                    int startOffset = 0;
                    if (resuming) {
                        startItem = indexOf(items, resume.item());
                        if (startItem < 0) {
                            return new Page(List.of(), null, "'resume' points at " + resume.item() + " of "
                                    + gen.getId() + ", which this read does not include (prompt.messages=" + mode
                                    + (MESSAGES_NEW.equals(mode)
                                        ? ", which starts at messages[" + delta.reusedMessages() + "]" : "")
                                    + ") — pass the same node, llmCalls, parts, prompt and output as the call "
                                    + "that returned it");
                        }
                        startOffset = resume.offset();
                        resumeFound = true;
                    }
                    Map<String, Object> genOut = llmCallShell(node, gen, view, delta, resuming);
                    used += size(genOut);
                    boolean emittedHere = false;
                    for (int i = startItem; i < items.size(); i++) {
                        Item item = items.get(i);
                        int offset = i == startItem ? startOffset : 0;
                        Emit emit = emit(genOut, view, item, offset);
                        if (emit.error() != null) {
                            return new Page(List.of(), null, emit.error());
                        }
                        emittedHere |= emit.emitted();
                        if (emit.stoppedAt() != null) {
                            next = nextOf(gen.getId(), emit.stoppedAt().name(), emit.stoppedOffset());
                            full = true;
                            break;
                        }
                    }
                    // 항목 하나도 못 싣고 멈췄으면 이 Generation 은 다음 호출이 처음부터 싣는다.
                    if (emittedHere || !full) {
                        out.add(genOut);
                    }
                    if (full) {
                        break;
                    }
                }
            }
            if (!resumeFound) {
                return new Page(List.of(), null, "'resume' points at LLM call " + resume.llmCallId()
                        + ", which is not among the LLM calls this read covers — pass the same node and "
                        + "llmCalls as the call that returned it");
            }
            return new Page(out, next, null);
        }

        private GenerationView view(String generationId) {
            return views.computeIfAbsent(generationId, id -> masked(workflowTraceReader.viewOf(id)));
        }

        private GenerationView masked(GenerationView view) {
            if (!maskValuesLoaded) {
                maskValues = workflowTraceReader.maskValuesForDisplay(workflowId, false);
                maskValuesLoaded = true;
            }
            return view.forDisplay(maskValues);
        }

        /** 같은 base 이름 Node 들의 Generation 을 시작 순서로 늘어놓았을 때 바로 앞 것 — 필터와 상관없이 workflow 전체에서 정한다. */
        private GenerationView previousView(String generationId, Node owner) {
            List<String> chain = WorkflowTraceReader.generationChain(allNodes, TraceNodeNames.baseName(owner.getNodeName()));
            int at = chain.indexOf(generationId);
            return at > 0 ? view(chain.get(at - 1)) : null;
        }

        private List<Item> itemsOf(GenerationView view, GenerationView.Delta delta) {
            GenerationInput input = view.input();
            List<Item> items = new ArrayList<>();
            if (withPrompt && include.contains(INCLUDE_SYSTEM_PROMPT) && input.systemPrompt() != null) {
                items.add(new Item(Kind.SYSTEM_PROMPT, ITEM_SYSTEM_PROMPT, -1));
            }
            if (withPrompt && include.contains(INCLUDE_TOOL_DEFINITIONS) && !input.tools().isEmpty()) {
                items.add(new Item(Kind.TOOLS, ITEM_TOOLS, -1));
            }
            if (withPrompt && !MESSAGES_NONE.equals(mode)) {
                int from = MESSAGES_ALL.equals(mode) ? 0 : delta.reusedMessages();
                for (int i = from; i < input.messages().size(); i++) {
                    if (!roles.isEmpty() && !roles.contains(String.valueOf(input.messages().get(i).get("role")))) {
                        continue;
                    }
                    items.add(new Item(Kind.MESSAGE, "messages[" + i + "]", i));
                }
            }
            if (withOutput && view.output() != null) {
                items.add(new Item(Kind.OUTPUT, ITEM_OUTPUT, -1));
            }
            return items;
        }

        private static int indexOf(List<Item> items, String name) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).name().equals(name)) {
                    return i;
                }
            }
            return -1;
        }

        /** {@code stoppedAt} 이 있으면 예산이 찼다 — 그 항목이 이어 읽을 자리다. */
        private record Emit(boolean emitted, Item stoppedAt, int stoppedOffset, String error) {}

        private Emit emit(Map<String, Object> genOut, GenerationView view, Item item, int offset)
                throws JsonProcessingException {
            GenerationInput input = view.input();
            int remaining = budget - used;
            Object payload;
            String text;
            // raw: 끊을 때 항목의 JSON 글을 끊는다 — offset 도 그 글의 자리다.
            boolean raw;
            switch (item.kind()) {
                case SYSTEM_PROMPT -> { payload = input.systemPrompt(); text = input.systemPrompt(); raw = false; }
                case TOOLS -> {
                    payload = input.tools();
                    text = JsonMappers.DEFAULT.writeValueAsString(payload);
                    raw = true;
                }
                case MESSAGE -> {
                    Map<String, Object> message = input.messages().get(item.index());
                    payload = message;
                    Object content = message.get("content");
                    // 본문 밖(tool call 인자 등)이 몫의 절반을 넘는 메시지는 본문만 끊어서는 몫에 들지 않는다 — 메시지 JSON 을
                    // 끊는다. 함정: 이 판정이 offset 의 뜻을 정하므로 항목과 예산만 보고 정해야 한다(남은 양을 보면 이어 읽는
                    // 호출이 같은 offset 을 다른 글의 자리로 읽는다).
                    raw = !(content instanceof String s && size(message) - s.length() <= budget / 2);
                    text = raw ? JsonMappers.DEFAULT.writeValueAsString(message) : (String) content;
                }
                default -> {
                    payload = outputFields.isEmpty() ? view.output() : onlyOutputFields(view.output());
                    text = (String) payload;
                    raw = true;
                }
            }
            if (offset > text.length()) {
                return new Emit(false, null, 0, "'resume' offset " + offset + " is beyond " + item.name()
                        + " (" + text.length() + " chars)");
            }
            int overhead = Kind.MESSAGE == item.kind() && !raw ? size(payload) - text.length() : 0;
            int size = overhead + text.length() - offset;
            if (size <= remaining) {
                put(genOut, item, payload, raw, text, offset, text.length());
                used += size;
                emittedItems++;
                return new Emit(true, null, 0, null);
            }
            if (emittedItems > 0) {
                return new Emit(false, item, offset, null);
            }
            // 이 호출의 첫 항목이 예산을 넘는다 — 그 안에서 예산만큼 끊는다(적어도 한 글자는 나아간다).
            int take = Math.max(1, remaining - overhead);
            int end = Math.min(text.length(), offset + take);
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            if (end <= offset) {
                end = Math.min(text.length(), offset + 1);
            }
            put(genOut, item, payload, raw, text, offset, end);
            used += overhead + (end - offset);
            emittedItems++;
            return new Emit(true, item, end, null);
        }

        /** {@code [offset, end)} 가 {@code fullText} 전부가 아니면 그 조각을 {@code cut} 과 함께 싣는다. */
        @SuppressWarnings("unchecked")
        private void put(Map<String, Object> genOut, Item item, Object payload, boolean raw, String fullText,
                int offset, int end) {
            Map<String, Object> cut = null;
            if (offset > 0 || end < fullText.length()) {
                cut = new LinkedHashMap<>();
                cut.put("from", offset);
                cut.put("to", end);
                cut.put("of", fullText.length());
            }
            String part = fullText.substring(offset, end);
            Map<String, Object> prompt = (Map<String, Object>) genOut.get("prompt");
            switch (item.kind()) {
                case SYSTEM_PROMPT -> {
                    Map<String, Object> sp = (Map<String, Object>) prompt.get("systemPrompt");
                    sp.put("text", part);
                    if (cut != null) sp.put("cut", cut);
                }
                case TOOLS -> {
                    Map<String, Object> tools = (Map<String, Object>) prompt.get("tools");
                    if (cut == null) {
                        tools.put("definitions", payload);
                    } else {
                        tools.put("text", part);
                        tools.put("cut", cut);
                    }
                }
                case MESSAGE -> {
                    Map<String, Object> msg = new LinkedHashMap<>();
                    msg.put("index", item.index());
                    if (raw && cut != null) {
                        msg.put("text", part);
                    } else {
                        msg.putAll((Map<String, Object>) payload);
                        if (!raw) msg.put("content", part);
                    }
                    if (cut != null) msg.put("cut", cut);
                    ((List<Object>) ((Map<String, Object>) prompt.get("messages")).get("items")).add(msg);
                }
                default -> {
                    if (cut == null) {
                        genOut.put("output", parsedJson((String) payload));
                    } else {
                        Map<String, Object> output = new LinkedHashMap<>();
                        output.put("text", part);
                        output.put("cut", cut);
                        genOut.put("output", output);
                    }
                }
            }
        }

        /** 기록된 output 이 JSON 객체가 아니면 고를 필드가 없다 — 그대로 싣는다. */
        private String onlyOutputFields(String output) {
            if (output == null) {
                return null;
            }
            try {
                JsonNode tree = JsonMappers.DEFAULT.readTree(output);
                if (!(tree instanceof ObjectNode object)) {
                    return output;
                }
                ObjectNode picked = JsonMappers.DEFAULT.createObjectNode();
                object.fields().forEachRemaining(e -> {
                    if (outputFields.contains(e.getKey())) {
                        picked.set(e.getKey(), e.getValue());
                    }
                });
                return JsonMappers.DEFAULT.writeValueAsString(picked);
            } catch (JsonProcessingException e) {
                return output;
            }
        }

        private Map<String, Object> llmCallShell(Node node, Generation gen, GenerationView view,
                GenerationView.Delta delta, boolean continued) {
            GenerationInput input = view.input();
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("id", gen.getId());
            g.put("node", node.getNodeName());
            g.put("nodeId", node.getNodeId());
            g.put("model", gen.getModel());
            g.put("tokenUsage", parsedJson(gen.getTokenUsage()));
            g.put("format", view.format());
            if (continued) {
                g.put("continued", true);
            }
            if (COMPACT_NODE_NAME.equals(node.getNodeName())) {
                String state = workflowTraceReader.nodeStateForDisplay(workflowId, node.getNodeId(), false);
                if (state != null && !state.isBlank()) {
                    g.put("compaction", parsedJson(state));
                }
            }
            if (!withPrompt) {
                return g;
            }
            Map<String, Object> prompt = new LinkedHashMap<>();
            Map<String, Object> sp = new LinkedHashMap<>();
            sp.put("chars", input.systemPrompt() == null ? 0 : input.systemPrompt().length());
            sp.put("sameAsPrevious", delta.systemPromptSame());
            prompt.put("systemPrompt", sp);
            Map<String, Object> tools = new LinkedHashMap<>();
            tools.put("count", input.tools().size());
            tools.put("added", delta.toolsAdded());
            tools.put("removed", delta.toolsRemoved());
            prompt.put("tools", tools);
            if (input.toolChoice() != null) {
                prompt.put("toolChoice", input.toolChoice());
            }
            if (input.responseFormat() != null) {
                prompt.put("responseFormat", input.responseFormat());
            }
            Map<String, Object> msgs = new LinkedHashMap<>();
            msgs.put("total", input.messages().size());
            msgs.put("reused", delta.reusedMessages());
            msgs.put("items", new ArrayList<>());
            prompt.put("messages", msgs);
            g.put("prompt", prompt);
            return g;
        }
    }

    // ── 목록(index) ──

    /**
     * 좌표 — 필터와 상관없이 모든 Node. 읽을 곳을 고르는 데 쓴다. {@code detailed} 는 본문을 읽지 않고도 어디가 큰지·
     * 압축이 왜 돌았는지 보이게 Generation 의 토큰 사용량과 압축 Node 의 사유를 더한다.
     */
    private List<Map<String, Object>> index(String workflowId, List<Node> nodes, boolean detailed,
            TraceReading reading) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Node n : nodes) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("nodeId", n.getNodeId());
            row.put("node", n.getNodeName());
            row.put("status", n.getNodeStatus() != null ? n.getNodeStatus().name() : null);
            row.put("startedAt", n.getNodeStart());
            row.put("endedAt", n.getNodeEnd());
            // turn 이 답한 뒤 그 turn 을 읽은 호출 — 화면과 같은 판정(이름)이다. 시작 시각으로는 가를 수 없어 읽는 이에게 맡기지 않는다
            if (AfterTurnNodes.is(n.getNodeName())) {
                row.put("afterTurn", true);
            }
            if (detailed && COMPACT_NODE_NAME.equals(n.getNodeName())) {
                String state = workflowTraceReader.nodeStateForDisplay(workflowId, n.getNodeId(), false);
                if (state != null && !state.isBlank()) {
                    row.put("compaction", parsedJson(state));
                }
            }
            // 고른 Semantic Table 과 무엇이 골랐는지는 node state 에만 있다 — Decision Head 가 고르면 LLM 호출이 없어 열어 볼 본문도 없다
            if (SCHEMA_LINKING_NODE_NAME.equals(n.getNodeName())) {
                schemaLinkingOf(workflowTraceReader.nodeStateForDisplay(workflowId, n.getNodeId(), false), row);
            }
            List<Map<String, Object>> gens = new ArrayList<>();
            n.getGenerations().stream()
                    .sorted(GENERATION_ORDER)
                    .forEach(g -> {
                        Map<String, Object> gr = new LinkedHashMap<>();
                        gr.put("id", g.getId());
                        gr.put("model", g.getModel());
                        // 같은 Node 안에서 응답 오류로 버리고 다시 부른 호출 — 마지막 호출이 그 Node 의 것이다
                        if (reading != null && reading.discardedCallIds().contains(g.getId())) {
                            gr.put("discarded", true);
                        }
                        if (detailed) {
                            gr.put("tokenUsage", parsedJson(g.getTokenUsage()));
                        }
                        gens.add(gr);
                    });
            row.put("llmCalls", gens);
            out.add(row);
        }
        return out;
    }

    static void schemaLinkingOf(String state, Map<String, Object> row) {
        if (state == null || state.isBlank()) {
            return;
        }
        try {
            JsonNode json = JsonMappers.DEFAULT.readTree(state);
            if (json.has("selectedTables")) {
                row.put("selectedTables", json.get("selectedTables"));
            }
            if (json.has("decision")) {
                row.put("decision", json.get("decision"));
            }
        } catch (JsonProcessingException e) {
            // 읽지 못한 state 는 싣지 않는다 — 목록은 그대로 선다
        }
    }

    /** 검색 call 마다 무엇을 얼마나 실었고 누가 골랐는지 — 후보마다의 확률은 빼고 몇 개를 판정했는지만 싣는다. */
    static void retrievalOf(String state, Map<String, Object> row) {
        if (state == null || state.isBlank()) {
            return;
        }
        try {
            JsonNode calls = JsonMappers.DEFAULT.readTree(state).path("calls");
            if (!calls.isArray()) {
                return;
            }
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode call : calls) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("domain", call.path("domain").asText(null));
                c.put("site", call.path("site").asText(null));
                c.put("candidates", call.path("candidates").asInt());
                c.put("delivered", call.path("narrowed").asBoolean(false)
                        ? call.path("delivered").size() : call.path("candidates").asInt());
                JsonNode decision = call.path("decision");
                if (decision.isObject()) {
                    ObjectNode summary = ((ObjectNode) decision).deepCopy();
                    JsonNode probabilities = summary.remove("probabilities");
                    if (probabilities != null) {
                        summary.put("judged", probabilities.size());
                    }
                    c.put("decision", summary);
                }
                out.add(c);
            }
            row.put("calls", out);
        } catch (JsonProcessingException e) {
            // 읽지 못한 state 는 싣지 않는다 — 목록은 그대로 선다
        }
    }

    /**
     * 그 turn 의 Semantic Layer 검색 — 시도마다 기록 하나. Expression Linking 의 판정도 LLM 호출이 없어 이 기록에만 있다.
     * {@code whole} 이면 기록 전체(후보마다의 확률까지), 아니면 call 마다의 요약이다.
     */
    private void putRetrieval(Map<String, Object> data, String workflowId, boolean whole) {
        List<Object> out = new ArrayList<>();
        for (TurnRecords.Entry entry : workflowTraceReader.records(workflowId, TurnRecords.Kind.RETRIEVAL)) {
            String body = workflowTraceReader.recordForDisplay(workflowId, entry.field(), false);
            if (whole) {
                Object state = parsedJson(body);
                if (state != null) {
                    out.add(state);
                }
                continue;
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("recordedAt", entry.recordedAt());
            retrievalOf(body, summary);
            out.add(summary);
        }
        if (!out.isEmpty()) {
            data.put("retrieval", out);
        }
    }

    private static List<Map<String, Object>> nodeNames(List<Node> nodes) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Node n : nodes) {
            counts.merge(TraceNodeNames.baseName(n.getNodeName()), 1, Integer::sum);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        counts.forEach((name, runs) -> {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", name);
            e.put("runs", runs);
            out.add(e);
        });
        return out;
    }

    private static List<Node> ordered(List<Node> nodes) {
        return nodes.stream()
                .sorted(Comparator.comparing(Node::getNodeStart, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(Node::getNodeId))
                .toList();
    }

    // ── 값 ──

    private static Map<String, Object> nextOf(String llmCallId, String item, int offset) {
        Map<String, Object> next = new LinkedHashMap<>();
        next.put("llmCallId", llmCallId);
        next.put("item", item);
        next.put("offset", offset);
        return next;
    }

    private static int size(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof String s) {
            return s.length();
        }
        try {
            return JsonMappers.DEFAULT.writeValueAsString(value).length();
        } catch (JsonProcessingException e) {
            return String.valueOf(value).length();
        }
    }

    /** JSON 이면 파싱해서 싣는다 — 문자열로 넣으면 tool 응답 안에 이스케이프된 JSON 이 박혀 두 번 파싱하게 된다. */
    private static Object parsedJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readTree(raw);
        } catch (JsonProcessingException e) {
            return raw;
        }
    }

    private void putJsonIfPresent(Map<String, Object> data, String key, String workflowId, String fieldName) {
        String raw = workflowTraceReader.workflowText(workflowId, fieldName);
        if (raw == null || raw.isBlank()) {
            return;
        }
        try {
            data.put(key, JsonMappers.DEFAULT.readTree(raw));
        } catch (JsonProcessingException e) {
            log.warn("getWorkflowTrace: {} JSON 파싱 실패 (생략) - workflowId={}", fieldName, workflowId);
        }
    }
}
