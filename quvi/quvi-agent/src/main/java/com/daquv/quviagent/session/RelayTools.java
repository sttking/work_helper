package com.daquv.quviagent.session;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.apps.ReportConversions;
import com.daquv.quviagent.apps.ReportMoves;
import com.daquv.quviagent.areas.AreaFiles;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.ops.DesktopLogTools;
import com.daquv.quviagent.pccall.PcCameraTool;
import com.daquv.quviagent.pccall.PcFileTools;
import com.daquv.quviagent.pccall.PcShellTool;
import com.daquv.quviagent.pccall.ReadPcFilesTool;
import com.daquv.quviagent.ops.OperationTools;
import com.daquv.quviagent.relay.AuditLogAccess;
import com.daquv.quviagent.relay.BuiltinTools;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.sandbox.NotBrought;
import com.daquv.quviagent.settings.ChatSurfaceFloors;
import com.daquv.quviagent.trigger.TriggerTools;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.subagent.DelegateTool;
import com.daquv.quviagent.runtime.tool.DeclaredArguments;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.webpage.WebPages;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.runtime.tool.BashTool;
import com.daquv.quviagent.runtime.tool.ProductSkills;
import com.daquv.quviagent.runtime.tool.ResultTables;
import com.daquv.quviagent.runtime.tool.SaveResultToFileTool;
import com.daquv.quviagent.runtime.tool.FetchWebTool;
import com.daquv.quviagent.runtime.tool.SearchWebTool;
import com.daquv.quviagent.runtime.tool.SkillTool;
import com.daquv.quviagent.runtime.tool.WriteFileTool;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.apps.DeleteMovedReportTool;
import com.daquv.quviagent.runtime.tool.apps.ExportAppTool;
import com.daquv.quviagent.runtime.tool.apps.ImportAppTool;
import com.daquv.quviagent.runtime.tool.apps.ListAppReportVersionsTool;
import com.daquv.quviagent.runtime.tool.apps.LoadAppReportVersionTool;
import com.daquv.quviagent.runtime.tool.audit.ReadAgentAuditLogTool;
import com.daquv.quviagent.runtime.tool.canvas.ControlCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.LoadFromCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.LookAtCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.OpenInCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.SaveAsAppTool;
import com.daquv.quviagent.runtime.tool.context.AddContextTool;
import com.daquv.quviagent.runtime.tool.context.DeleteContextTool;
import com.daquv.quviagent.runtime.tool.context.EditContextTool;
import com.daquv.quviagent.runtime.tool.context.GetContextTool;
import com.daquv.quviagent.runtime.tool.context.ListContextsTool;

import lombok.extern.slf4j.Slf4j;

/**
 * 한 턴이 릴레이로 내는 quring 에만 있는 도구 — 자체 루프의 도구함에서 오케스트레이터가 자기 도구로 이미 하는 것(셸·파일·검색·서브에이전트·계획·
 * 질문)을 뺀 나머지다(AGH-I31). 같은 도구를 같은 생성자로 짓는다: 보는 것도 쓰는 것도 그 턴을 연 사람의 것이고, 쓰기는 확인 카드를 승인한 뒤에만
 * 한다. Group 이 끈 도구는 내지 않는다.
 *
 * <p>계약: {@link #specs} 를 부를 때마다 그 사람의 역할로 다시 짓는다 — 도구의 판정은 역할이 바뀌면 달라진다. 부르는 쪽({@link #call})은 마지막으로 낸
 * 목록 안에서만 부른다.
 */
@Slf4j
final class RelayTools implements BuiltinTools {

    /** 이 배포가 가진 도구의 길들 — 없는 것은 null 이고 그 도구는 내지 않는다. */
    record Services(OrchestratorContextEdits contextEdits, AuditLogAccess auditLog, OperationTools operationTools,
                    DesktopLogTools desktopLogs,
                    AreaTools areaTools, AppSaves appSaves, ReportMoves reportMoves, AppTransfers appTransfers,
                    TriggerTools triggerTools,
                    Predicate<String> systemAdmin, BiPredicate<String, Long> imageAttachments, long canvasLookWaitMs,
                    long canvasControlWaitMs, int canvasControlMaxSteps, int saveResultMaxRows, WebSearch webSearch, WebPages webPages,
                    TurnCustomContext.Source customContext) {
    }

