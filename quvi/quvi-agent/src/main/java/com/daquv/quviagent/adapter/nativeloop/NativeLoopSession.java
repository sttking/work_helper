package com.daquv.quviagent.adapter.nativeloop;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.runtime.loop.UserInbox;
import com.daquv.quviagent.settings.ChatSurfaceFloors;
import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.areas.AreaFiles;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.StopCause;
import com.daquv.quviagent.adapter.WorkflowBusyException;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.customcontext.CustomContextBlock;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.common.ProviderWindowCache;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpListFailure;
import com.daquv.quviagent.mcp.McpPcUnreached;
import com.daquv.quviagent.mcp.McpContext;
import com.daquv.quviagent.mcp.McpSkill;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.apps.ReportConversions;
import com.daquv.quviagent.apps.ReportMoves;
import com.daquv.quviagent.relay.AuditLogAccess;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.compaction.FoldAhead;
import com.daquv.quviagent.runtime.compaction.LlmSummarizer;
import com.daquv.quviagent.runtime.llm.DecodingRuleXargs;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.runtime.loop.FollowUpQuestions;
import com.daquv.quviagent.runtime.loop.RecentWords;
import com.daquv.quviagent.runtime.loop.LoopBudget;
import com.daquv.quviagent.runtime.loop.SteerMailbox;
import com.daquv.quviagent.runtime.loop.ToolLoop;
import com.daquv.quviagent.runtime.llm.NoModelException;
import com.daquv.quviagent.runtime.llm.NoModelSentence;
import com.daquv.quviagent.runtime.loop.TurnFailures;
import com.daquv.quviagent.runtime.llm.LlmCacheKey;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.subagent.DelegateTool;
import com.daquv.quviagent.runtime.tool.AskUserQuestionTool;
import com.daquv.quviagent.runtime.tool.BashTool;
import com.daquv.quviagent.runtime.tool.CardToolHandler;
import com.daquv.quviagent.runtime.tool.McpToolHandler;
import com.daquv.quviagent.runtime.tool.ToolScreenHandler;
import com.daquv.quviagent.runtime.tool.ToolImages;
import com.daquv.quviagent.runtime.tool.ProductSkills;
import com.daquv.quviagent.runtime.tool.ResultTables;
import com.daquv.quviagent.runtime.tool.SaveResultToFileTool;
import com.daquv.quviagent.runtime.tool.SaveToolResultTool;
import com.daquv.quviagent.runtime.tool.FetchWebTool;
import com.daquv.quviagent.runtime.tool.SearchWebTool;
import com.daquv.quviagent.runtime.tool.SkillTool;
import com.daquv.quviagent.trigger.TriggerTools;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolDeferral;
import com.daquv.quviagent.runtime.tool.Toolbox;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.UpdatePlanTool;
import com.daquv.quviagent.runtime.tool.WriteFileTool;
import com.daquv.quviagent.ops.DesktopLogTools;
import com.daquv.quviagent.pccall.PcFileTools;
import com.daquv.quviagent.ops.OperationTools;
import com.daquv.quviagent.runtime.tool.audit.ReadAgentAuditLogTool;
import com.daquv.quviagent.runtime.tool.context.AddContextTool;
import com.daquv.quviagent.runtime.tool.context.DeleteContextTool;
import com.daquv.quviagent.runtime.tool.context.EditContextTool;
import com.daquv.quviagent.runtime.tool.context.GetContextTool;
import com.daquv.quviagent.runtime.tool.context.ListContextsTool;
import com.daquv.quviagent.runtime.tool.webpage.WebPages;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.runtime.tool.canvas.ControlCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.LoadFromCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.LookAtCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.OpenInCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.SaveAsAppTool;
import com.daquv.quviagent.runtime.tool.apps.DeleteMovedReportTool;
import com.daquv.quviagent.runtime.tool.apps.ExportAppTool;
import com.daquv.quviagent.runtime.tool.apps.ImportAppTool;
import com.daquv.quviagent.runtime.tool.apps.ListAppReportVersionsTool;
import com.daquv.quviagent.runtime.tool.apps.LoadAppReportVersionTool;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.toolscreen.TurnToolScreens;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.WorkspaceImages;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import java.util.Optional;

/**
 * {@code nativeloop} 세션 하나 — 대화 이력을 메모리에 들고 한 번에 턴 하나를 돌린다. 저장소가 있으면 항목을 DB 에 먼저 쓰고
 * 구독자에게 내며, 이력은 세션을 열 때 DB 의 항목 로그에서 되살린다(저장소가 없으면 메모리뿐이다).
 *
 * <p>턴 전환의 불변식: 턴이 끝날 때 우편함을 닫고 {@code running} 을 비우는 일은 {@code lock} 안에서 같이 하고
 * {@code WorkflowCompleted} 는 그 뒤에 낸다 — 그 이벤트를 본 호출자의 {@code say} 가 죽은 턴에 합류하지 않는다. 합류를 약속받고
 * 턴이 끝나기 전에 못 실린 말은 {@code COMPLETED} 로 끝난 턴이면 다음 턴으로 돌고, 중지·실패로 끝난 턴이면 돌리지 않고
 * 이력에만 남긴다(중지한 뒤에 말이 저절로 일을 시작하지 않게).
 */
@Slf4j
final class NativeLoopSession implements OrchestratorSession {

    private static final double READ_BUDGET_FRACTION = 0.2;
    // 조립 기록의 판 — 모양을 바꾸면 올린다. 키를 더하는 것은 올리지 않는다.
    private static final int ASSEMBLY_SCHEMA = 1;
    private static final String BASE_PROMPT = resource("/prompts/nativeloop.system.prompt");
    private static final String SUBAGENT_PROMPT = resource("/prompts/nativeloop.subagent.system.prompt");
    private static final String CARDS_PROMPT = resource("/prompts/nativeloop.cards.prompt");
    private static final DateTimeFormatter TODAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    // quvi-data 의 첨부 구획 그대로 — 첫 %s 는 파일 이름 목록, 다음 %s 는 "외 N개" 이거나 빈 글이다.
    private static final String ATTACHED_FILES = "Files the user uploaded to this conversation: %s%s. When the user "
            + "refers to an attached file, these are the files; read them with Bash (a pdf, docx, pptx, hwp or hwpx as the .md "
            + "beside it, an xlsx or xls as one .csv per sheet).\n\n";
    private static final String ATTACHED_FILES_MORE = " and %d more";
    static final int ATTACHED_FILES_SHOWN = 10;

