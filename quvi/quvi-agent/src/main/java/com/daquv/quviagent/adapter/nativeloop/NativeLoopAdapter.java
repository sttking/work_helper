package com.daquv.quviagent.adapter.nativeloop;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.apps.ReportMoves;
import com.daquv.quviagent.relay.AuditLogAccess;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolFiles;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.relay.WorkspaceToolFiles;
import com.daquv.quviagent.ops.DesktopLogTools;
import com.daquv.quviagent.ops.OperationTools;
import com.daquv.quviagent.trigger.TriggerTools;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.llm.TurnModels;
import com.daquv.quviagent.runtime.tool.webpage.WebPages;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.toolscreen.TurnToolScreens;
import lombok.extern.slf4j.Slf4j;

/**
 * 자체 루프({@code nativeloop}) 어댑터 — 제공자 계층의 LLM 으로 도구 호출 루프를 agent 프로세스 안에서 돌린다. 도구는
 * 세션을 열 때 받은 MCP 서버들에서 턴마다 {@code tools/list} 로 발견한다.
 *
 * <p>서버가 {@code instructions} 와 Skills 확장으로 내놓는 Semantic Context 도 같은 서버에서 읽어 싣는다 — 턴 시작에
 * 서버가 알린 유효 시간이 지났을 때만 다시 읽는다. Orchestrator 의 memory·skill(조직·개인)은 quring 이 쥐고 턴마다 읽는다.
 *
 * <p>계약: 턴마다 그 턴을 일으킨 사람의 {@link McpClient} 를 만든다 — 한 사람의 토큰이 다른 사람의 턴에 섞이지 않는다. 도구
 * 호출은 그 클라이언트를 감싼 릴레이의 게이트로만 나간다.
 */
@Slf4j
public final class NativeLoopAdapter implements OrchestratorAdapter {

    public static final String ID = "nativeloop";

    // 압축은 복사해 온 것을 쓰고 usage 는 호출 합계다. subagents 는 내장 도구 delegate 다. 셸은 프로세스가 아닌 해석기다.
    private static final Capabilities CAPABILITIES = new Capabilities(true, true, true, true,
            true, false, true, true, false, false, "interpreter");

    private final Supplier<LlmClient> llm;
    private final NativeLoopSettings settings;
    private final Function<McpEntry, McpClient> mcpFactory;
    private final Relay relay;
    private final Clock clock;
    private final SessionStore store;
    private final WebSearch webSearch;
    // null 이면 FetchWeb 을 내놓지 않는다.
    private final WebPages webPages;
    // 사람 → 그 사람에게 그림 첨부가 열렸는가(하한선과 배포 설정).
    private final BiPredicate<String, Long> imageAttachments;
    // 이 사람이 System Admin 인가 — 모델이 없어 끝난 턴이 어느 길을 알릴지 가른다.
    private final Predicate<String> systemAdmin;
    private final TurnCustomContext.Source customContext;
    // null 이면 memory·skill 편집 도구를 내놓지 않는다.
    private final OrchestratorContextEdits contextEdits;
    private final TurnModels turnModels;
    // 턴의 사람·대화의 Universe → 그 사람에게 적용되는 Group 이 도구에 건 것.
    private final BiFunction<String, Long, ToolRules> toolRules;
    // null 이면 quring 의 Audit Log 를 읽는 도구를 내놓지 않는다.
    private final AuditLogAccess auditLog;
    private final AppSaves appSaves;
    // null 이면 보고서를 앱으로 옮기는 도구를 내놓지 않는다.
    private final ReportMoves reportMoves;
    // null 이면 앱을 파일로 내보내고 가져오는 도구를 내놓지 않는다.
    private final AppTransfers appTransfers;
    // null 이면 Conversation Trigger·끝난 턴 읽기 도구를 내놓지 않는다.
    private final TriggerTools triggerTools;
    // null 이면 quring 자신의 로그·턴 이력·상태를 읽는 도구를 내놓지 않는다.
    private final OperationTools operationTools;
    // null 이면 그 사람의 데스크톱 앱 로그를 읽는 도구를 내놓지 않는다.
    private final DesktopLogTools desktopLogs;
    // null 이면 화면의 설정·운영을 읽고 고치는 영역 도구를 내놓지 않는다.
    private final AreaTools areaTools;
    // null 이면 Tool Screen 이 붙는 일이 없다 — 도구의 결과는 모두 지금 모습대로 선다.
    private final TurnToolScreens toolScreens;

    public NativeLoopAdapter(LlmClient llm, NativeLoopSettings settings) {
        this(llm, settings, new Relay());
    }