    // 모델의 창을 모르는 오케스트레이터에게 운영 도구가 한 번에 싣는 글자 — 자체 루프가 창을 읽지 못할 때의 몫과 같다.
    private static final int OPERATION_BUDGET_CHARS = 20_000;

    private final Services services;
    private final String person;
    private final Long universe;
    private final ZoneId zone;
    private final ToolGate gate;
    private final Supplier<WorkflowControl> control;
    private final Workspace workspace;
    private final String sessionId;
    private final Predicate<String> off;
    private final Predicate<String> groupOff;
    private final SessionTools.Offer sessionTools;
    private final Function<List<ProductSkills.Skill>, OrchestratorInstructions.Built> context;
    private final Supplier<List<NotBrought>> pullFiles;
    private final Runnable pushFiles;
    private final boolean appScreen;
    private final PcFileTools.Turn pcFiles;
    private volatile OrchestratorInstructions.Built contextOf;
    private volatile Built built;
    // quring 의 도구가 낸 그림 — 그 호출의 답을 싣는 쪽이 바로 꺼내 간다.
    private final Map<String, McpCallResult.Image> images = new ConcurrentHashMap<>();
    private volatile Base base;

    private record Built(List<McpToolSpec> specs, List<ToolHandler> handlers) {

        Map<String, Object> schemaOf(String name) {
            return specs.stream().filter(s -> s.name().equals(name)).findFirst().map(McpToolSpec::inputSchema).orElse(null);
        }
    }

    /** 지식이 필요 없는 도구들과, 제품 skill 이 쓸 수 있는지 가르는 이 턴의 도구 이름. */
    private record Base(List<ToolDefinition> defs, List<ToolHandler> handlers, Set<String> attached) {
    }

    // 작업 공간의 파일을 읽거나 쓰는 도구 — 오케스트레이터가 컨테이너에 쓴 것을 부르기 전에 가져오고, 도구가 쓴 것은 부른 뒤에 컨테이너로 보낸다.
    private static final Set<String> FILE_TOOLS = Set.of(WriteFileTool.NAME, SaveResultToFileTool.NAME, OpenInCanvasTool.NAME,
            LoadFromCanvasTool.NAME, LookAtCanvasTool.NAME, SaveAsAppTool.NAME, LoadAppReportVersionTool.NAME,
            ExportAppTool.NAME, ImportAppTool.NAME, EditSessionsTool.NAME, SendRoomMessageTool.NAME,
            EditRoomTool.NAME, FetchWebTool.NAME, ReadPcFilesTool.NAME, PcCameraTool.NAME, PcShellTool.NAME);
    // 있는 파일 하나를 이름으로 여는 도구와 그 이름을 받는 인자.
    private static final Map<String, String> OPENS_A_FILE = Map.of(OpenInCanvasTool.NAME, "name", LookAtCanvasTool.NAME, "name",
            SaveAsAppTool.NAME, "page");
    private static final String OUTPUTS = com.daquv.quviagent.workspace.Workspace.OUTPUT_DIR + "/";
    // 오케스트레이터가 자기 도구로도 하는 일 가운데 배포나 Group 이 끌 수 있는 것 — 자기 도구 이름으로는 어댑터마다 한 곳의 표가 옮긴다.
    private static final List<String> ALSO_OWN = List.of(SearchWebTool.NAME, BashTool.NAME, DelegateTool.NAME);
    // 오케스트레이터가 자기 셸로 가진다고 보는 도구 — 제품 skill 이 부르는 셸을 쓸 수 있게 한다(Claude Code 의 셸은 같은 이름이다).
    private static final String ORCHESTRATOR_SHELL = BashTool.NAME;