    private final String orchestratorSessionId;
    private final OpenRequest request;
    private final Supplier<LlmClient> llm;
    private final NativeLoopSettings settings;
    // 지금 도는 턴의 한 벌 — 운영자가 턴 도중 고친 값이 한 턴 안에서 갈리지 않도록 턴이 시작할 때 한 번 읽는다. 턴은 한 번에 하나다.
    private volatile NativeLoopSettings turnSettings;
    private final Function<String, ToolGate> gateFor;
    private final Clock clock;
    private final SessionStore store;
    // null 이면 SearchWeb 을 내놓지 않는다.
    private final WebSearch webSearch;
    // null 이면 FetchWeb 을 내놓지 않는다.
    private final WebPages webPages;
    // 작업 공간의 주인에게 닫혀 있으면 이미 올라온 그림도 view 가 모델에 보이지 않는다(CW-I20).
    private final BiPredicate<String, Long> imageAttachments;
    private final Predicate<String> systemAdmin;
    private final TurnCustomContext.Source customContexts;
    // null 이면 memory·skill 편집 도구를 내놓지 않는다.
    private final OrchestratorContextEdits contextEdits;
    // null 이면 quring 의 Audit Log 를 읽는 도구를 내놓지 않는다.
    private final AuditLogAccess auditLog;
    // null 이면 화면의 설정·운영 영역 도구를 내놓지 않는다.
    private final AreaTools areaTools;
    // null 이면 Tool Screen 이 붙는 일이 없다.
    private final TurnToolScreens toolScreens;
    private final AppSaves appSaves;
    // null 이면 보고서를 앱으로 옮기는 도구를 내놓지 않는다.
    private final ReportMoves reportMoves;
    // null 이면 앱을 파일로 내보내고 가져오는 도구를 내놓지 않는다.
    private final AppTransfers appTransfers;
    // null 이면 Conversation Trigger·끝난 턴 읽기 도구를 내놓지 않는다.
    private final TriggerTools triggerTools;
    private final OperationTools operationTools;
    private final DesktopLogTools desktopLogs;
    private final ExecutorService workflows = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "nativeloop-workflow");
        t.setDaemon(true);
        return t;
    });
    private final SubmissionPublisher<OrchestratorEvent> publisher = new SubmissionPublisher<>(Runnable::run, 1024);
    private final List<LlmMessage> conversation = new ArrayList<>();
    private final RecentWords recentWords = new RecentWords();
    private final Object lock = new Object();

    private Workflow running;
    // 마지막으로 끝난 턴 — 백그라운드에서 늦게 온 이어 물을 질문이 새 턴에 섞이지 않게 가른다.
    private String endedWorkflowId;
    // 멈춘 뒤 보탠 말로 이어 가지 않을 턴.
    private Workflow stopsFor;
    private boolean closed;
    // 도구 목록과 Semantic Context 는 사람마다 다르다(권한·Memory) — 일으킨 사람별로 따로 둔다.
    private final Map<String, McpTools> lastTools = new ConcurrentHashMap<>();
    private final Map<String, ReadContext> contexts = new ConcurrentHashMap<>();
    // 앞 턴의 마지막 LLM 호출이 실측한 입력 — 다음 턴이 시작할 때 접을지를 정한다. 다시 연 세션의 첫 턴은 모른다(글자 수로 잰다).
    private volatile Integer carriedInputTokens;
    private final FoldAhead ahead = new FoldAhead();
    // 사람마다의 작업 계획(UpdatePlan) — 다른 참가자의 턴 프롬프트에 남의 일이 실리지 않게 일으킨 사람별로 둔다.
    private final Map<String, List<Entry.Todo>> plans = new ConcurrentHashMap<>();
    // 이어 열 때 마지막 턴이 소유 프로세스를 잃어 끊겨 있었다 — 이 세션의 첫 턴이 그것을 사람에게 알리고 비운다(락 안에서 쓴다).
    private String cutOffWorkflowId;
    // 턴 앞에서 대화에 일어난 일의 줄들 — 다음 턴의 첫머리에 한 번 낸다.
    private List<Entry.Failure> notices = List.of();

    private record Workflow(String id, String initiator, String language, ZoneId zone, boolean followUps, ToolGate gate,
                            SteerMailbox mailbox, WorkflowControl control, LoopBudget budget, EventSink sink,
                            WorkflowRecorder recorder, String ahead, boolean appScreen) {
    }

    private record FollowUpRequest(String asked, String answered, List<String> styleSamples) {
    }

    private record McpTools(List<ToolDefinition> defs, Set<String> names, List<McpToolSpec> specs) {
        static final McpTools NONE = new McpTools(List.of(), Set.of(), List.of());
    }

    private record ReadContext(McpContext context, long readAtMs) {
    }

    /**
     * @param store    null 이면 이력을 메모리에만 둔다
     * @param restored 저장소가 되살린 이력 — 모델이 받는 메시지 그대로
     * @param cutOffWorkflowId 되살린 이력의 마지막 턴이 끊긴 턴이면 그 턴 id, 아니면 null
     */
    NativeLoopSession(String orchestratorSessionId, OpenRequest request, Supplier<LlmClient> llm,
                      NativeLoopSettings settings,
                      Function<String, ToolGate> gateFor, Clock clock, SessionStore store,
                      List<LlmMessage> restored, String cutOffWorkflowId, WebSearch webSearch) {
        this(orchestratorSessionId, request, llm, settings, gateFor, clock, store, restored, cutOffWorkflowId, webSearch, null,
                (person, universe) -> true, person -> false, TurnCustomContext.Source.NONE, null, null, null, null, null, null, null, null, null, null);
    }

    NativeLoopSession(String orchestratorSessionId, OpenRequest request, Supplier<LlmClient> llm,
                      NativeLoopSettings settings,
                      Function<String, ToolGate> gateFor, Clock clock, SessionStore store,
                      List<LlmMessage> restored, String cutOffWorkflowId, WebSearch webSearch, WebPages webPages,
                      BiPredicate<String, Long> imageAttachments, Predicate<String> systemAdmin,
                      TurnCustomContext.Source customContexts,
                      OrchestratorContextEdits contextEdits, AuditLogAccess auditLog, TriggerTools triggerTools,
                      OperationTools operationTools, DesktopLogTools desktopLogs,
                      AppSaves appSaves, ReportMoves reportMoves,
                      AppTransfers appTransfers, AreaTools areaTools, TurnToolScreens toolScreens) {
        this.toolScreens = toolScreens;
        this.areaTools = areaTools;
        this.operationTools = operationTools;
        this.desktopLogs = desktopLogs;
        this.appTransfers = appTransfers;
        this.appSaves = appSaves;
        this.reportMoves = reportMoves;
        this.auditLog = auditLog;
        this.triggerTools = triggerTools;
        this.imageAttachments = imageAttachments;
        this.systemAdmin = systemAdmin;
        this.customContexts = customContexts;
        this.contextEdits = contextEdits;
        this.webSearch = webSearch;
        this.webPages = webPages;
        this.cutOffWorkflowId = cutOffWorkflowId;
        this.clock = clock;
        this.store = store;
        this.conversation.addAll(restored);
        // 되살린 이력은 세션을 연 사람의 것이다 — 계획은 그 사람의 마지막 호출에서 되찾는다.
        List<Entry.Todo> carried = UpdatePlanTool.lastIn(restored);
        if (carried != null) {
            plans.put(request.owner() == null ? "" : request.owner(), carried);
        }
        this.orchestratorSessionId = orchestratorSessionId;
        this.request = request;
        this.llm = llm;
        this.settings = settings;
        this.turnSettings = settings;
        this.gateFor = gateFor;
    }

    @Override
    public String orchestratorSessionId() {
        return orchestratorSessionId;
    }

    @Override
    public SayMode say(UserInput input) {
        String speaker = input.speaker() != null ? input.speaker() : request.owner();
        // 도는 턴이 서며 읽은 목록에는 그 뒤에 올린 파일이 없다.
        List<Workspace.Entry> files = input.attachments().isEmpty() ? List.of() : listFiles(speaker);
        UserInbox.Word word = new UserInbox.Word(input.text(), input.screen(), AttachedFiles.sent(input.attachments(), files));
        Workflow workflow;
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("세션이 닫혔다");
            }
            if (running != null && !Objects.equals(running.initiator(), speaker)) {
                throw new WorkflowBusyException();
            }
            if (running != null && running.mailbox().offer(word)) {
                running.sink().emit(new OrchestratorEvent.UntakenChanged(running.id()));
                announceUnused(running, input.attachments(), files);
                // 기다리는 질문을 풀어야 턴이 우편함을 읽는다. 말을 먼저 넣어야 풀린 턴이 그 말을 보고 간다.
                running.control().leaveOpen();
                return SayMode.JOINED;
            }
            workflow = newWorkflow(speaker, input.language(), zoneOf(input.timeZone()), input.followUps(), input.ahead() + input.screen(),
                    input.appScreen());
            notices = input.notices();
            running = workflow;
        }
        start(workflow, List.of(word));
        return SayMode.STARTED;
    }

    @Override
    public Optional<String> runningWorkflowId() {
        synchronized (lock) {
            return running == null ? Optional.empty() : Optional.of(running.id());
        }
    }

    @Override
    public List<String> untakenWords() {
        synchronized (lock) {
            return running == null ? List.of() : running.mailbox().waiting().stream().map(UserInbox.Word::text).toList();
        }
    }

    @Override
    public List<AttachedNote.Words> untaken() {
        synchronized (lock) {
            return running == null ? List.of() : running.mailbox().waiting().stream()
                    .map(w -> new AttachedNote.Words(w.text(), w.names())).toList();
        }
    }

    @Override
    public boolean canWithdraw() {
        return true;
    }

    @Override
    public boolean withdraw(String text) {
        synchronized (lock) {
            if (running == null || !running.mailbox().withdraw(text)) {
                return false;
            }
            running.sink().emit(new OrchestratorEvent.UntakenChanged(running.id()));
            return true;
        }
    }

    @Override
    public Optional<String> runningInitiator() {
        synchronized (lock) {
            return running == null ? Optional.empty() : Optional.ofNullable(running.initiator());
        }
    }

    @Override
    public void answer(String questionId, Answer answer) {
        Workflow workflow;
        synchronized (lock) {
            workflow = running;
        }
        if (workflow == null || !workflow.control().answer(questionId, answer)) {
            throw new IllegalArgumentException("대기 중인 질문이 아니다: " + questionId);
        }
    }

    @Override
    public void interrupt() {
        interrupt(StopCause.UNKNOWN);
    }

    @Override
    public void interrupt(StopCause cause) {
        Workflow workflow;
        synchronized (lock) {
            workflow = running;
        }
        if (workflow != null) {
            workflow.control().cancel(cause);
        }
    }

    @Override
    public void interruptOnly() {
        synchronized (lock) {
            stopsFor = running;
        }
        interrupt();
    }

    @Override
    public boolean interruptTool(String toolCallId) {
        Workflow workflow;
        synchronized (lock) {
            workflow = running;
        }
        return workflow != null && workflow.control().stopTool(toolCallId);
    }

    @Override
    public Flow.Publisher<OrchestratorEvent> events() {
        return publisher;
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
        }
        interrupt();
        ahead.close();
        workflows.shutdown();
        try {
            // 도는 턴이 마지막 이벤트(WorkflowCompleted)를 낸 뒤에 publisher 를 닫는다 — 닫힌 publisher 에 submit 하면 던진다.
            if (!workflows.awaitTermination(10, TimeUnit.SECONDS)) {
                log.warn("session {} closed while a workflow was still stopping", orchestratorSessionId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        publisher.close();
    }

    // ===== Workflow =====

    private static ZoneId zoneOf(String timeZone) {
        if (timeZone == null || timeZone.isBlank()) {
            return UserSettingService.PRODUCT_ZONE;
        }
        try {
            return ZoneId.of(timeZone);
        } catch (DateTimeException e) {
            return UserSettingService.PRODUCT_ZONE;
        }
    }

    private Workflow newWorkflow(String initiator, String language, ZoneId zone, boolean followUps, String ahead,
            boolean appScreen) {
        String workflowId = "workflow-" + UUID.randomUUID().toString().substring(0, 8);
        EventSink sink = this::emit;
        WorkflowRecorder recorder = WorkflowRecorder.NONE;
        if (store != null) {
            // 이벤트는 WorkflowLog 를 거쳐 나간다 — DB 에 쓴 다음에야 구독자가 본다.
            WorkflowLog log = store.beginWorkflow(request.sessionId(), workflowId, initiator, sink);
            sink = log;
            recorder = log;
        }
        EventSink out = sink;
        sink = event -> {
            recentWords.note(initiator, event);
            out.emit(event);
        };
        return new Workflow(workflowId, initiator, language, zone, followUps, gateFor.apply(initiator),
                new SteerMailbox(),
                new WorkflowControl(workflowId, sink), LoopBudget.root(settings.forTurn().maxToolCalls(), null), sink, recorder, ahead,
                appScreen);
    }

    private void start(Workflow workflow, List<UserInbox.Word> words) {
        try {
            workflows.execute(() -> runWorkflow(workflow, words));
        } catch (RuntimeException e) {
            synchronized (lock) {
                running = null;
            }
            throw e;
        }
    }

    private void runWorkflow(Workflow workflow, List<UserInbox.Word> words) {
        // 이 턴이 남기는 모든 로그 줄이 workflowId 를 달고 나간다 — GetAgentLog 가 한 턴의 줄을 이 값으로 모은다.
        MDC.put("workflowId", workflow.id());
        try (Words.Scope spoken = Words.speak(workflow.language())) {
            runTurn(workflow, words);
        } finally {
            MDC.remove("workflowId");
        }
    }

    private void runTurn(Workflow workflow, List<UserInbox.Word> words) {
        WorkflowControl control = workflow.control();
        control.attach();
        ToolLoop.Result result;
        FollowUpRequest followUp = null;
        boolean reported = false;
        // 이 턴이 실패로 읽힌 이유(crash·llm·loop·no-model) — 턴 줄에 남겨 며칠 뒤에도 운영 도구가 읽게 한다.
        String failureKind = null;
        try {
            workflow.sink().emit(new OrchestratorEvent.WorkflowStarted(workflow.id()));
            announceCutOff(workflow);
            announceNotices(workflow);
            reloadHistory(workflow);
            dropShownImages();
            if (hasWorkspace(workflow)) {
                request.workspace().files().turnBegins(request.workspace().userId(), request.sessionId());
            }
            List<Workspace.Entry> filesBefore = listFiles(workflow);
            LlmMessage opener = null;
            for (UserInbox.Word word : words) {
                // 말이 여럿이면 어느 파일이 어느 말의 것인지 올린 파일의 목록만으로는 모른다.
                LlmMessage user = LlmMessage.user(words.size() == 1 ? word.text() : AttachedNote.with(word.text(), word.names()));
                opener = opener == null ? user : opener;
                conversation.add(user);
                workflow.recorder().message(user);
                workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(), new Entry.UserMessage(
                        newId("user"), word.text(), false, null, AttachedFiles.sent(word.names(), filesBefore))));
            }
            announceUnused(workflow, words.stream().flatMap(w -> w.names().stream()).distinct().toList(), filesBefore);
            result = runLoop(workflow, opener, filesBefore);
            if (result.status() == WorkflowStatus.COMPLETED && settings.followUps() && workflow.followUps()) {
                followUp = followUpRequest(workflow);
            }
        } catch (McpConsentRequired e) {
            // 그 사람이 붙은 서버에 아직 동의하지 않았다 — 그 서버 없이 답을 짓지 않고 동의 안내를 답으로 턴을 끝낸다.
            log.info("workflow {} ended: the person has not consented to the MCP server yet", workflow.id());
            LlmMessage notice = LlmMessage.assistant(e.getMessage());
            conversation.add(notice);
            workflow.recorder().message(notice);
            workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(),
                    new Entry.AgentMessage(newId("msg"), e.getMessage())));
            result = new ToolLoop.Result(WorkflowStatus.COMPLETED, null);
        } catch (LlmException e) {
            // 루프 밖에서 난 LLM 실패(모델 창 조회·자격 없음)도 루프 안의 것과 같은 한 줄이다.
            reported = true;
            failureKind = "llm";
            log.warn(failedLine(workflow, "llm", e));
            Entry.Failure failure = TurnFailures.llm(providerName(), e);
            workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(), failure));
            result = new ToolLoop.Result(WorkflowStatus.FAILED, TurnFailures.line(failure));
        } catch (RuntimeException e) {
            NoModelException noModel = NoModelException.in(e);
            if (noModel != null) {
                // 쓸 모델이 없다 — 모델 없이 답을 짓지 않고, 이 사람이 할 일을 답 한 줄로 알리며 턴을 끝낸다(동의 안내와 같은 길).
                // 그래도 운영자가 읽을 수 있게 한 줄을 남긴다 — 턴은 끝났지만 사람의 일을 못 한 것이다.
                reported = true;
                failureKind = "no-model";
                log.warn(failedLine(workflow, "no-model", noModel));
                String speaker = workflow.initiator() != null ? workflow.initiator() : request.owner();
                String sentence = NoModelSentence.of(noModel, isSystemAdmin(speaker),
                        workflow.language());
                LlmMessage notice = LlmMessage.assistant(sentence);
                conversation.add(notice);
                workflow.recorder().message(notice);
                workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(),
                        new Entry.AgentMessage(newId("msg"), sentence)));
                result = new ToolLoop.Result(WorkflowStatus.COMPLETED, null);
            } else {
                // 무엇이 죽였든 사람에게는 턴이 끝났다는 항목이 간다 — 원인은 로그에만 남는다(예외 글에 응답 본문이 있을 수 있다).
                reported = true;
                failureKind = "crash";
                log.warn(failedLine(workflow, "crash", e), e);
                Entry.Failure failure = TurnFailures.turn(workflow.id());
                workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(), failure));
                result = new ToolLoop.Result(WorkflowStatus.FAILED, TurnFailures.line(failure));
            }
        } finally {
            control.detach();
            workflow.gate().close();
        }
        if (!reported && result.status() == WorkflowStatus.FAILED) {
            if (result.llmFailure() != null) {
                failureKind = "llm";
                log.warn(failedLine(workflow, "llm", llmCause(result)));
            } else {
                failureKind = "loop";
                log.warn(failedLine(workflow, "loop", result.error()));
            }
        }
        finish(workflow, result, followUp);
        noteFailure(workflow, failureKind);
    }

    // 턴 줄이 끝난 뒤에 쓴다 — 줄이 아직 없을 때 쓰면 남지 않는다. 못 써도 턴은 이미 끝났다.
    private void noteFailure(Workflow workflow, String kind) {
        if (kind == null || store == null) {
            return;
        }
        try {
            store.noteFailure(workflow.id(), kind);
        } catch (RuntimeException e) {
            log.warn("the failure kind of workflow {} could not be recorded: {}", workflow.id(), e.toString());
        }
    }

    // 읽지 못하면 아닌 것으로 본다 — 안내를 짓다 죽으면 턴이 끝나지 못한다.
    private boolean isSystemAdmin(String person) {
        try {
            return person != null && systemAdmin.test(person);
        } catch (RuntimeException e) {
            log.warn("사람의 역할을 읽지 못해 System Admin 이 아닌 것으로 본다: {}", e.toString());
            return false;
        }
    }

    // 죽은 턴을 운영 도구(GetAgentLog)로 읽히게 하는 한 줄 — 언제는 줄의 시각, 누구·어디는 아래 값이다. 본문·질문은 싣지 않는다.
    private String failedLine(Workflow workflow, String kind, Throwable e) {
        Throwable root = rootOf(e);
        return failedLine(workflow, kind, root.getClass().getSimpleName() + ": " + root.getMessage());
    }

    private static Throwable rootOf(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }

    // provider 가 HTTP 로 거절한 예외의 message 에는 응답 본문이 통째로 있고 거기에 질문이 되울려 오기도 한다 — 그때는 본문 대신
    // 분류·status·사유 한 줄을 싣는다.
    private static String llmCause(ToolLoop.Result result) {
        for (Throwable t = result.llmFailure(); t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof LlmHttpException) {
                return t.getClass().getSimpleName() + ": " + result.error();
            }
        }
        Throwable root = rootOf(result.llmFailure());
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }

    private String failedLine(Workflow workflow, String kind, String cause) {
        return TurnFailures.logLine(workflow.id(), request.sessionId(), workflow.initiator(), kind, cause);
    }

    // 요청자만 보는 항목이 있는 대화는 모델에 줄 기록을 이 턴을 일으킨 사람에게 보이는 것으로 다시 만든다 — 메모리의 기록은 다른
    // 사람의 턴이 쌓은 것을 섞어 갖고 있다. 질문 고치기로 물러난 턴이 있어도 같다 — 메모리는 화면에서 접힌 대화를 아직 쥐고 있다.
    // 둘 다 없으면 메모리의 기록이 저장소의 것과 같다.
    private void reloadHistory(Workflow workflow) {
        if (store == null || workflow.initiator() == null) {
            return;
        }
        store.historyFor(request.sessionId(), workflow.initiator()).ifPresent(history -> {
            conversation.clear();
            conversation.addAll(history);
            // 계획도 다시 지은 기록에서 읽는다 — 물러난 턴이 쓴 계획은 화면에서 사라진 일이라 다음 턴에 싣지 않는다.
            List<Entry.Todo> plan = UpdatePlanTool.lastIn(history);
            if (plan == null) {
                plans.remove(cacheKey(workflow));
            } else {
                plans.put(cacheKey(workflow), plan);
            }
        });
    }

    // 다른 참가자의 턴에는 작업 공간의 파일이 보이지 않는다 — 그 사람이 보낸 이름은 놓이지 않은 첨부로 알린다.
    private void announceUnused(Workflow workflow, List<String> attachments, List<Workspace.Entry> files) {
        boolean workspaceOn = request.workspace() != null && request.workspace().isAvailable();
        AttachedFiles.notices(attachments, workspaceOn, files, workflow.language())
                .forEach(n -> workflow.sink().emit(new OrchestratorEvent.Notice(workflow.id(), "warn", n)));
    }

    private void announceNotices(Workflow workflow) {
        List<Entry.Failure> lines;
        synchronized (lock) {
            lines = notices;
            notices = List.of();
        }
        for (Entry.Failure line : lines) {
            workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(), line));
        }
    }

    // 사람에게 끊김이 보이게 한다 — 앞 턴이 왜 끝났고 도중이던 도구 호출이 어떻게 다뤄졌는지.
    private void announceCutOff(Workflow workflow) {
        String cutOff;
        synchronized (lock) {
            cutOff = cutOffWorkflowId;
            cutOffWorkflowId = null;
        }
        if (cutOff != null) {
            workflow.sink().emit(OrchestratorEvent.Notice.warn(workflow.id(), "notice.cutOff"));
        }
    }

    // quvi Orchestrator 의 조립 그대로 — system 은 규칙과 그 끝의 custom context(memory → skill 목록), 이 턴의 첨부 구획은 턴을 연
    // 말 앞에 선다. 제품 skill 은 그 본문이 부르는 도구가 모두 붙은 턴에만 선다. 데이터 서버의 instructions 는 서버 쪽 것이라
    // custom context 자리 앞에 따로 선다.
    private ToolLoop.Result runLoop(Workflow workflow, LlmMessage opener, List<Workspace.Entry> filesBefore) {
        NativeLoopSettings turn = settings.forTurn();
        turnSettings = turn;
        McpContext context = semanticContextFor(workflow);
        McpTools mcp = enabledOnly(workflow, discoverMcpTools(workflow));
        boolean skills = !disabled(workflow, SkillTool.NAME);
        Set<String> attached = attachedTools(workflow, mcp);
        TurnCustomContext held = customContextFor(workflow);
        List<ProductSkills.Skill> products = skills ? ProductSkills.ALL.stream().filter(p -> p.usableWith(attached))
                .toList() : List.of();
        List<TurnCustomContext.Item> organizationSkills = skills ? customSkillsOf(held.organizationSkills()) : List.of();
        List<TurnCustomContext.Item> groupSkills = skills ? customSkillsOf(held.groupSkills()) : List.of();
        List<TurnCustomContext.Item> personSkills = skills ? customSkillsOf(held.personSkills()) : List.of();
        List<TurnCustomContext.Item> marketSkills = skills ? marketSkills(held.marketSkills(), products,
                organizationSkills, groupSkills, personSkills) : List.of();
        List<McpSkill> served = skills ? context.skills() : List.of();
        List<TurnCustomContext.Item> organizationMemories = held.organizationMemories();
        List<TurnCustomContext.Item> groupMemories = held.groupMemories();
        List<TurnCustomContext.Item> personMemories = held.personMemories();
        // 연결 안 된 서버는 읽어 둔 Semantic Context 에 넣지 않는다 — 동의는 턴마다 바뀌고 context 는 ttlMs 동안 재사용된다.
        String system = basePrompt(workflow, mcp) + customContext(context.instructions(), organizationMemories,
                groupMemories, personMemories, products, organizationSkills, groupSkills, personSkills, marketSkills,
                served) + sessionToolsPrompt(workflow) + McpConsentRequired.forModel(workflow.gate().consentPending())
                + McpPcUnreached.forModel(workflow.gate().pcUnreached());
        List<SkillTool.Held> heldSkills = new ArrayList<>();
        organizationSkills.forEach(k -> heldSkills.add(new SkillTool.Held(k.name(), k.body())));
        groupSkills.forEach(k -> heldSkills.add(new SkillTool.Held(k.name(), k.body())));
        personSkills.forEach(k -> heldSkills.add(new SkillTool.Held(k.name(), k.body())));
        marketSkills.forEach(k -> heldSkills.add(new SkillTool.Held(k.name(), k.body())));
        DecodingRuleXargs decoding = context.decodingRules() == null ? null : new DecodingRuleXargs(
                () -> decodingRules(workflow, context.decodingRules()),
                tool -> workflow.gate().offeredNameOf(context.decodingRules().server(), tool, mcp.names()),
                llm.get().getLlmConfig(), llm.get()::decodingProcessor, opener);
        Toolbox toolbox = toolbox(workflow, mcp, system, products, heldSkills, served, context, decoding);
        // 이름만 싣는 도구의 목록은 system 끝에 선다 — 펼친 것과 무관하게 늘 같아야 prompt cache 가 산다.
        String sent = toolbox.withCatalog(system);
        ToolLoop loop = new ToolLoop(llm, compactor(workflow.recorder()), budgetTokens(), turn.maxIterations(), null,
                turn.toolLimits(), llmCacheKey(), turn.maxRepeatedFailures(), turn.loopGuard(),
                turn.maxOverflowRecoveries());
        Map<String, Object> assembly = assemblyOf(workflow, toolbox, sent, context, mcp);
        // 실린 memory 와 목록에 선 skill 의 이름 — 프롬프트에는 이름이 없어 무엇이 실렸는지 말할 자리가 이것뿐이다.
        @SuppressWarnings("unchecked")
        Map<String, Object> custom = (Map<String, Object>) assembly.get("customContext");
        List<Map<String, String>> memories = new ArrayList<>();
        organizationMemories.forEach(m -> memories.add(Map.of("owner", "ORGANIZATION", "name", m.name())));
        groupMemories.forEach(m -> memories.add(Map.of("owner", "GROUP", "name", m.name())));
        personMemories.forEach(m -> memories.add(Map.of("owner", "PERSON", "name", m.name())));
        custom.put("memories", memories);
        List<String> candidates = new ArrayList<>();
        products.forEach(p -> candidates.add(p.name()));
        organizationSkills.forEach(k -> candidates.add(k.name()));
        groupSkills.forEach(k -> candidates.add(k.name()));
        personSkills.forEach(k -> candidates.add(k.name()));
        marketSkills.forEach(k -> candidates.add(k.name()));
        served.forEach(k -> candidates.add(k.name()));
        custom.put("skillCandidates", candidates);
        workflow.recorder().assembly(assembly);
        // quvi-data 의 {work_plan}{attached_files}{user_question} — 이어받은 계획과 올린 파일은 턴을 연 말 앞에 선다. 계획이 system 에 서면 도는
        // 턴 사이 계획이 바뀔 때마다 prompt cache 가 떨어진다.
        String plan = planBlock(workflow);
        String preamble = attachedFilesBlock(filesBefore) + fileNotices(workflow) + sessionToolsPreamble(workflow)
                + workflow.ahead();
        try {
            ToolLoop.Result result = loop.run(new ToolLoop.Run(sent, conversation, toolbox, workflow.mailbox(),
                    workflow.control(), workflow.sink(), workflow.budget(), workflow.recorder(), workflow.language(),
                    carriedInputTokens, messages -> withPreamble(messages, opener, plan, preamble), decoding,
                    // 남는 메시지에 계획 호출이 있으면 그것이 더 새것이다.
                    (folded, kept) -> UpdatePlanTool.lastIn(kept) != null ? "" : planBlock(workflow),
                    turn.compactAhead() ? ahead : null));
            carriedInputTokens = result.lastInputTokens() != null ? result.lastInputTokens() : carriedInputTokens;
            return result;
        } finally {
            // 무엇이 실렸고 무엇을 당겨 왔는지 — 프롬프트에는 이름이 없어(본문만 실린다) "왜 내 Skill 이 안 먹었나" 를 답할 자리가 이것뿐이다.
            // 끝에서 한 번 더 쓴다: 실패한 턴이 이 기록을 가장 필요로 한다.
            List<String> loaded = toolbox.handler(SkillTool.class).map(SkillTool::loaded).orElse(List.of());
            assembly.put("skillsLoaded", loaded);
            // 실린 종류와 싣지 않은 까닭만 — 값은 싣지 않는다.
            if (decoding != null) {
                assembly.put("decodingRules", decoding.outcome());
            }
            workflow.recorder().assembly(assembly);
            List<Long> marketLoaded = marketSkills.stream().filter(k -> loaded.contains(k.name()))
                    .map(TurnCustomContext.Item::marketItemId).toList();
            if (!marketLoaded.isEmpty()) {
                customContexts.used(workflow.initiator(), workflow.id(), marketLoaded);
            }
            announceMadeFiles(workflow, filesBefore);
        }
    }

    /**
     * 턴의 조립 기록 본문 — quvi-data 의 TurnAssemblyRecord 와 같은 뜻의 칸(`_schema`·`entryType`·`sessionMode`·`assembledNodes`·
     * `customContext`)에 이 agent 가 조립하는 것을 싣는다. 키를 더하는 것은 판을 올리지 않는다.
     */
    private Map<String, Object> assemblyOf(Workflow workflow, Toolbox toolbox, String system, McpContext context,
                                           McpTools mcp) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("_schema", ASSEMBLY_SCHEMA);
        record.put("entryType", "chat");
        record.put("sessionMode", true);
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("type", "ORCHESTRATOR");
        node.put("promptPresent", true);
        node.put("systemPromptPresent", !system.isBlank());
        node.put("toolCount", toolbox.definitions().size());
        node.put("tools", toolbox.definitions().stream().map(ToolDefinition::getName).toList());
        node.put("deferredTools", toolbox.deferredNames());
        record.put("assembledNodes", List.of(node));
        record.put("model", providerModel());
        Map<String, Object> limits = new LinkedHashMap<>();
        NativeLoopSettings turn = turnSettings;
        limits.put("maxIterations", turn.maxIterations());
        limits.put("maxRepeatedFailures", turn.maxRepeatedFailures());
        limits.put("maxOverflowRecoveries", turn.maxOverflowRecoveries());
        limits.put("maxToolCalls", turn.maxToolCalls());
        limits.put("compactBudgetTokens", budgetTokens());
        record.put("limits", limits);
        record.put("loopGuard", turn.loopGuard());
        record.put("mcpTools", mcp.names().stream().sorted().toList());
        Map<String, Object> custom = new LinkedHashMap<>();
        // 이름이 아닌 있고 없음과 크기만 — Memory(instructions)는 한 덩어리 글로 온다.
        custom.put("instructionsChars", context.instructions().length());
        custom.put("skillCandidates", context.skills().stream().map(McpSkill::name).toList());
        record.put("customContext", custom);
        return record;
    }

    private String providerModel() {
        try {
            var config = llm.get().getLlmConfig();
            return config.getModelType() + "/" + config.getModelName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // 제품 skill 의 requires 를 견주는 이름들 — 이 턴에 실제로 내놓는 도구다. 내장 도구가 늘면(Canvas 등) 여기에 더한다.
    // Tool Screen 을 만드는 도구 — 화면이 그릴 MCP 도구가 있고 만들 권한이 있는 사람의 턴에만 선다.
    private boolean makesToolScreens(Workflow workflow, McpTools mcp) {
        return toolScreens != null && hasWorkspace(workflow) && !mcp.specs().isEmpty()
                && toolScreens.makes(workflow.initiator());
    }

    // 이 턴의 사람이 만나는 서버로 센다 — 게이트도 그 서버만 묶었다.
    private String onlyServer(Workflow workflow) {
        List<String> met = request.servers().stream().map(McpEntry::name).filter(workflow.gate()::meets).toList();
        return met.size() == 1 ? met.get(0) : null;
    }

    private Set<String> attachedTools(Workflow workflow, McpTools mcp) {
        Set<String> names = new HashSet<>(mcp.names());
        names.add(AskUserQuestionTool.NAME);
        if (hasWorkspace(workflow)) {
            names.add(BashTool.NAME);
            names.add(WriteFileTool.NAME);
            names.add(OpenInCanvasTool.NAME);
            names.add(LookAtCanvasTool.NAME);
            if (makesToolScreens(workflow, mcp)) {
                names.add(SaveToolResultTool.NAME);
            }
        }
        if (offersTriggerTools(workflow)) {
            names.addAll(TriggerTools.NAMES);
        }
        if (offersOperationTools(workflow.initiator())) {
            names.addAll(OperationTools.NAMES);
        }
        if (desktopLogs != null && workflow.initiator() != null) {
            names.addAll(DesktopLogTools.NAMES);
        }
        names.removeIf(name -> disabled(workflow, name));
        return names;
    }

    /**
     * 사람이 이 대화에 올린 파일이 있을 때만 서는 구획 — 없으면 빈 글이다. 모델이 첨부를 알아볼 신호는 이것뿐이다. {@code outputs/}
     * 아래는 agent 가 만든 파일이고 {@code tool-results/} 아래는 도구가 준 결과라 올린 파일이 아니다.
     */
    static String attachedFilesBlock(List<Workspace.Entry> files) {
        String outputs = SessionWorkspaceService.OUTPUT_DIR + "/";
        List<String> uploaded = files.stream().map(Workspace.Entry::name).filter(name -> !name.startsWith(outputs)
                && !name.startsWith(SessionWorkspaceService.RESULT_DIR + "/"))
                // zip 에서 풀린 파일이 이름순으로 앞서 올린 파일을 목록 밖으로 밀지 않게.
                .sorted(Comparator.comparing(name -> name.contains("/"))).toList();
        if (uploaded.isEmpty()) {
            return "";
        }
        String shown = uploaded.stream().limit(ATTACHED_FILES_SHOWN).map(name -> "`" + name + "`")
                .collect(Collectors.joining(", "));
        int more = uploaded.size() - ATTACHED_FILES_SHOWN;
        return ATTACHED_FILES.formatted(shown, more > 0 ? ATTACHED_FILES_MORE.formatted(more) : "");
    }

    // 구획은 모델에게 가는 사본에만 붙는다 — 대화와 기록에는 사람이 친 말만 남아, 다음 턴은 그 턴의 구획만 본다. 턴을 연 말이 압축으로
    // 접혔으면 접힌 자리(남은 첫 사람 말) 앞에 선다. 그때 턴을 열 때의 계획은 싣지 않는다 — 그 뒤 끝낸 단계가 다시 남은 일로 선다.
    // 접을 때의 계획은 요약 head 가 들고 있고, 턴을 연 말이 남아 있으면 그 앞의 계획이 더 새것이라 head 의 것을 뺀다.
    static List<LlmMessage> withPreamble(List<LlmMessage> messages, LlmMessage opener, String plan, String preamble) {
        if (opener == null) {
            return messages;
        }
        int at = -1;
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i) == opener) {
                at = i;
                break;
            }
        }
        boolean folded = at < 0;
        if (!folded && !messages.isEmpty() && messages.get(0) != opener && messages.get(0).getContent() != null) {
            String head = messages.get(0).getContent();
            String current = UpdatePlanTool.withoutCarriedPlan(head);
            if (!current.equals(head)) {
                messages.set(0, withText(messages.get(0), current));
            }
        }
        if (folded) {
            for (int i = 0; i < messages.size() && at < 0; i++) {
                if ("user".equals(messages.get(i).getRole()) && messages.get(i).getContent() != null) {
                    at = i;
                }
            }
        }
        String block = folded ? preamble : plan + preamble;
        if (at < 0 || block.isEmpty()) {
            return messages;
        }
        LlmMessage target = messages.get(at);
        messages.set(at, withText(target, block + target.getContent()));
        return messages;
    }

    // 요약 head 는 접힌 구간의 그림을 파트로 든다 — 글만 바꾸고 그림은 남긴다. provider 는 파트가 있으면 파트만 읽는다.
    private static LlmMessage withText(LlmMessage message, String text) {
        if (message.getParts() == null || message.getParts().isEmpty()) {
            return LlmMessage.user(text);
        }
        List<LlmContent> parts = new ArrayList<>();
        parts.add(TextPart.of(text));
        message.getParts().stream().filter(p -> !(p instanceof TextPart)).forEach(parts::add);
        return LlmMessage.builder().role("user").content(text).parts(parts).build();
    }

    // 앞 턴에 view 로 본 그림은 싣지 않는다 — 자리표시 글만 남는다. 두면 이후 모든 호출에 그림이 다시 실린다.
    private void dropShownImages() {
        List<LlmMessage> stripped = WorkspaceImages.strip(conversation);
        if (stripped != conversation) {
            List<LlmMessage> copy = List.copyOf(stripped);
            conversation.clear();
            conversation.addAll(copy);
        }
    }

    // 그림을 실제로 보이는 자리라 처음 묻는 모델은 provider 에 한 번 물어 기다린다(LLM-I11). 자격을 읽지 못하면 받지 않는 것으로 본다.
    private boolean imageInput(String person) {
        if (person == null || !imageAttachments.test(person, universeOfConversation())) {
            return false;
        }
        try {
            return llm.get().supportsImageInput();
        } catch (RuntimeException e) {
            log.warn("모델이 그림을 받는지 읽지 못해 그림을 보이지 않는다: {}", e.toString());
            return false;
        }
    }

    // 작업 공간은 그것을 연 사람의 것이다 — 다른 참가자가 일으킨 턴에는 파일 도구도 결과 파일도 없다. 그 턴의 데이터는 그 사람의
    // 권한으로 읽은 것이라, 한 작업 공간을 함께 쓰면 두 사람의 권한이 섞인다.
    private boolean hasWorkspace(Workflow workflow) {
        return hasWorkspace(workflow.initiator());
    }

    private boolean hasWorkspace(String person) {
        if (request.workspace() == null || !request.workspace().isAvailable()) {
            return false;
        }
        return person == null || person.equals(request.workspace().userId());
    }

    private List<Workspace.Entry> listFiles(Workflow workflow) {
        return listFiles(workflow.initiator());
    }

    private List<Workspace.Entry> listFiles(String person) {
        if (!hasWorkspace(person)) {
            return List.of();
        }
        try {
            return request.workspace().files().list(request.workspace().userId(), request.sessionId());
        } catch (IOException | RuntimeException e) {
            log.warn("workspace list failed: {}", e.toString());
            return List.of();
        }
    }

    private String fileNotices(Workflow workflow) {
        if (!hasWorkspace(workflow)) {
            return "";
        }
        try {
            String notice = SessionWorkspaceService.partlyUnpackedNotice(
                    request.workspace().files().partlyUnpacked(request.workspace().userId(), request.sessionId()));
            String edited = SessionWorkspaceService.editedByPersonNotice(
                    request.workspace().files().editedByPerson(request.workspace().userId(), request.sessionId()));
            return Stream.of(notice, edited).filter(n -> !n.isEmpty()).map(n -> n + "\n\n").collect(Collectors.joining());
        } catch (IOException | RuntimeException e) {
            log.warn("what to say of the files could not be read: {}", e.toString());
            return "";
        }
    }

    // 이 턴이 만들거나 바꾼 결과 파일은 디렉토리의 내용이 아니라 턴 전후의 비교가 말한다(중지·실패한 턴이 쓴 것도 남는다).
    private void announceMadeFiles(Workflow workflow, List<Workspace.Entry> before) {
        if (!hasWorkspace(workflow)) {
            return;
        }
        for (Workspace.Entry e : Workspace.resultsSince(before, listFiles(workflow))) {
            workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(),
                    new Entry.File(newId("file"), e.name(), e.sizeBytes())));
        }
    }

    private void finish(Workflow workflow, ToolLoop.Result result, FollowUpRequest followUp) {
        SteerMailbox.Outcome outcome;
        List<UserInbox.Word> kept = List.of();
        Workflow next = null;
        boolean startFollowUps;
        synchronized (lock) {
            outcome = workflow.mailbox().close();
            running = null;
            endedWorkflowId = workflow.id();
            if (!outcome.untaken().isEmpty()) {
                boolean goesOn = result.status() == WorkflowStatus.COMPLETED
                        || result.status() == WorkflowStatus.INTERRUPTED && workflow != stopsFor;
                if (goesOn && !closed) {
                    next = newWorkflow(workflow.initiator(), workflow.language(), workflow.zone(), workflow.followUps(),
                            outcome.screen(), workflow.appScreen());
                    running = next;
                    if (store != null) {
                        store.continuesInto(workflow.id(), next.id());
                    }
                } else {
                    for (UserInbox.Word word : outcome.untaken()) {
                        conversation.add(LlmMessage.user(AttachedNote.with(word.text(), word.names())));
                    }
                    kept = outcome.untaken();
                }
            }
            startFollowUps = next == null && followUp != null && !closed;
        }
        // 이력에만 남은 말도 다음에 이어 열 때 같은 이력이 되게 남긴다(락 밖에서 — DB 를 부른다).
        for (UserInbox.Word word : kept) {
            workflow.recorder().message(LlmMessage.user(AttachedNote.with(word.text(), word.names())));
            workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(),
                    new Entry.UserMessage(newId("user"), word.text(), true, null, word.attachments())));
        }
        if (next == null && !outcome.untaken().isEmpty()) {
            workflow.sink().emit(OrchestratorEvent.Notice.warn(workflow.id(), "notice.unread", "count",
                    outcome.untaken().size()));
        }
        workflow.sink().emit(new OrchestratorEvent.WorkflowCompleted(workflow.id(), result.status(), result.error()));
        if (next != null) {
            start(next, outcome.untaken());
        } else if (startFollowUps) {
            startFollowUps(workflow, followUp);
        }
    }

    // 붙은 서버의 도구를 쓰는 규칙은 그 서버의 instructions 가 싣는다. 여기는 이 agent 가 카드로 세우는 결과를 답에 놓는 법만 —
    // 결과를 카드로 그리는 도구가 붙었을 때만 싣는다.
    private String basePrompt(Workflow workflow, McpTools mcp) {
        String today = LocalDate.ofInstant(clock.instant(), workflow.zone()).format(TODAY);
        StringBuilder sb = new StringBuilder(BASE_PROMPT.strip().replace("{today}", today));
        String language = Words.nameOf(workflow.language());
        if (language != null) {
            sb.append("\n- The person's screen language is ").append(language)
                    .append(". When you cannot tell which language they write in, answer in ").append(language).append('.');
        }
        sb.append("\n\n").append(PromptParts.PARITY);
        sb.append("\n\n").append(PromptParts.VOICE);
        if (!CardToolHandler.cardTools(mcp.specs()).isEmpty()) {
            sb.append("\n\n").append(CARDS_PROMPT.strip());
        }
        String remote = remoteDirsPrompt(workflow);
        if (remote != null) {
            sb.append("\n\n").append(remote);
        }
        return sb.toString();
    }

    private String sessionToolsPrompt(Workflow workflow) {
        SessionTools.Offer own = request.sessionTools().forTurn(workflow.initiator(), workflow.zone());
        return own == null || own.instructions().isBlank() ? "" : "\n\n" + own.instructions();
    }

    private String sessionToolsPreamble(Workflow workflow) {
        SessionTools.Offer own = request.sessionTools().forTurn(workflow.initiator(), workflow.zone());
        return own == null ? "" : own.preamble();
    }

    // 셸이 있는 턴에만 — 원격 서버의 명령은 셸 안의 것이다. 읽지 못하면 그 구획 없이 간다(구획 하나가 턴을 막지 않는다).
    private String remoteDirsPrompt(Workflow workflow) {
        if (!hasWorkspace(workflow) || disabled(workflow, BashTool.NAME)) {
            return null;
        }
        var workspace = request.workspace();
        String owner = request.owner() != null ? request.owner() : workspace.userId();
        try {
            return workspace.executor().remoteDirsPrompt(owner, request.sessionId());
        } catch (RuntimeException e) {
            log.warn("[nativeloop] the remote servers were not told this turn session={}: {}", request.sessionId(), e.toString());
            return null;
        }
    }

    // ===== Semantic Context =====

    /**
     * 이 턴이 싣는 Semantic Context. 서버가 알린 유효 시간({@code ttlMs}) 안이면 읽어 둔 것을 쓰고, 지났거나 서버가 시간을 말하지
     * 않았거나 읽지 못했으면 턴 시작에 다시 읽는다. 한 턴 안에서는 바꾸지 않는다 — 도는 턴의 프롬프트는 고정이다.
     */
    private McpContext semanticContextFor(Workflow workflow) {
        long now = clock.millis();
        String key = cacheKey(workflow);
        ReadContext read = contexts.get(key);
        if (read == null || now - read.readAtMs() >= read.context().ttlMs()) {
            read = new ReadContext(workflow.gate().readContext(workflow.control()), now);
            contexts.put(key, read);
        }
        return read.context();
    }

    private JsonNode decodingRules(Workflow workflow, McpContext.DecodingRulesLink link) {
        try {
            return JsonMappers.DEFAULT.readTree(workflow.gate().readDecodingRules(link));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String cacheKey(Workflow workflow) {
        return workflow.initiator() == null ? "" : workflow.initiator();
    }

    /**
     * quvi-data 의 {@code {custom_context}} 자리 — memory 다음에 skill 목록이 선다. 목록은 머리와 줄뿐이다: 언제·어떻게 당기는지는
     * Skill 도구의 설명이 말한다. 아무것도 없으면 빈 글이다.
     *
     * <p>Memory(서버의 instructions)는 자르지 않는다 — 크기는 서버가 등록 쪽에서 한정하고, 여기서 자르면 꼬리와 그 뒤의 사용자
     * Memory 가 말없이 빠진다.
     */
    static String customContext(String instructions, List<TurnCustomContext.Item> organizationMemories,
                                List<TurnCustomContext.Item> personMemories, List<ProductSkills.Skill> products,
                                List<TurnCustomContext.Item> organizationSkills, List<TurnCustomContext.Item> personSkills,
                                List<McpSkill> served) {
        return customContext(instructions, organizationMemories, List.of(), personMemories, products,
                organizationSkills, List.of(), personSkills, List.of(), served);
    }

    /** @param groupMemories 적용되는 Group 의 memory, Group 이름 순 — 하나가 한 블록이다(Group 마다 켜진 memory 는 하나다) */
    static String customContext(String instructions, List<TurnCustomContext.Item> organizationMemories,
                                List<TurnCustomContext.Item> groupMemories, List<TurnCustomContext.Item> personMemories,
                                List<ProductSkills.Skill> products, List<TurnCustomContext.Item> organizationSkills,
                                List<TurnCustomContext.Item> groupSkills, List<TurnCustomContext.Item> personSkills,
                                List<McpSkill> served) {
        return customContext(instructions, organizationMemories, groupMemories, personMemories, products,
                organizationSkills, groupSkills, personSkills, List.of(), served);
    }

    /** @param marketSkills 그 사람이 마켓에서 고른 skill — 이름은 그 사람의 별칭이다 */
    static String customContext(String instructions, List<TurnCustomContext.Item> organizationMemories,
                                List<TurnCustomContext.Item> groupMemories, List<TurnCustomContext.Item> personMemories,
                                List<ProductSkills.Skill> products, List<TurnCustomContext.Item> organizationSkills,
                                List<TurnCustomContext.Item> groupSkills, List<TurnCustomContext.Item> personSkills,
                                List<TurnCustomContext.Item> marketSkills, List<McpSkill> served) {
        StringBuilder sb = new StringBuilder();
        if (!instructions.isBlank()) {
            sb.append("\n\n## Instructions from the MCP servers\n\n").append(instructions.strip());
        }
        List<CustomContextBlock.Line> lines = new ArrayList<>();
        products.forEach(p -> lines.add(new CustomContextBlock.Line(p.name(), p.when(),
                CustomContextBlock.PRODUCT_SKILLS)));
        organizationSkills.forEach(k -> lines.add(new CustomContextBlock.Line(k.name(), k.description(),
                CustomContextBlock.ORGANIZATION_SKILLS)));
        groupSkills.forEach(k -> lines.add(new CustomContextBlock.Line(k.name(), k.description(),
                CustomContextBlock.GROUP_SKILLS)));
        personSkills.forEach(k -> lines.add(new CustomContextBlock.Line(k.name(), k.description(),
                CustomContextBlock.USER_SKILLS)));
        marketSkills.forEach(k -> lines.add(new CustomContextBlock.Line(k.name(), k.description(),
                CustomContextBlock.MARKET_SKILLS)));
        served.forEach(k -> lines.add(new CustomContextBlock.Line(k.name(),
                k.description().strip().replaceAll("\\s+", " "), CustomContextBlock.DATA_SERVER_SKILLS)));
        String slot = CustomContextBlock.assemble(CustomContextBlock.memories(
                organizationMemories.stream().map(TurnCustomContext.Item::body).toList(),
                groupMemories.stream().map(m -> List.of(m.body())).toList(),
                personMemories.stream().map(TurnCustomContext.Item::body).toList()), CustomContextBlock.catalog(lines));
        if (!slot.isEmpty()) {
            sb.append("\n\n").append(slot);
        }
        return sb.toString().stripTrailing();
    }

    /**
     * 이 턴에 실릴 수 있는 조직·개인 memory·skill — 턴 시작에 읽는다. 읽지 못하면 그것 없이 턴을 간다: 바라던 지시 하나가 빠지는 것이
     * 질문을 막는 것보다 낫다. 개인 항목은 이 턴을 연 사람의 것뿐이다.
     */
    private TurnCustomContext customContextFor(Workflow workflow) {
        try {
            return customContexts.forTurn(workflow.initiator(), sessionUniverse());
        } catch (RuntimeException e) {
            log.warn("custom context could not be read for workflow {} — continuing without it: {}", workflow.id(),
                    e.toString());
            return TurnCustomContext.NONE;
        }
    }

    // 어느 Universe 에도 서지 않은 대화는 그 대화의 하한선(0)을 본다 — 그림 첨부의 하한선은 대화가 선 Universe 의 것이다.
    private Long universeOfConversation() {
        Long universe = sessionUniverse();
        return universe == null ? ChatSurfaceFloors.NO_UNIVERSE : universe;
    }

    // 대화의 Universe 는 저장소의 도장이 정본이다 — 저장소 없이 연 세션은 연 요청의 것을 쓴다.
    private Long sessionUniverse() {
        return store == null ? request.universeId()
                : store.universe(request.sessionId()).orElse(request.universeId());
    }

    // 이름이 Skill 의 인자다 — 제품 skill 과 겹친 custom skill 은 어느 쪽을 부른 것인지 가를 수 없어 싣지 않는다.
    static List<TurnCustomContext.Item> customSkillsOf(List<TurnCustomContext.Item> skills) {
        Set<String> products = new HashSet<>();
        ProductSkills.ALL.forEach(p -> products.add(p.name().strip().toLowerCase(Locale.ROOT)));
        return skills.stream()
                .filter(k -> !products.contains(k.name().strip().toLowerCase(Locale.ROOT))).toList();
    }

    /**
     * 마켓 skill 은 목록의 앞 것과 이름이 겹치면 싣지 않는다 — 같은 이름이면 {@code Skill} 이 앞 것을 부르므로 실려도 불리지 않고, 목록에
     * 같은 이름 두 줄은 모델을 헷갈리게 한다. 고를 때 겹치는 이름은 별칭으로 받지만, 그 뒤에 생긴 같은 이름의 skill 이 앞에 선다.
     */
    static List<TurnCustomContext.Item> marketSkills(List<TurnCustomContext.Item> market,
                                                     List<ProductSkills.Skill> products,
                                                     List<TurnCustomContext.Item> organization,
                                                     List<TurnCustomContext.Item> groups,
                                                     List<TurnCustomContext.Item> person) {
        Set<String> before = new HashSet<>();
        ProductSkills.ALL.forEach(p -> before.add(p.name().strip().toLowerCase(Locale.ROOT)));
        products.forEach(p -> before.add(p.name().strip().toLowerCase(Locale.ROOT)));
        for (List<TurnCustomContext.Item> layer : List.of(organization, groups, person)) {
            layer.forEach(k -> before.add(k.name().strip().toLowerCase(Locale.ROOT)));
        }
        return market.stream()
                .filter(k -> !before.contains(k.name().strip().toLowerCase(Locale.ROOT))).toList();
    }

    // ===== Group 이 끈 도구 =====

    // 세션은 여러 사람의 턴에 걸쳐 열려 있다 — 끈 도구는 세션이 아니라 그 턴의 게이트에 묻는다.
    private boolean disabled(Workflow workflow, String toolName) {
        return workflow.gate().turnsOff(toolName) || request.setup().disables(toolName);
    }

    private McpTools enabledOnly(Workflow workflow, McpTools tools) {
        List<ToolDefinition> defs = tools.defs().stream().filter(d -> !disabled(workflow, d.getName())).toList();
        Set<String> names = new HashSet<>(tools.names());
        names.removeIf(name -> disabled(workflow, name));
        return new McpTools(defs, names, tools.specs().stream().filter(t -> !disabled(workflow, t.name())).toList());
    }

    // ===== 도구 발견 =====

    /** MCP 서버가 지금 내놓는 도구. 목록을 못 받으면 직전 목록을 쓰고, 그것도 없으면 그 서버의 도구 없이 간다. */
    private McpTools discoverMcpTools(Workflow workflow) {
        try {
            List<McpToolSpec> specs = workflow.gate().listTools();
            List<ToolDefinition> defs = new ArrayList<>();
            Set<String> names = new HashSet<>();
            List<McpToolSpec> kept = new ArrayList<>();
            for (McpToolSpec spec : specs) {
                if (AskUserQuestionTool.NAME.equals(spec.name())) {
                    // 데이터 표면은 다른 MCP client 를 위해 이 이름을 내놓는다 — 정상 구성에서 매 턴 나는 일이라 사람에게 알리지 않는다.
                    log.debug("MCP tool '{}' is shadowed by the built-in tool of the same name", spec.name());
                    continue;
                }
                defs.add(ToolDefinition.builder().name(spec.name()).description(spec.description())
                        .parameters(spec.inputSchema().isEmpty() ? null : spec.inputSchema()).build());
                names.add(spec.name());
                kept.add(spec);
            }
            lastTools.put(cacheKey(workflow), new McpTools(defs, names, List.copyOf(kept)));
            // 붙은 서버가 여럿이면 목록을 못 낸 서버만 빠지고 나머지로 간다 — 그 서버마다 서버 하나일 때와 같은 줄을 남긴다.
            for (McpListFailure missing : workflow.gate().listFailures()) {
                Entry.Failure failure = TurnFailures.mcp(missing.server(), missing.cause());
                log.warn("tools/list failed ({}, using its previous tool list if any): {}", TurnFailures.line(failure),
                        missing.cause().toString());
                workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(), failure));
            }
            // 동의가 없는 서버는 빼고 간다 — 그 사람이 동의를 시작할 주소는 경고로 남는다. 모두 동의가 없으면 위에서 던져 턴이 끝난다.
            for (McpConsentRequired unconsented : workflow.gate().consentToTell()) {
                workflow.sink().emit(new OrchestratorEvent.Notice(workflow.id(), "warn", unconsented.getMessage()));
            }
            for (McpPcUnreached away : workflow.gate().pcUnreached()) {
                if (away.tellsPerson()) {
                    workflow.sink().emit(new OrchestratorEvent.Notice(workflow.id(), "warn", away.notice()));
                }
            }
        } catch (McpConsentRequired e) {
            throw e;
        } catch (RuntimeException e) {
            // 붙은 서버 하나가 목록을 내지 못해도 턴은 끝내지 않는다 — 그 서버가 붙지 않은 배포와 같은 결과로 간다(직전 목록이
            // 있으면 그것으로). 화면에는 어느 서버가 왜 — 서버가 준 글은 로그에만 남긴다.
            Entry.Failure failure = TurnFailures.mcp(mcpServerName(workflow), e);
            log.warn("tools/list failed ({}, {}): {}", TurnFailures.line(failure),
                    lastTools.containsKey(cacheKey(workflow)) ? "using the previous tool list"
                            : "continuing without its tools", e.toString());
            workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(), failure));
        }
        return lastTools.getOrDefault(cacheKey(workflow), McpTools.NONE);
    }

    /**
     * 이 턴이 쓸 도구 — MCP 서버의 것과 내장 {@code AskUserQuestion}·{@code Skill}·memory·skill 편집·{@code SearchWeb}·{@code FetchWeb}·작업 공간·{@code delegate}. Group 이 끈
     * 도구는 어디서 왔든 내놓지 않는다 — 내놓지 않은 이름은 불려도 실행기까지 가지 않는다({@link Toolbox#dispatch}).
     */
    private Toolbox toolbox(Workflow workflow, McpTools tools, String system, List<ProductSkills.Skill> products,
                            List<SkillTool.Held> held, List<McpSkill> skills, McpContext context,
                            DecodingRuleXargs decoding) {
        List<ToolDefinition> all = new ArrayList<>(tools.defs());
        ToolImages images = new ToolImages(() -> imageInput(workflow.initiator()));
        List<ToolHandler> handlers = new ArrayList<>(List.of(
                new CardToolHandler(workflow.gate(), CardToolHandler.screens(tools.specs()), List.copyOf(conversation), images),
                new McpToolHandler(workflow.gate(), tools.names(), images), new AskUserQuestionTool()));
        ToolScreenHandler attached = toolScreens == null ? null : toolScreens.handler(workflow.gate(), request.sessionId(),
                workflow.initiator(), tools.specs(), onlyServer(workflow), images);
        if (attached != null) {
            handlers.add(0, attached);
        }
        all.add(AskUserQuestionTool.definition());
        if (!products.isEmpty() || !held.isEmpty() || !skills.isEmpty()) {
            // 내장 Skill 도구가 같은 이름의 MCP 도구보다 앞선다.
            all.removeIf(d -> SkillTool.NAME.equals(d.getName()));
            all.add(SkillTool.definition());
            handlers.add(0, new SkillTool(workflow.gate(), products, held, skills));
        }
        if (contextEdits != null) {
            // 조직·Group·개인 memory·skill 을 읽고 고치는 도구 — 보는 것도 쓰는 것도 이 턴을 연 사람의 것이고, Group 은 이 대화의
            // Universe 에 적용되는 것이다. 내장이라 같은 이름의 MCP 도구보다 앞선다.
            String person = workflow.initiator();
            Long universe;
            try {
                universe = sessionUniverse();
            } catch (RuntimeException e) {
                // 읽지 못하면 연 요청의 것으로 — 적용되는 Group 이 좁아질 뿐 넓어지지 않는다.
                universe = request.universeId();
            }
            Set<String> contextTools = Set.of(ListContextsTool.NAME, GetContextTool.NAME, AddContextTool.NAME,
                    EditContextTool.NAME, DeleteContextTool.NAME);
            all.removeIf(d -> contextTools.contains(d.getName()));
            all.addAll(List.of(ListContextsTool.definition(), GetContextTool.definition(), AddContextTool.definition(),
                    EditContextTool.definition(), DeleteContextTool.definition()));
            handlers.add(0, new ListContextsTool(contextEdits, person, universe));
            handlers.add(0, new GetContextTool(contextEdits, person, universe));
            handlers.add(0, new AddContextTool(contextEdits, person, universe, workflow.gate()));
            handlers.add(0, new EditContextTool(contextEdits, person, universe, workflow.gate()));
            handlers.add(0, new DeleteContextTool(contextEdits, person, universe, workflow.gate()));
            if (areaTools != null && areaTools.offersOn(SettingBundle.CONTEXT, person)) {
                // 이 화면의 다른 영역(개인 항목의 켜고 끄기·commit, Approval Request, 다른 사람의 항목, 가져오기)은 새 도구 없이 그 화면의
                // 읽기·쓰기 도구의 area 인자다.
                mountContextAreas(all, handlers, person, workflow);
            }
        }
        if (offersTriggerTools(workflow)) {
            // 사람이 연 턴마다 — 자기 Conversation Trigger 와 읽을 수 있는 끝난 턴. 트리거의 skill 은 이 턴이 불러올 수 있는 것 가운데
            // 하나다. 내장이라 같은 이름의 MCP 도구보다 앞선다.
            Set<String> loadable = new HashSet<>();
            products.forEach(p -> loadable.add(p.name()));
            held.forEach(h -> loadable.add(h.name()));
            skills.forEach(k -> loadable.add(k.name()));
            all.removeIf(d -> TriggerTools.NAMES.contains(d.getName()));
            all.addAll(triggerTools.definitions());
            handlers.addAll(0, triggerTools.handlers(workflow.initiator(), universeOrOpened(),
                    request.sessionId(), workflow.gate(), workflow.zone(), loadable));
        }
        if (readsAuditLog(workflow.initiator())) {
            // quring 의 Audit Log — 읽는 역할을 가진 사람의 턴에만 싣는다(quvi-data 의 ReadAuditLog 처럼). 범위와 거절은 부를 때마다
            // 다시 잰다. 내장이라 같은 이름의 MCP 도구보다 앞선다.
            all.removeIf(d -> ReadAgentAuditLogTool.NAME.equals(d.getName()));
            all.add(ReadAgentAuditLogTool.definition());
            handlers.add(0, new ReadAgentAuditLogTool(auditLog, workflow.initiator(), workflow.zone()));
        }
        if (offersOperationTools(workflow.initiator())) {
            // quring 자신의 로그·턴 이력·운영 상태 — System Admin 의 턴에만 싣는다. 역할은 부를 때마다 다시 잰다. 내장이라 같은 이름의
            // MCP 도구보다 앞선다 — quvi-data 의 GetLog·ListWorkflows·GetWorkflowTrace 와 이름이 달라 둘 다 선다.
            all.removeIf(d -> OperationTools.NAMES.contains(d.getName()));
            all.addAll(operationTools.definitions());
            handlers.addAll(0, operationTools.handlers(workflow.initiator(), systemAdmin, workflow.zone(),
                    this::operationBudgetChars));
        }
        if (desktopLogs != null && workflow.initiator() != null) {
            // 그 사람의 데스크톱 앱 로그와 PC 의 점검 — 역할을 묻지 않고 자기 것에만 닿는다.
            all.removeIf(d -> DesktopLogTools.NAMES.contains(d.getName()));
            all.addAll(DesktopLogTools.definitions());
            handlers.addAll(0, desktopLogs.handlers(workflow.initiator(), request.sessionId(), this::operationBudgetChars));
            PcFileTools.Turn pcFiles = desktopLogs.files().turn(workflow.initiator(), request.sessionId(),
                    hasWorkspace(workflow) ? request.workspace().files() : null, workflow.zone(), name -> disabled(workflow, name),
                    (control, call, tool, image) -> images.show(control, tool, image));
            pcFiles.definitions().forEach(made -> all.removeIf(d -> made.getName().equals(d.getName())));
            all.addAll(pcFiles.definitions());
            handlers.addAll(0, pcFiles.handlers());
        }
        if (areaTools != null && workflow.initiator() != null) {
            // 화면의 설정·운영을 읽고 확인 카드로 고치는 도구 — 그 묶음에서 읽거나 쓸 영역이 있는 사람의 턴에만 싣는다. 영역마다의 판정은 부를
            // 때마다 다시 한다. 내장이라 같은 이름의 MCP 도구보다 앞선다.
            all.removeIf(d -> AreaTools.NAMES.contains(d.getName()));
            all.addAll(areaTools.definitions(workflow.initiator()));
            handlers.addAll(0, areaTools.handlers(workflow.initiator(), workflow.gate(), areaFiles(workflow)));
        }
        if (webSearch != null && webSearch.on()) {
            // 내장 검색이 같은 이름의 MCP 도구보다 앞선다. 백엔드인 MCP 검색 도구는 SearchWeb 으로만 부른다 — 목록에서 뺀다.
            String backendTool = webSearch.mcpTool();
            all.removeIf(d -> SearchWebTool.NAME.equals(d.getName()) || d.getName().equals(backendTool));
            all.add(SearchWebTool.definition());
            handlers.add(0, new SearchWebTool(workflow.gate(), webSearch));
            if (webPages != null) {
                // 주소로 읽기는 검색과 같은 배포 선택을 따른다 — 검색을 끈 배포는 바깥으로 아무 요청도 내지 않는다.
                all.removeIf(d -> FetchWebTool.NAME.equals(d.getName()));
                all.add(FetchWebTool.definition());
                var ws = hasWorkspace(workflow) ? request.workspace() : null;
                handlers.add(0, new FetchWebTool(workflow.gate(), webPages, webSearch::on, ws == null ? null : ws.files(),
                        ws == null ? null : ws.userId(), request.sessionId(), this::readBudgetChars));
            }
        }
        if (hasWorkspace(workflow)) {
            // 작업 공간 도구는 내장이라 같은 이름의 MCP 도구보다 앞선다 — 목록에서 MCP 쪽을 뺀다.
            all.removeIf(d -> BashTool.NAME.equals(d.getName()) || WriteFileTool.NAME.equals(d.getName()));
            var ws = request.workspace();
            all.add(BashTool.definition(ws.executor().shell(), turnSettings.toolLimits().timeout()));
            // placements·endpoints 는 행이 있는 quvi 도구가 이 턴에 있을 때만 모델에게 보인다.
            var data = WriteFileTool.DataAccess.of(workflow.gate(), tools.specs(), name -> disabled(workflow, name),
                    settings.saveResultMaxRows());
            all.add(WriteFileTool.definition(data));
            handlers.add(0, new BashTool(ws.files(), ws.executor(), ws.extracts(), ws.userId(),
                    request.sessionId(), this::readBudgetChars, () -> imageInput(ws.userId()), turnSettings.toolLimits().timeout()));
            handlers.add(0, new WriteFileTool(ws.files(), ws.userId(), request.sessionId(), data));
        }
        String pageTool = ResultTables.pageTool(tools.specs().stream()
                .filter(t -> !workflow.gate().ofOwnServer(t.name())).toList());
        if (hasWorkspace(workflow) && pageTool != null) {
            // 붙은 서버가 결과 표를 page 로 낼 때만 — 없으면 저장할 표가 없다.
            var ws = request.workspace();
            all.removeIf(d -> SaveResultToFileTool.NAME.equals(d.getName()));
            all.add(SaveResultToFileTool.definition());
            handlers.add(0, new SaveResultToFileTool(workflow.gate(), pageTool, ws.files(), ws.userId(),
                    request.sessionId(), settings.saveResultMaxRows()));
        }
        if (makesToolScreens(workflow, tools)) {
            var ws = request.workspace();
            all.removeIf(d -> SaveToolResultTool.NAME.equals(d.getName()));
            all.add(SaveToolResultTool.definition());
            handlers.add(0, toolScreens.saver(workflow.gate(), request.sessionId(), tools.specs(), onlyServer(workflow), ws.files(),
                    ws.userId()));
        }
        // 자식도 끈 도구를 받지 않는다 — 목록을 넘기기 전에 거른다.
        all.removeIf(d -> disabled(workflow, d.getName()));
        // 자식(서브에이전트)에는 계획과 Canvas 를 주지 않는다 — 계획은 턴의 것이고, 화면은 부모의 질문 대기 하나로만 기다린다.
        List<ToolDefinition> childDefs = List.copyOf(all);
        List<ToolHandler> childHandlers = List.copyOf(handlers);
        String key = cacheKey(workflow);
        all.removeIf(d -> UpdatePlanTool.NAME.equals(d.getName()));
        all.add(UpdatePlanTool.definition());
        handlers.add(0, new UpdatePlanTool(todos -> plans.put(key, todos)));
        if (hasWorkspace(workflow)) {
            var ws = request.workspace();
            Set<String> canvasTools = Set.of(OpenInCanvasTool.NAME, LoadFromCanvasTool.NAME, LookAtCanvasTool.NAME,
                    ControlCanvasTool.NAME);
            all.removeIf(d -> canvasTools.contains(d.getName()));
            all.addAll(List.of(OpenInCanvasTool.definition(), LoadFromCanvasTool.definition(),
                    LookAtCanvasTool.definition(), ControlCanvasTool.definition(settings.canvasControlMaxSteps())));
            handlers.add(0, new OpenInCanvasTool(ws.files(), ws.userId(), request.sessionId(),
                    settings.canvasControlWaitMs()));
            handlers.add(0, new LoadFromCanvasTool(ws.files(), ws.userId(), request.sessionId(),
                    settings.canvasControlWaitMs()));
            handlers.add(0, new LookAtCanvasTool(ws.files(), ws.userId(), request.sessionId(),
                    settings.canvasLookWaitMs(), (control, call, image) -> images.show(control, LookAtCanvasTool.NAME, image)));
            handlers.add(0, new ControlCanvasTool(settings.canvasControlWaitMs(), settings.canvasControlMaxSteps()));
            if (appSaves != null && workflow.initiator() != null) {
                // 초안을 그 사람의 앱으로 — 사람이 연 턴에만 선다. 판정은 부를 때마다 다시 하고, 쓰기는 확인 카드를 승인한 뒤에만 한다.
                // 앞서 저장된 정의로 돌아가는 길도 함께 선다 — 불러온 정의는 Canvas 의 초안이고, 되돌리는 것은 SaveAsApp 의 저장이다.
                Set<String> appTools = Set.of(SaveAsAppTool.NAME, ListAppReportVersionsTool.NAME,
                        LoadAppReportVersionTool.NAME);
                all.removeIf(d -> appTools.contains(d.getName()));
                all.addAll(List.of(SaveAsAppTool.definition(), ListAppReportVersionsTool.definition(),
                        LoadAppReportVersionTool.definition()));
                handlers.add(0, new SaveAsAppTool(ws.files(), workflow.initiator(), request.sessionId(), appSaves,
                        workflow.gate()));
                handlers.add(0, new ListAppReportVersionsTool(workflow.initiator(), appSaves));
                handlers.add(0, new LoadAppReportVersionTool(ws.files(), workflow.initiator(), request.sessionId(),
                        appSaves));
            }
            if (appTransfers != null && workflow.initiator() != null) {
                // 앱을 파일로, 파일을 앱으로 — 파일이 작업 공간에 살아서 작업 공간이 있는 턴에만 선다. 가져오기는 확인 카드를 승인한 뒤에만 쓴다.
                Set<String> transferTools = Set.of(ExportAppTool.NAME, ImportAppTool.NAME);
                all.removeIf(d -> transferTools.contains(d.getName()));
                all.addAll(List.of(ExportAppTool.definition(), ImportAppTool.definition()));
                ReportConversions.DataSurface surface = ReportConversions.DataSurface.over(workflow.gate());
                handlers.add(0, new ExportAppTool(ws.files(), workflow.initiator(), request.sessionId(), appTransfers,
                        surface));
                handlers.add(0, new ImportAppTool(ws.files(), workflow.initiator(), request.sessionId(), appTransfers,
                        workflow.gate()));
            }
        }
        if (workflow.appScreen()) {
            // 앱을 띄운 화면이 연 턴에서는 같은 이름의 도구가 그 앱에게 간다 — 작업 공간이 없어도 선다.
            all.removeIf(d -> ControlCanvasTool.NAME.equals(d.getName()));
            all.add(ControlCanvasTool.appDefinition(settings.canvasControlMaxSteps()));
            handlers.add(0, ControlCanvasTool.forApp(settings.canvasControlWaitMs(), settings.canvasControlMaxSteps()));
        }
        if (reportMoves != null && workflow.initiator() != null && tools.names().contains(ReportMoves.LIST)) {
            // 옮기기는 사람이 화면의 확인 창에서 한다 — 도구는 옮긴 뒤 원본을 지워 달라는 말에만 선다. 데이터 표면이 보고서 목록을 내놓는 턴에서만.
            all.removeIf(d -> DeleteMovedReportTool.NAME.equals(d.getName()));
            all.add(DeleteMovedReportTool.definition());
            handlers.add(0, new DeleteMovedReportTool(workflow.initiator(), reportMoves, workflow.gate()));
        }
        SessionTools.Offer sessionTools = request.sessionTools().forTurn(workflow.initiator(), workflow.zone());
        if (sessionTools != null) {
            // 자식의 목록을 뜬 뒤라 서브에이전트에게는 가지 않는다. 내장이라 같은 이름의 MCP 도구보다 앞선다.
            List<ToolDefinition> own = sessionTools.definitions();
            all.removeIf(d -> own.stream().anyMatch(o -> o.getName().equals(d.getName())));
            all.addAll(own);
            handlers.addAll(0, sessionTools.handlers(() -> all.stream().map(ToolDefinition::getName)
                    .collect(Collectors.toSet()), workflow.gate()));
        }
        all.removeIf(d -> disabled(workflow, d.getName()));
        if (maxSubagents() > 0 && maxDepth() >= 1 && !disabled(workflow, DelegateTool.NAME)) {
            // 자식은 같은 핸들러(같은 MCP 클라이언트·같은 토큰)로 도구를 부른다 — 게이트와 신원이 부모와 같다.
            DelegateTool delegate = new DelegateTool(new DelegateTool.Config(llm, compactor(WorkflowRecorder.NONE), budgetTokens(),
                    childDefs, childHandlers, workflow.gate(), system + "\n\n" + SUBAGENT_PROMPT, workflow.budget(),
                    workflow.sink(), maxSubagents(), turnSettings.subagentSeconds(), turnSettings.toolLimits(),
                    llmCacheKey(), decoding == null ? null : decoding::forSubagent));
            all.add(DelegateTool.definition());
            handlers.add(delegate);
        }
        // 붙은 서버의 도구는 모두 Deferred — 그 서버의 묶음 하나로 서고, 펼칠 때는 그 서버의 instructions 첫 문장이 말한다.
        // 같은 이름의 내장 도구가 앞선 이름은 서버의 것이 아니다 — 정의가 서버가 낸 그것인 것만 센다.
        List<String> served = all.stream().filter(tools.defs()::contains).map(ToolDefinition::getName).toList();
        String server = context.serverName() != null && !context.serverName().isBlank() ? context.serverName()
                : mcpServerName(workflow) != null ? mcpServerName(workflow) : "MCP server";
        Map<String, String> toolServers = workflow.gate().toolServers();
        ToolDeferral.ServerGroups groups = toolServers.isEmpty()
                ? ToolDeferral.ServerGroups.of(server, served, context.instructions())
                : ToolDeferral.ServerGroups.of(toolServers, served, context.servers().stream().collect(
                        Collectors.toMap(McpContext.ServerInstructions::name, McpContext.ServerInstructions::instructions,
                                (a, b) -> a)));
        return new Toolbox(all, handlers).asking(workflow.gate()).deferring(conversation, Set.of(), groups);
    }

    private boolean offersTriggerTools(Workflow workflow) {
        return triggerTools != null && workflow.initiator() != null;
    }

    // 읽지 못하면 연 요청의 것으로 — 새 트리거가 설 Universe 가 좁아질 뿐 넓어지지 않는다.
    private Long universeOrOpened() {
        try {
            return sessionUniverse();
        } catch (RuntimeException e) {
            return request.universeId();
        }
    }

    private boolean offersOperationTools(String person) {
        return operationTools != null && isSystemAdmin(person);
    }

    private void mountContextAreas(List<ToolDefinition> all, List<ToolHandler> handlers, String person, Workflow workflow) {
        SettingBundle bundle = SettingBundle.CONTEXT;
        for (int i = 0; i < all.size(); i++) {
            ToolDefinition d = all.get(i);
            if (bundle.readTool().equals(d.getName())) {
                all.set(i, areaTools.mountRead(d, bundle));
            } else if (bundle.editTool().equals(d.getName())) {
                all.set(i, areaTools.mountEdit(d, bundle));
            }
        }
        for (int i = 0; i < handlers.size(); i++) {
            ToolHandler h = handlers.get(i);
            if (h instanceof ListContextsTool) {
                handlers.set(i, areaTools.mountRead(h, bundle, person));
            } else if (h instanceof EditContextTool) {
                handlers.set(i, areaTools.mountEdit(h, bundle, person, workflow.gate(), areaFiles(workflow)));
            }
        }
    }

    // 대화에 올라온 파일을 읽는 길 — 작업 공간이 있는 턴에만 있다. 영역이 파일을 받는 일(가져오기)이 쓴다.
    private AreaFiles areaFiles(Workflow workflow) {
        if (!hasWorkspace(workflow) || workflow.initiator() == null) {
            return null;
        }
        var ws = request.workspace();
        String person = workflow.initiator();
        return (name, maxBytes) -> {
            try {
                Optional<Path> path = ws.files().resolve(person, request.sessionId(), name.strip());
                if (path.isEmpty() || !Files.isRegularFile(path.get())) {
                    throw SettingRefusal.invalid("'" + name + "' is not in this conversation — take the name from ls.");
                }
                if (Files.size(path.get()) > maxBytes) {
                    throw SettingRefusal.invalid("'" + name + "' is larger than " + maxBytes + " bytes.");
                }
                return Files.readAllBytes(path.get());
            } catch (IOException e) {
                throw SettingRefusal.invalid("Could not read '" + name + "': " + ws.files().failureReason(e));
            }
        };
    }

    private boolean readsAuditLog(String person) {
        if (auditLog == null || person == null) {
            return false;
        }
        try {
            return auditLog.reads(person);
        } catch (RuntimeException e) {
            log.warn("whether {} reads the Audit Log could not be read — the tool is not offered: {}", person,
                    e.toString());
            return false;
        }
    }

    private int maxSubagents() {
        return turnSettings.maxSubagents();
    }

    private int maxDepth() {
        return settings.maxDepth();
    }

    // ===== 계획 =====

    private String planBlock(Workflow workflow) {
        String carried = UpdatePlanTool.carried(plans.get(cacheKey(workflow)));
        return carried == null ? "" : carried + "\n";
    }

    // ===== 이어 물을 질문 =====

    /**
     * 끝난 턴 뒤에 이어 물을 질문을 만들 재료를 뽑는다. 마지막이 에이전트의 마지막 말이 아니면(도구 호출로 끝남) 만들지 않고,
     * 턴이 사람을 기다리며 끝났거나(답 없는 {@code AskUserQuestion}·계정 연결 요구) 답을 받지 못한 카드를 열어 두었어도 만들지
     * 않는다.
     */
    private FollowUpRequest followUpRequest(Workflow workflow) {
        if (conversation.isEmpty()) {
            return null;
        }
        LlmMessage last = conversation.get(conversation.size() - 1);
        if (!"assistant".equals(last.getRole()) || (last.getToolCalls() != null && !last.getToolCalls().isEmpty())
                || last.getContent() == null || last.getContent().isBlank() || endedWaitingForPerson()
                || workflow.control().leftQuestionOpen()) {
            return null;
        }
        // 모델이 받는 대화에서 고르지 않는다 — 거기에는 도구가 연 그림과 도중에 접은 요약도 user 메시지로 선다.
        String asked = recentWords.lastOf(workflow.initiator());
        return asked == null ? null
                : new FollowUpRequest(asked, last.getContent(), recentWords.styleSamplesOf(workflow.initiator()));
    }

    /**
     * 턴이 끝난 뒤에 이어 물을 질문을 백그라운드에서 LLM 한 번으로 만들어 {@code followUps} Node 로 낸다. 던지지 않고 다시 부르지
     * 않는다 — 보조라 실패하면 내지 않을 뿐이다.
     */
    private void startFollowUps(Workflow workflow, FollowUpRequest followUp) {
        String cacheKey = llmCacheKey();
        Thread worker = new Thread(() -> {
            List<String> questions = FollowUpQuestions.ask(llm, followUp.asked(), followUp.answered(),
                    followUp.styleSamples(), workflow.language(), cacheKey, workflow.id(), workflow.recorder());
            showFollowUps(workflow, questions);
        }, "follow-ups");
        worker.setDaemon(true);
        worker.start();
    }

    // 턴이 끝난 뒤에 온다 — 그 사이 사람이 새 말을 보냈거나 대화가 닫혔으면 내지 않는다.
    private void showFollowUps(Workflow workflow, List<String> questions) {
        synchronized (lock) {
            if (questions.isEmpty() || closed || running != null || !workflow.id().equals(endedWorkflowId)) {
                return;
            }
            workflow.sink().emit(new OrchestratorEvent.EntryCompleted(workflow.id(),
                    new Entry.FollowUps(newId("followups"), questions)));
        }
    }

    // 마지막 말 바로 앞의 도구 결과가 사람을 기다린다는 것이면, 그 말은 답이 아니라 사람에게 할 일을 알리는 말이다.
    // 사람이 끊은 다른 도구의 INTERRUPTED 는 턴을 끝내지 않는다 — 질문의 것만 본다.
    private boolean endedWaitingForPerson() {
        Set<String> questions = new HashSet<>();
        int i = conversation.size() - 2;
        while (i >= 0 && "tool".equals(conversation.get(i).getRole())) {
            i--;
        }
        if (i >= 0 && conversation.get(i).getToolCalls() != null) {
            for (ToolCall call : conversation.get(i).getToolCalls()) {
                if (AskUserQuestionTool.NAME.equals(call.getName())) {
                    questions.add(call.getId());
                }
            }
        }
        for (int j = i + 1; j < conversation.size() - 1; j++) {
            LlmMessage result = conversation.get(j);
            String code = ToolResponse.errorCode(result.getContent());
            if (ToolResponse.USER_ACTION_REQUIRED.equals(code)
                    || (ToolResponse.INTERRUPTED.equals(code) && questions.contains(result.getToolCallId()))) {
                return true;
            }
        }
        return false;
    }

    // ===== 압축 =====

    private ContextCompactor compactor(WorkflowRecorder recorder) {
        int window = contextWindow();
        // 요약 호출의 입력 상한 — 창에서 출력 예약분을 뺀 값(글자 ≈ 토큰, 1:1). 창을 모르면 보수적인 값.
        int maxInputChars = window > 0 ? Math.max(inputCeiling(window, llm.get().getLlmConfig().outputReserveTokens()), 8_000)
                : 60_000;
        return new ContextCompactor(new LlmSummarizer(llm, maxInputChars, llmCacheKey(), recorder));
    }

    private int budgetTokens() {
        int window = contextWindow();
        double ratio = turnSettings.compactRatio();
        if (window <= 0 || ratio <= 0) {
            return 0;
        }
        return (int) (inputCeiling(window, llm.get().getLlmConfig().outputReserveTokens()) * ratio);
    }

    // 입력의 천장 = 창 − 출력 예약분. 출력 상한이 창 이하가 아니면(작은 창의 모델) 뺄 수 없어 창의 절반을 쓴다 — 음수나 0 이면
    // 압축 임계가 사라져 압축이 걸리지 않는다. 요청마다 출력은 창에 맞춰 줄어든다(ModelTokenCalibration#capOutput).
    static int inputCeiling(int window, int maxTokens) {
        int room = window - Math.max(0, maxTokens);
        return room > 0 ? room : window / 2;
    }

    // 읽는 도구 호출 한 번이 돌려줄 수 있는 양 — 모델 창의 일부(글자 ≈ 토큰, 1:1). 창을 모르면 보수적인 값.
    private int readBudgetChars() {
        int window = contextWindow();
        return window > 0 ? Math.max(1_024, (int) (window * READ_BUDGET_FRACTION)) : 20_000;
    }

    // 운영 도구는 모델이 없을 때 가장 필요하다 — 모델 창을 읽지 못해도 도구는 기본 몫으로 답한다.
    private int operationBudgetChars() {
        try {
            return readBudgetChars();
        } catch (RuntimeException e) {
            return 20_000;
        }
    }

    private Integer cachedWindow;

    private int contextWindow() {
        if (cachedWindow == null) {
            LlmClient client = llm.get();
            Integer configured = client.getLlmConfig().getContextWindowTokens();
            if (configured != null) {
                cachedWindow = configured;
            } else {
                try {
                    // 설정 화면이 읽는 캐시를 거친다 — 여기서 못 읽은 창도 그 모델에 표시된다.
                    cachedWindow = client.supportsContextWindowFetch()
                            ? ProviderWindowCache.shared().get(client.getLlmConfig(), client::fetchContextWindow).orElse(0)
                            : 0;
                } catch (RuntimeException e) {
                    log.info("모델 창을 읽지 못해 압축 임계를 쓰지 않는다: {}", e.toString());
                    cachedWindow = 0;
                }
            }
        }
        return cachedWindow;
    }

    // ===== 실패 =====

    // 같은 대화의 요청은 provider 의 같은 cache(같은 machine)로 간다 — gateway 가 이 키를 세션 header 로 받는다.
    private String llmCacheKey() {
        return LlmCacheKey.of(request.sessionId());
    }

    private String providerName() {
        try {
            return llm.get().getLlmConfig().getModelType();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // 이 턴의 사람이 만나는 첫 서버 — 만나지 않는 서버의 주소가 그 사람의 화면과 모델에 가지 않게.
    private String mcpServerName(Workflow workflow) {
        return request.servers().stream().filter(s -> s.address() != null && workflow.gate().meets(s.name())).findFirst()
                .map(s -> s.address().getHost()).orElse(null);
    }

    // ===== 이벤트 =====

    private void emit(OrchestratorEvent event) {
        try {
            publisher.submit(event);
        } catch (IllegalStateException e) {
            log.debug("event after the publisher closed: {}", event.getClass().getSimpleName());
        }
    }

    private static String newId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String resource(String path) {
        try (InputStream in = NativeLoopSession.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("resource not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