    public NativeLoopAdapter(LlmClient llm, NativeLoopSettings settings, Relay relay) {
        this(llm, settings, relay, NativeLoopAdapter::clientOf);
    }

    // 서버가 쓰기를 사람에게 묻는 것은 session 없는 revision 의 요청뿐이다.
    private static McpClient clientOf(McpEntry entry) {
        return HttpMcpClient.stateless(entry.name(), entry.listed(), entry.token(), entry.route());
    }

    /** @param store 대화 기록을 두는 곳 — 도구 서버에는 session 없이 붙는다 */
    public NativeLoopAdapter(LlmClient llm, NativeLoopSettings settings, Relay relay, SessionStore store) {
        this(llm, settings, relay, NativeLoopAdapter::clientOf,
                Clock.systemUTC(), store);
    }

    public NativeLoopAdapter(LlmClient llm, NativeLoopSettings settings, Function<McpEntry, McpClient> mcpFactory) {
        this(llm, settings, new Relay(), mcpFactory);
    }

    public NativeLoopAdapter(LlmClient llm, NativeLoopSettings settings, Relay relay,
                             Function<McpEntry, McpClient> mcpFactory) {
        this(llm, settings, relay, mcpFactory, Clock.systemUTC());
    }

    /** @param clock 서버가 알린 Semantic Context 의 유효 시간({@code ttlMs})을 재는 시계 */
    public NativeLoopAdapter(LlmClient llm, NativeLoopSettings settings, Relay relay,
                             Function<McpEntry, McpClient> mcpFactory, Clock clock) {
        this(llm, settings, relay, mcpFactory, clock, null);
    }

    /** @param store 대화 기록을 두는 곳. null 이면 기록을 메모리에만 두고 이어 열면 빈 대화로 시작한다 */
    public NativeLoopAdapter(LlmClient llm, NativeLoopSettings settings, Relay relay,
                             Function<McpEntry, McpClient> mcpFactory, Clock clock, SessionStore store) {
        this(() -> llm, settings, relay, mcpFactory, clock, store);
    }

    /** @param llm LLM 호출마다 부른다 — 자격 파일이 바뀌었으면 다음 호출부터 새 키의 client 를 준다 */
    public NativeLoopAdapter(Supplier<LlmClient> llm, NativeLoopSettings settings, Relay relay, SessionStore store) {
        this(llm, settings, relay, NativeLoopAdapter::clientOf,
                Clock.systemUTC(), store);
    }

    /** @param llm LLM 호출마다 부른다 — 자격 파일이 바뀌었으면 다음 호출부터 새 키의 client 를 준다 */
    public NativeLoopAdapter(Supplier<LlmClient> llm, NativeLoopSettings settings, Relay relay,
                             Function<McpEntry, McpClient> mcpFactory, Clock clock, SessionStore store) {
        this(llm, settings, relay, mcpFactory, clock, store, null, null, (person, universe) -> true, person -> false,
                TurnCustomContext.Source.NONE, null,
                TurnModels.DEPLOYMENT_ONLY, (person, universe) -> ToolRules.NONE, null, null, null, null, null, null, null, null, null);
    }

    private NativeLoopAdapter(Supplier<LlmClient> llm, NativeLoopSettings settings, Relay relay,
                              Function<McpEntry, McpClient> mcpFactory, Clock clock, SessionStore store,
                              WebSearch webSearch, WebPages webPages, BiPredicate<String, Long> imageAttachments,
                              Predicate<String> systemAdmin,
                              TurnCustomContext.Source customContext, OrchestratorContextEdits contextEdits,
                              TurnModels turnModels, BiFunction<String, Long, ToolRules> toolRules,
                              AuditLogAccess auditLog, TriggerTools triggerTools, OperationTools operationTools,
                              DesktopLogTools desktopLogs,
                              AppSaves appSaves, ReportMoves reportMoves,
                              AppTransfers appTransfers, AreaTools areaTools,
                              TurnToolScreens toolScreens) {
        this.toolScreens = toolScreens;
        this.areaTools = areaTools;
        this.appTransfers = appTransfers;
        this.appSaves = appSaves;
        this.reportMoves = reportMoves;
        this.auditLog = auditLog;
        this.triggerTools = triggerTools;
        this.operationTools = operationTools;
        this.desktopLogs = desktopLogs;
        this.turnModels = turnModels;
        this.toolRules = toolRules;
        this.customContext = customContext;
        this.contextEdits = contextEdits;
        this.webSearch = webSearch;
        this.webPages = webPages;
        this.imageAttachments = imageAttachments;
        this.systemAdmin = systemAdmin;
        this.store = store;
        this.clock = clock;
        this.llm = llm;
        this.settings = settings == null ? NativeLoopSettings.DEFAULT : settings;
        this.relay = relay;
        this.mcpFactory = mcpFactory;
    }