    RelayTools(Services services, String person, Long universe, ZoneId zone, ToolGate gate,
               Supplier<WorkflowControl> control, Workspace workspace, String sessionId,
               Predicate<String> off, Predicate<String> groupOff, SessionTools.Offer sessionTools, Function<List<ProductSkills.Skill>, OrchestratorInstructions.Built> context,
               Supplier<List<NotBrought>> pullFiles, Runnable pushFiles) {
        this(services, person, universe, zone, gate, control, workspace, sessionId, off, groupOff, sessionTools, context,
                pullFiles, pushFiles, false);
    }

    /** @param appScreen 이 턴을 연 화면이 저장된 앱을 띄워 두고 그 동작을 불러 준다 */
    RelayTools(Services services, String person, Long universe, ZoneId zone, ToolGate gate,
               Supplier<WorkflowControl> control, Workspace workspace, String sessionId,
               Predicate<String> off, Predicate<String> groupOff, SessionTools.Offer sessionTools, Function<List<ProductSkills.Skill>, OrchestratorInstructions.Built> context,
               Supplier<List<NotBrought>> pullFiles, Runnable pushFiles, boolean appScreen) {
        this.appScreen = appScreen;
        this.context = context;
        this.pullFiles = pullFiles;
        this.pushFiles = pushFiles;
        this.services = services;
        this.person = person;
        this.universe = universe;
        this.zone = zone;
        this.gate = gate;
        this.control = control;
        this.workspace = workspace == null ? Workspace.none() : workspace.inTurnOf(person);
        this.sessionId = sessionId;
        this.off = off;
        this.groupOff = groupOff;
        this.sessionTools = sessionTools;
        this.pcFiles = services.desktopLogs() == null ? PcFileTools.Turn.NONE : services.desktopLogs().files().turn(person, sessionId,
                this.workspace.isAvailable() ? this.workspace.files() : null, zone, off,
                (at, toolCallId, tool, image) -> keepImage(at, toolCallId, image));
    }

    @Override
    public boolean showsImages() {
        return services.imageAttachments().test(person, universe == null ? ChatSurfaceFloors.NO_UNIVERSE : universe);
    }

    @Override
    public List<McpCallResult.Image> takeImages(String toolCallId) {
        McpCallResult.Image image = images.remove(toolCallId);
        return image == null ? List.of() : List.of(image);
    }

    private boolean keepImage(WorkflowControl control, String toolCallId, McpCallResult.Image image) {
        if (!showsImages()) {
            return false;
        }
        images.put(toolCallId, image);
        return true;
    }

    // 대화가 도구를 골라 좁힌 것(toolsOnly)은 자기 도구에 걸지 않는다 — 고를 수 있는 이름에 오케스트레이터 자신의 도구가 없다.
    @Override
    public Set<String> ownToolsOff() {
        Set<String> names = new LinkedHashSet<>();
        // 자기 도구는 부를 때마다 사람에게 물을 자리가 없다 — Group 이 먼저 묻게 한 것도 끈다. 찾기와 주소 열기는 quring 의 도구가 물으며 대신한다.
        ALSO_OWN.stream().filter(name -> groupOff.test(name) || gate.asksFirst(name)).forEach(names::add);
        // 백엔드가 MCP 도구면 검색은 배포가 정한 그 서비스로만 나간다 — 자기 검색 대신 SearchWeb 을 낸다.
        if (!searches() || searchBackendTool() != null) {
            names.add(SearchWebTool.NAME);
        }
        if (opensPagesHere() || gate.asksFirst(FetchWebTool.NAME)) {
            names.add(FetchWebTool.NAME);
        }
        // 그림 첨부가 닫힌 사람의 턴에서는 작업 공간에 이미 있는 그림도 자기 도구로 열지 못한다(SBX-I9).
        if (!showsImages()) {
            names.add(WorkflowToken.VIEW);
        }
        return names;
    }

    // PC 파일을 읽은 대화와 이 턴에 읽을 수 있는 대화, Group 이 찾기나 주소 열기를 먼저 묻게 한 턴은 주소를 여기서 연다 — 오케스트레이터가 자기 도구로 여는 주소는 사람에게 물을 자리가 없고
    // (PCF-I14), 자기 도구는 턴이 시작한 뒤에는 끌 수 없다. 자기 검색이 꺼진 대화에서는 주소를 여는 자기 도구도 꺼져 있다.
    private boolean opensPagesHere() {
        return services.webPages() != null && searches() && searchBackendTool() == null
                && (pcFiles.reads() || gate.hasReadPcFiles() || gate.asksFirst(FetchWebTool.NAME) || gate.asksFirst(SearchWebTool.NAME));
    }

    private boolean searchesHere() {
        return searchBackendTool() != null || searches() && gate.asksFirst(SearchWebTool.NAME);
    }

    @Override
    public boolean hides(String servedTool) {
        return servedTool.equals(searchBackendTool());
    }

    private boolean searches() {
        return services.webSearch() != null && services.webSearch().on();
    }

    private String searchBackendTool() {
        return searches() ? services.webSearch().mcpTool() : null;
    }

    @Override
    public List<McpToolSpec> specs() {
        base = null;
        Built now = build();
        built = now;
        return now.specs();
    }

    @Override
    public String instructions() {
        String text = turnContext().text();
        return sessionTools == null || sessionTools.instructions().isBlank() ? text
                : text + "\n\n" + sessionTools.instructions();
    }

    @Override
    public String preamble() {
        return sessionTools == null ? "" : sessionTools.preamble();
    }

    // 오케스트레이터가 이 턴에 만나는 것 — 붙은 서버의 도구와 quring 의 도구. 오케스트레이터 자신의 도구는 여기 없다.
    private Set<String> offeredNames() {
        Set<String> names = new LinkedHashSet<>();
        Built now = built;
        if (now != null) {
            now.specs().forEach(s -> names.add(s.name()));
        }
        servedTools().stream().filter(t -> !off.test(t.name()) && !hides(t.name())).forEach(t -> names.add(t.name()));
        return names;
    }

    // 지시와 skill 은 한 턴에 한 번 읽는다 — 도는 턴의 지시는 고정이다.
    private OrchestratorInstructions.Built turnContext() {
        OrchestratorInstructions.Built read = contextOf;
        if (read == null) {
            synchronized (this) {
                read = contextOf;
                if (read == null) {
                    Set<String> attached = base().attached();
                    read = context.apply(ProductSkills.ALL.stream().filter(p -> p.usableWith(attached)).toList());
                    contextOf = read;
                }
            }
        }
        return read;
    }

    @Override
    public boolean offers(String name) {
        Built now = built != null ? built : (built = build());
        return now.specs().stream().anyMatch(s -> s.name().equals(name));
    }