    /** @param webSearch null 이면 {@code SearchWeb} 을 내놓지 않는다 */
    public NativeLoopAdapter withWebSearch(WebSearch webSearch) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param webPages {@code FetchWeb} 이 페이지를 받는 길 — 웹 검색이 켜져 있는 동안만 내놓는다. null 이면 내놓지 않는다 */
    public NativeLoopAdapter withWebPages(WebPages webPages) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /**
     * @param imageAttachments 그 대화가 선 Universe 에서 이 사람에게 그림 첨부가 열렸는가 — 닫힌 사람은 작성란이 그림을 받지 않고, 이미 올라온 그림도
     *                         {@code view} 가 모델에 보이지 않는다(CW-I20). 작성란만 막으면 다른 길로 올린 그림이 간다
     */
    public NativeLoopAdapter withImageAttachments(BiPredicate<String, Long> imageAttachments) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param systemAdmin 이 사람이 System Admin 인가 — 모델이 하나도 없으면 System Admin 에게는 등록하는 길을, 다른 사람에게는 관리자에게 알리라고 답한다 */
    public NativeLoopAdapter withSystemAdmin(Predicate<String> systemAdmin) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param customContext 턴마다 그 턴을 연 사람에게 실릴 조직·개인 memory·skill 을 읽는 곳 */
    public NativeLoopAdapter withCustomContext(TurnCustomContext.Source customContext) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param contextEdits 턴을 연 사람이 조직·개인 memory·skill 을 읽고 고치는 도구의 길 — null 이면 그 도구를 내놓지 않는다 */
    public NativeLoopAdapter withContextEdits(OrchestratorContextEdits contextEdits) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param toolRules 턴의 사람과 대화의 Universe 로, 그 사람에게 적용되는 Group 이 끄거나 묻게 한 도구 */
    public NativeLoopAdapter withToolRules(BiFunction<String, Long, ToolRules> toolRules) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param auditLog 턴을 연 사람이 quring 의 Audit Log 를 읽는 도구의 길 — null 이면 그 도구를 내놓지 않는다 */
    public NativeLoopAdapter withAuditLog(AuditLogAccess auditLog) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param appSaves 사람이 연 턴에서 Canvas 의 초안을 그 사람의 앱으로 저장하는 도구의 길 — null 이면 그 도구를 내놓지 않는다 */
    public NativeLoopAdapter withAppSaves(AppSaves appSaves) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param reportMoves 사람이 연 턴에서 그 사람의 보고서를 앱으로 옮기는 도구의 길 — null 이면 그 도구를 내놓지 않는다 */
    public NativeLoopAdapter withReportMoves(ReportMoves reportMoves) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param appTransfers 사람이 연 턴에서 그 사람의 앱을 파일로 내보내고 파일을 앱으로 가져오는 도구의 길 — null 이면 그 도구를 내놓지 않는다 */
    public NativeLoopAdapter withAppTransfers(AppTransfers appTransfers) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param triggerTools 사람이 연 턴에 서는 Conversation Trigger·끝난 턴 읽기 도구 — null 이면 내놓지 않는다 */
    public NativeLoopAdapter withTriggerTools(TriggerTools triggerTools) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param operationTools System Admin 의 턴에 서는 quring 자신의 로그·턴 이력·운영 상태 도구 — null 이면 내놓지 않는다 */
    public NativeLoopAdapter withOperationTools(OperationTools operationTools) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param desktopLogs 그 턴을 연 사람의 데스크톱 앱 로그를 읽는 도구 — null 이면 내놓지 않는다 */
    public NativeLoopAdapter withDesktopLogs(DesktopLogTools desktopLogs) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param areaTools 화면의 설정·운영을 읽고 확인 카드로 고치는 도구 — null 이면 내놓지 않는다 */
    public NativeLoopAdapter withAreaTools(AreaTools areaTools) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param toolScreens Tool Screen 이 붙은 도구의 결과를 화면이 그리도록 두는 곳 — null 이면 두지 않는다 */
    public NativeLoopAdapter withToolScreens(TurnToolScreens toolScreens) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    /** @param turnModels 대화가 어느 모델로 도는지 — 배포의 등록·Group 의 좁힘·사람의 선택을 거쳐 정한다 */
    public NativeLoopAdapter withTurnModels(TurnModels turnModels) {
        return new NativeLoopAdapter(llm, settings, relay, mcpFactory, clock, store, webSearch, webPages, imageAttachments,
                systemAdmin, customContext, contextEdits, turnModels, toolRules, auditLog, triggerTools, operationTools, desktopLogs,
                appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }

    // 읽지 못하면 받지 않는 것으로 본다 — 자격 없음·모델 창 조회 실패가 작성란을 깨지 않는다. 대화 밖에서는 그 사람이 지금 고르면 답할
    // 모델(계정의 기본, 없으면 배포의 기본)을 본다.
    @Override
    public boolean takesImages(String person, Long universeId) {
        if (!imageAttachments.test(person, universeId)) {
            return false;
        }
        try {
            return turnModels.forPerson(person, llm).get().supportsImageInputWithoutWaiting();
        } catch (RuntimeException e) {
            log.warn("모델이 그림을 받는지 읽지 못해 받지 않는 것으로 본다: {}", e.toString());
            return false;
        }
    }

    @Override
    public boolean admitsImages(String person, Long universeId) {
        return imageAttachments.test(person, universeId);
    }

    @Override
    public boolean webSearch() {
        return webSearch != null && webSearch.on();
    }

    @Override
    public boolean webFetch() {
        return webPages != null && webSearch();
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Capabilities capabilities() {
        return CAPABILITIES;
    }

    // 턴이 시작할 때 물러난 Workflow 가 있으면 저장소에서 대화를 다시 짓는다(NativeLoopSession#reloadHistory) — 저장소가 없으면 메모리뿐이다.
    @Override
    public boolean rebuildsHistory() {
        return store != null;
    }

    @Override
    public OrchestratorSession open(OpenRequest request) {
        String sessionId = request.orchestratorSessionId().orElseGet(() -> UUID.randomUUID().toString());
        List<LlmMessage> restored = List.of();
        String cutOffWorkflowId = null;
        if (store != null) {
            // 대화 기록은 DB 의 항목 로그가 가진다 — 같은 세션이면 모델이 받던 메시지를 그대로 되살린다.
            SessionStore.Opened opened = store.open(request.sessionId(),
                    request.orchestratorSessionId().orElse(null), ID, request.owner());
            sessionId = opened.orchestratorSessionId();
            restored = opened.messages();
            cutOffWorkflowId = opened.cutOffWorkflowId();
        }
        // 게이트는 턴마다 그 턴을 일으킨 사람의 토큰으로 짓는다 — 소유자의 토큰을 다른 사람의 턴에 돌려쓰지 않는다. 붙은 서버는
        // 모두 같은 길로 묶인다(McpServerSet).
        McpServerSet.LastLists lastLists = new McpServerSet.LastLists();
        Function<String, ToolGate> gateFor = person -> {
            String initiator = person == null ? request.owner() : person;
            ToolRules rules = toolRules.apply(initiator, request.universeId()).owning(request.servers(), initiator);
            List<McpServerSet.Member> members = request.servers().stream().filter(server -> rules.meets(server.name()))
                    .map(server -> server.forPerson(person, request.owner()))
                    .map(entry -> entry.member(mcpFactory.apply(entry)))
                    .toList();
            // 작업 공간은 대화를 연 사람의 것이다 — 다른 참가자의 턴은 파일을 들이지도 내보내지도 못한다(hasWorkspace 와 같은 판정).
            Workspace workspace = request.workspace();
            ToolFiles files = workspace != null && workspace.isAvailable()
                    && (initiator == null || initiator.equals(workspace.userId()))
                    ? new WorkspaceToolFiles(workspace.files(), workspace.userId(), request.sessionId()) : null;
            return relay.gate(initiator, request.sessionId(), McpServerSet.of(members, lastLists),
                    rules, files);
        };
        // 대화가 고른 모델과 생각 수준으로 돈다 — 요약 호출과 서브에이전트도 같은 모델로 돈다.
        Supplier<LlmClient> turnLlm = turnModels.forConversation(request.owner(), request.universeId(),
                request.setup().model(), request.setup().effort(), llm);
        return new NativeLoopSession(sessionId, request, turnLlm, settings, gateFor, clock, store, restored,
                cutOffWorkflowId, webSearch, webPages, imageAttachments, systemAdmin, customContext, contextEdits, auditLog,
                triggerTools, operationTools, desktopLogs, appSaves, reportMoves, appTransfers, areaTools, toolScreens);
    }
}