    @Override
    public String call(String toolCallId, String name, Map<String, Object> arguments) {
        Built now = built != null ? built : (built = build());
        WorkflowControl turn = control.get();
        for (ToolHandler handler : now.handlers()) {
            if (!handler.canHandle(name)) {
                continue;
            }
            String refused = handler.judgesUndeclaredArguments(name) ? null
                    : DeclaredArguments.refusal(name, now.schemaOf(name), arguments);
            if (refused != null) {
                return refused;
            }
            boolean files = FILE_TOOLS.contains(name);
            try {
                Map<String, Object> given = arguments == null ? Map.of() : arguments;
                Callable<String> run = () -> {
                    if (files) {
                        String left = leftBehind(name, given, pullFiles.get());
                        if (left != null) {
                            return left;
                        }
                    }
                    String result = handler.execute(turn, toolCallId, name, given);
                    if (files) {
                        pushFiles.run();
                    }
                    return result;
                };
                return gate.asksFirst(name) ? gate.askFirstThenRun(turn, toolCallId, name, given, run) : run.call();
            } catch (Exception e) {
                if (turn.isCancelled()) {
                    return ToolResponse.error(ToolResponse.INTERRUPTED, turn.stopCause().interrupted());
                }
                log.warn("tool {} failed: {}", name, e.toString());
                return ToolResponse.error(ToolResponse.INTERNAL_ERROR, "The tool failed: " + e.getMessage());
            }
        }
        return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "No handler for tool '" + name + "'.");
    }

    // 셸에는 보이지만 작업 공간에 없는 파일이다 — 없다고 하면 모델이 같은 파일을 다시 쓴다. 작업 공간에 앞 판이 있어도 그것을 열지 않는다.
    private static String leftBehind(String tool, Map<String, Object> arguments, List<NotBrought> files) {
        String argument = OPENS_A_FILE.get(tool);
        if (argument == null || arguments == null || !(arguments.get(argument) instanceof String asked)) {
            return null;
        }
        String name = asked.strip();
        return files.stream().filter(file -> file.name() != null
                        && (file.name().equals(name) || file.name().equals(OUTPUTS + name)))
                .findFirst().map(file -> ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "'" + name + "' is in the sandbox but "
                        + "did not reach the workspace, so it can neither be opened nor attached. " + file.note()
                        + " Tell the person, or make it fit and try again.")).orElse(null);
    }

    // ===== 조립 — 자체 루프의 도구함과 같은 생성자들 =====

    private Base base() {
        Base now = base;
        if (now == null) {
            synchronized (this) {
                now = base;
                if (now == null) {
                    now = buildBase();
                    base = now;
                }
            }
        }
        return now;
    }

    private Built build() {
        Base now = base();
        List<ToolDefinition> defs = new ArrayList<>(now.defs());
        List<ToolHandler> handlers = new ArrayList<>(now.handlers());
        OrchestratorInstructions.Built read = turnContext();
        if (!read.products().isEmpty() || !read.held().isEmpty() || !read.served().isEmpty()) {
            defs.add(SkillTool.definition());
            handlers.add(new SkillTool(gate, read.products(), read.held(), read.served(), (turn, name) -> {
                Long marketItemId = read.market().get(name);
                if (marketItemId != null) {
                    services.customContext().used(person, turn.workflowId(), List.of(marketItemId));
                }
            }));
        }
        if (services.triggerTools() != null && person != null) {
            defs.addAll(services.triggerTools().definitions());
            handlers.addAll(services.triggerTools().handlers(person, universe, sessionId, gate, zone,
                    read.loadable()));
        }
        if (sessionTools != null) {
            defs.addAll(sessionTools.definitions());
            handlers.addAll(sessionTools.handlers(this::offeredNames, gate));
        }
        defs.removeIf(d -> off.test(d.getName()));
        List<McpToolSpec> specs = defs.stream().map(d -> new McpToolSpec(d.getName(), d.getDescription(), d.getParameters()))
                .toList();
        return new Built(specs, List.copyOf(handlers));
    }

    private Base buildBase() {
        List<ToolDefinition> defs = new ArrayList<>();
        List<ToolHandler> handlers = new ArrayList<>();
        if (services.contextEdits() != null) {
            defs.addAll(List.of(ListContextsTool.definition(), GetContextTool.definition(), AddContextTool.definition(),
                    EditContextTool.definition(), DeleteContextTool.definition()));
            handlers.add(new ListContextsTool(services.contextEdits(), person, universe));
            handlers.add(new GetContextTool(services.contextEdits(), person, universe));
            handlers.add(new AddContextTool(services.contextEdits(), person, universe, gate));
            handlers.add(new EditContextTool(services.contextEdits(), person, universe, gate));
            handlers.add(new DeleteContextTool(services.contextEdits(), person, universe, gate));
            if (services.areaTools() != null && services.areaTools().offersOn(SettingBundle.CONTEXT, person)) {
                mountContextAreas(defs, handlers);
            }
        }
        if (readsAuditLog()) {
            defs.add(ReadAgentAuditLogTool.definition());
            handlers.add(new ReadAgentAuditLogTool(services.auditLog(), person, zone));
        }
        if (services.desktopLogs() != null && person != null) {
            defs.addAll(DesktopLogTools.definitions());
            handlers.addAll(services.desktopLogs().handlers(person, sessionId, () -> OPERATION_BUDGET_CHARS));
            defs.addAll(pcFiles.definitions());
            handlers.addAll(pcFiles.handlers());
        }
        if (services.operationTools() != null && isSystemAdmin()) {
            defs.addAll(services.operationTools().definitions());
            handlers.addAll(services.operationTools().handlers(person, services.systemAdmin(), zone,
                    () -> OPERATION_BUDGET_CHARS));
        }
        if (services.areaTools() != null && person != null) {
            defs.addAll(services.areaTools().definitions(person));
            handlers.addAll(services.areaTools().handlers(person, gate, areaFiles()));
        }
        if (searchesHere()) {
            defs.add(SearchWebTool.definition());
            handlers.add(new SearchWebTool(gate, services.webSearch()));
        }
        if (opensPagesHere()) {
            boolean files = workspace.isAvailable();
            defs.add(FetchWebTool.definition());
            handlers.add(new FetchWebTool(gate, services.webPages(), services.webSearch()::on, files ? workspace.files() : null,
                    files ? workspace.userId() : null, sessionId, () -> OPERATION_BUDGET_CHARS));
        }
        List<McpToolSpec> served = servedTools();
        if (workspace.isAvailable()) {
            addFilesCanvasAndApps(defs, handlers, served);
        }
        if (appScreen) {
            defs.add(ControlCanvasTool.appDefinition(services.canvasControlMaxSteps()));
            handlers.add(ControlCanvasTool.forApp(services.canvasControlWaitMs(), services.canvasControlMaxSteps()));
        }
        if (services.reportMoves() != null && person != null
                && served.stream().anyMatch(t -> ReportMoves.LIST.equals(t.name()))) {
            defs.add(DeleteMovedReportTool.definition());
            handlers.add(new DeleteMovedReportTool(person, services.reportMoves(), gate));
        }
        defs.removeIf(d -> off.test(d.getName()));
        Set<String> attached = new LinkedHashSet<>();
        defs.forEach(d -> attached.add(d.getName()));
        served.stream().filter(t -> !off.test(t.name())).forEach(t -> attached.add(t.name()));
        if (!groupOff.test(ORCHESTRATOR_SHELL) && !gate.asksFirst(ORCHESTRATOR_SHELL)) {
            attached.add(ORCHESTRATOR_SHELL);
        }
        if (services.triggerTools() != null && person != null) {
            attached.addAll(TriggerTools.NAMES);
        }
        return new Base(defs, handlers, attached);
    }

    // 붙은 서버의 도구 — 동의가 없거나 읽지 못하면 없는 것으로 본다. 결과 행을 내는 도구가 있어야 파일 도구가 그 행을 쓸 수 있다.
    private List<McpToolSpec> servedTools() {
        try {
            return gate.listTools();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    // WriteFile 은 오케스트레이터가 쓰지 못하는 파일(xlsx·docx·pptx, 양식 채우기)과 .html 에 Data Endpoint 행을 끼우는 일을 하고, 글 파일은
    // 오케스트레이터의 셸이 쓴다고 거절한다 — 겹치는 일이 아니라 quring 에만 있는 일이라 낸다. 결과 표를 파일로 저장하는 도구도 같다.
    private void addFilesCanvasAndApps(List<ToolDefinition> defs, List<ToolHandler> handlers, List<McpToolSpec> served) {
        var files = workspace.files();
        WriteFileTool.DataAccess data = WriteFileTool.DataAccess.of(gate, served, off, services.saveResultMaxRows());
        defs.add(WriteFileTool.definition(data));
        handlers.add(new WriteFileTool(files, workspace.userId(), sessionId, data));
        String pageTool = ResultTables.pageTool(served.stream()
                .filter(t -> !off.test(t.name()) && !gate.ofOwnServer(t.name())).toList());
        if (pageTool != null) {
            defs.add(SaveResultToFileTool.definition());
            handlers.add(new SaveResultToFileTool(gate, pageTool, files, workspace.userId(), sessionId,
                    services.saveResultMaxRows()));
        }
        defs.addAll(List.of(OpenInCanvasTool.definition(), LoadFromCanvasTool.definition(), LookAtCanvasTool.definition()));
        handlers.add(new OpenInCanvasTool(files, workspace.userId(), sessionId, services.canvasControlWaitMs()));
        handlers.add(new LoadFromCanvasTool(files, workspace.userId(), sessionId, services.canvasControlWaitMs()));
        handlers.add(new LookAtCanvasTool(files, workspace.userId(), sessionId, services.canvasLookWaitMs(), this::keepImage));
        // 앱을 띄운 화면이 연 턴에서는 같은 이름의 도구가 그 앱에게 간다.
        if (!appScreen) {
            defs.add(ControlCanvasTool.definition(services.canvasControlMaxSteps()));
            handlers.add(new ControlCanvasTool(services.canvasControlWaitMs(), services.canvasControlMaxSteps()));
        }
        if (services.appSaves() != null && person != null) {
            defs.addAll(List.of(SaveAsAppTool.definition(), ListAppReportVersionsTool.definition(),
                    LoadAppReportVersionTool.definition()));
            handlers.add(new SaveAsAppTool(files, person, sessionId, services.appSaves(), gate));
            handlers.add(new ListAppReportVersionsTool(person, services.appSaves()));
            handlers.add(new LoadAppReportVersionTool(files, person, sessionId, services.appSaves()));
        }
        if (services.appTransfers() != null && person != null) {
            defs.addAll(List.of(ExportAppTool.definition(), ImportAppTool.definition()));
            ReportConversions.DataSurface surface = ReportConversions.DataSurface.over(gate);
            handlers.add(new ExportAppTool(files, person, sessionId, services.appTransfers(), surface));
            handlers.add(new ImportAppTool(files, person, sessionId, services.appTransfers(), gate));
        }
    }

    // 이 화면의 다른 영역(개인 항목의 켜고 끄기·commit, Approval Request, 다른 사람의 항목, 가져오기)은 새 도구 없이 그 화면의 읽기·쓰기 도구의
    // area 인자다.
    private void mountContextAreas(List<ToolDefinition> defs, List<ToolHandler> handlers) {
        AreaTools areas = services.areaTools();
        SettingBundle bundle = SettingBundle.CONTEXT;
        for (int i = 0; i < defs.size(); i++) {
            ToolDefinition d = defs.get(i);
            if (bundle.readTool().equals(d.getName())) {
                defs.set(i, areas.mountRead(d, bundle));
            } else if (bundle.editTool().equals(d.getName())) {
                defs.set(i, areas.mountEdit(d, bundle));
            }
        }
        for (int i = 0; i < handlers.size(); i++) {
            ToolHandler h = handlers.get(i);
            if (h instanceof ListContextsTool) {
                handlers.set(i, areas.mountRead(h, bundle, person));
            } else if (h instanceof EditContextTool) {
                handlers.set(i, areas.mountEdit(h, bundle, person, gate, areaFiles()));
            }
        }
    }

    // 대화에 올라온 파일을 읽는 길 — 작업 공간이 있는 턴에만 있다. 영역이 파일을 받는 일(가져오기)이 쓴다.
    private AreaFiles areaFiles() {
        if (!workspace.isAvailable() || person == null) {
            return null;
        }
        return (name, maxBytes) -> {
            try {
                Optional<Path> path = workspace.files().resolve(person, sessionId, name.strip());
                if (path.isEmpty() || !Files.isRegularFile(path.get())) {
                    throw SettingRefusal.invalid("'" + name + "' is not in this conversation — take the name from ls.");
                }
                if (Files.size(path.get()) > maxBytes) {
                    throw SettingRefusal.invalid("'" + name + "' is larger than " + maxBytes + " bytes.");
                }
                return Files.readAllBytes(path.get());
            } catch (IOException e) {
                throw SettingRefusal.invalid("Could not read '" + name + "': " + workspace.files().failureReason(e));
            }
        };
    }

    private boolean readsAuditLog() {
        if (services.auditLog() == null || person == null) {
            return false;
        }
        try {
            return services.auditLog().reads(person);
        } catch (RuntimeException e) {
            log.warn("whether {} reads the Audit Log could not be read — the tool is not offered: {}", person, e.toString());
            return false;
        }
    }

    private boolean isSystemAdmin() {
        try {
            return person != null && services.systemAdmin().test(person);
        } catch (RuntimeException e) {
            log.warn("사람의 역할을 읽지 못해 System Admin 이 아닌 것으로 본다: {}", e.toString());
            return false;
        }
    }
}
