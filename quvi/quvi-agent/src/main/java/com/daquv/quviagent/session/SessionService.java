package com.daquv.quviagent.session;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Flow;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.apps.DeploymentReads;
import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.NumberedReading;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.StopCause;
import com.daquv.quviagent.adapter.ToolChoice;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.WorkflowBusyException;
import com.daquv.quviagent.adapter.TurnNotStarted;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.LimitKind;
import com.daquv.quviagent.credential.OrchestratorAccounts;
import com.daquv.quviagent.credential.OrchestratorCredentials;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.contract.AppsApi;
import com.daquv.quviagent.contract.Entries;
import com.daquv.quviagent.contract.SessionApi;
import com.daquv.quviagent.identity.InquiryPurposeHolds;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.SessionUniverse;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.ReusedReads;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PersonalServers;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.CallLines;
import com.daquv.quviagent.relay.CardEdits;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolFiles;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.relay.WorkspaceToolFiles;
import com.daquv.quviagent.runtime.loop.TurnFailures;
import com.daquv.quviagent.runtime.tool.ResultTables;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.BashTool;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.settings.ChatSurfaceFloors;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.store.SessionStore.HandedCard;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.Member;
import com.daquv.quviagent.store.SessionStore.Chosen;
import com.daquv.quviagent.support.PersonTags;
import com.daquv.quviagent.toolscreen.ToolResultStore;
import com.daquv.quviagent.toolscreen.ToolScreenStore;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.FileBody;
import com.daquv.quviagent.workspace.NoRoomException;
import com.daquv.quviagent.workspace.ReducedImage;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.WorkspaceFileKinds;
import com.daquv.quviagent.workspace.WorkspaceImages;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

/**
 * 대화 API 의 일 — 대화를 만들고 말을 받고 확인·답·중지를 전하고 참가자를 더하고 내보낸다. 모든 입구는 부른 사람({@code person})을
 * 받아 그 사람이 참가자인 대화만 본다.
 *
 * <p>불변식: 대화는 참가자만 읽고 고친다 — 참가자가 아닌 사람의 id 는 없는 대화와 같다. 에이전트는 사람이 {@code @이름} 으로 부를 때만
 * 말하되(사람이 한 명뿐인 대화는 메시지마다), 도구는 그 턴을 일으킨 사람의 권한으로 부른다 — 대화 소유자의 권한이 아니다. 열린 세션은
 * 이 프로세스 메모리에만 있고 대화 기록은 저장소가 가진다(프로세스가 죽으면 다음 말이 저장소에서 다시 연다).
 */
@Slf4j
final class SessionService implements SandboxLeftBy {

    private static final int RETRY_MEMORY = 1024;
    /** 보이스로 한 부탁을 글로 고쳐 보냈다는 표시 — {@code voice.prompt} 가 안다. */
    static final String CORRECTED = "[Corrected by typing]";
    private static final Pattern TALK_ID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Set<String> VOICE_SIDES = Set.of(Entry.VoiceTalk.BY_PERSON, Entry.VoiceTalk.BY_VOICE,
            Entry.VoiceTalk.BY_ROOM, Entry.VoiceTalk.BY_FAR, Entry.VoiceTalk.BY_PICTURE, Entry.VoiceTalk.BY_GAP);
    private static final long TURN_END_WAIT_MS = 5_000;

    /** 호출자의 입력이 틀렸다 — {@code code} 는 계약의 오류 코드. */
    static final class Rejected extends RuntimeException {
        private final String code;

        Rejected(String code, String message) {
            super(message);
            this.code = code;
        }

        String code() {
            return code;
        }
    }

    /** @param workflowId 턴 없이 쌓인 말이면 null */
    record Said(String workflowId, String mode) {
    }

    private static final int MAX_NAME = 64;
    private static final Set<String> EFFORTS = Set.of("none", "low", "medium", "high");
    private static final int MAX_MODEL = 255;

    /** 사람이 고를 수 있는 모델 — 등록부가 없는 배포는 {@link #NONE}: 계정의 기본이 없고 아무것도 거르지 않는다. */
    interface ModelChoices {
        ModelChoices NONE = new ModelChoices() {
            @Override
            public String accountDefault(String person) {
                return null;
            }

            @Override
            public boolean refuses(String person, Long universe, String model) {
                return false;
            }

            @Override
            public boolean refusesConversation(String person, Long universe, String model) {
                return false;
            }
        };

        /** @return 그 사람의 계정 기본 모델(열린 것), 없으면 null */
        String accountDefault(String person);

        /**
         * 대화가 고른 모델이 그 사람에게 열리지 않은 등록 모델인가.
         *
         * @param universe 대화가 선 Universe — 그 대화에 적용되는 Group 이 좁힌 것을 본다. null 이면 어느 Universe 에도 서지 않은 대화
         */
        boolean refuses(String person, Long universe, String model);

        /**
         * 대화가 이 모델(고르지 않았으면 null — 그 사람의 기본이 답한다)로 열릴 수 없는가 — 그 대화에 적용되는 Group 이 그 모델을
         * 허락하지 않거나, 허락한 것이 하나도 없다(PID-I31).
         */
        boolean refusesConversation(String person, Long universe, String model);

        /**
         * 오케스트레이터를 정해 지명한 모델을 대화에 둘 값으로 — {@code LlmModels#namedModel}. 등록부가 없으면 그대로다.
         *
         * @throws IllegalArgumentException 받지 않는 값
         */
        default String named(String person, Long universe, String orchestrator, String model) {
            return model == null || model.isBlank() ? null : model.strip();
        }
    }

    /** 사람의 Universe — 그 사람이 구성원인 Group 이 닿는 것. 계정이 없거나 쓸 수 없으면 비어 있다. */
    interface Universes {
        Universes NONE = new Universes() {
            @Override
            public List<Long> of(String person) {
                return List.of();
            }

            @Override
            public Long defaultOf(String person) {
                return null;
            }
        };

        List<Long> of(String person);

        /** 대화가 Universe 를 고르지 않았을 때 설 곳 — 없으면 null. */
        Long defaultOf(String person);
    }

    private OrchestratorAdapters adapters;
    private final SessionStore store;
    private final Relay relay;
    private final SessionSettings settings;
    private final PersonRuns runs;
    private final PersonMcpTokens mcpTokens;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Executor executor;
    private final SessionWorkspaceService files;
    private final WorkspaceExtracts extracts;
    // 글을 뽑지 못했고 자기 셸을 쓰는 오케스트레이터에게 아직 알리지 않은 파일, 대화마다.
    private final Map<String, List<WorkspaceExtracts.Unreadable>> undrawn = new ConcurrentHashMap<>();
    private final Function<String, Map<String, String>> choicesOf;
    private final Universes universes;
    private final Map<String, OrchestratorSession> live = new ConcurrentHashMap<>();
    // 화면 도구의 물음을 부른 사람의 화면에 맡기는 표 — 없으면(시험의 손 조립) 쓰는 화면 도구는 묻지 못해 거절로 끝난다.
    private ScreenAsks screenAsks;
    private OrchestratorCredentials credentials = new OrchestratorCredentials(CredentialSource.none(), CredentialSource.none());
    private URI orchestratorRelay;
    private RelayTools.Services relayToolServices;
    private OrchestratorInstructions instructions;
    private ClientMarks clientMarks = ClientMarks.NONE;
    private BiFunction<String, Long, ToolRules> toolRules = (person, universe) -> ToolRules.NONE;
    private ModelChoices modelChoices = ModelChoices.NONE;
    private SessionToolset sessionToolset = SessionToolset.NONE;
    private volatile Predicate<String> desktopLinked = person -> false;
    private volatile CommandsLeft commandsLeft = CommandsLeft.NONE;
    private FollowUpsFor followUps = (owner, universe, model) -> OrchestratorBridge.FollowUps.NONE;
    // 다른 사람의 에이전트가 그 사람에게 물은 카드 — 대화의 기록이 아니라 따로 읽는다.
    private volatile AskCards askCards;
    private BiConsumer<String, String> afterSaid = (sessionId, person) -> { };
    // 말 속의 사람을 태그로 세우는 일 — 둘째 값은 사람이 아니라 에이전트를 부르는 이름들이다.
    private Tagging tagging = (text, writer, agents) -> text;
    private Predicate<String> unreachable = person -> false;
    // 로그인이 든 조회 목적 — 없으면(Spring 밖 조립) 목적을 고르는 길이 없다.
    private InquiryPurposeHolds purposes;
    // live 의 세션이 마지막으로 본 턴 — 그 뒤에 다른 인스턴스가 돌린 턴은 열린 세션의 기억에 없다.
    private final Map<String, String> seenTurn = new ConcurrentHashMap<>();
    // live 의 세션이 열린 때 대화가 고른 것 — 다른 인스턴스가 바꾼 고름을 턴 앞에서 알아보는 데 쓴다.
    private final Map<String, OpenedOn> openedOn = new ConcurrentHashMap<>();
    // 백그라운드 작업을 끝냈다는 줄 — 턴이 서야 기록할 수 있어, 턴이 거절되면 다음에 서는 턴까지 쥔다.
    private final Map<String, Entry.Failure> backgroundEnded = new ConcurrentHashMap<>();
    // 앞 사람의 백그라운드 작업을 보았지만 아직 끝냈다고 말할 수 없는 대화 — 세션을 닫은 뒤의 다음 시도에서는 보이지 않을 수 있다.
    private final Set<String> leftRunning = ConcurrentHashMap.newKeySet();
    // 턴이 돌았지만 기록에 서지 못한 사람 — 저장소의 마지막 턴에는 없지만 샌드박스에 프로세스를 남겼을 수 있다.
    private final Map<String, String> unrecorded = new ConcurrentHashMap<>();
    // 샌드박스를 비운 때의 마지막 턴 — 그 턴의 사람이 남긴 것은 이제 없다. 다음 턴이 기록에 서면 저절로 맞지 않게 된다.
    private final Map<String, String> clearedAfter = new ConcurrentHashMap<>();
    private final Map<String, Object> turnLocks = new ConcurrentHashMap<>();
    // 턴을 여는 쪽이 읽기로, 대화를 다른 계정으로 옮기는 쪽이 쓰기로 쥔다.
    private final Map<String, ReadWriteLock> accountMoves = new ConcurrentHashMap<>();
    // 턴을 여는 중인 부름 — 턴의 줄도 열린 세션의 턴도 아직 없는 사이에 이 인스턴스를 비었다고 세지 않는다.
    private final AtomicInteger opening = new AtomicInteger();
    // 인스턴스가 하나인 배포에서는 null 이다.
    private TurnPlace place;
    private final Map<String, Object> retries = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object> eldest) {
            return size() > RETRY_MEMORY;
        }
    };

    /**
     * @param choicesOf 사람 키 → 그 사람이 고른 개인 설정({@link UserSettingService} 의 키). 화면 언어는 고르지 않았으면 배포의
     *                  것이 들어 있다
     */
    SessionService(OrchestratorAdapter adapter, SessionStore store, Relay relay,
                        SessionSettings settings, PersonRuns runs, PersonMcpTokens mcpTokens, AuditLog audit,
                        ObjectMapper json, Executor executor,
                        SessionWorkspaceService files, WorkspaceExtracts extracts,
                        Function<String, Map<String, String>> choicesOf, Universes universes) {
        this.universes = universes;
        this.files = files;
        this.extracts = extracts;
        this.choicesOf = choicesOf;
        this.json = json;
        this.adapters = OrchestratorAdapters.of(adapter);
        this.executor = executor;
        this.audit = audit;
        this.store = store;
        this.relay = relay;
        this.settings = settings;
        this.runs = runs;
        this.mcpTokens = mcpTokens;
    }

    private boolean turnTakeover;
    private AppSaves appSaves;
    private volatile DeploymentReads ownReads;
    // null 이면 Tool Screen 이 없는 배포와 같다.
    private ToolScreenStore toolScreens;
    private ToolResultStore toolResults;
    private PcRoute.Source pcRoutes;
    private AppTransfers appTransfers;
    private AttachmentLimits attachmentLimits;
    private int canvasMaxTabs;

    private PersonalServers personalServers = PersonalServers.NONE;

    void personalServers(PersonalServers personalServers) {
        this.personalServers = personalServers;
    }

    /** PC 를 거쳐야 닿는 MCP Server 로 가는 길. */
    void pcRoutes(PcRoute.Source pcRoutes) {
        this.pcRoutes = pcRoutes;
    }

    void screenAsks(ScreenAsks screenAsks) {
        this.screenAsks = screenAsks;
    }

    void credentials(OrchestratorCredentials credentials) {
        this.credentials = credentials;
    }

    /** 다른 프로세스가 도는 턴을 이어받을 수 있게 오케스트레이터의 이벤트를 번호로 읽는다. */
    void turnTakeover(boolean turnTakeover) {
        this.turnTakeover = turnTakeover;
    }

    /** 컨테이너 안의 오케스트레이터가 도구를 만나는 릴레이의 주소 — 비면 Claude·Codex 는 서지 않는다. */
    void orchestratorRelay(URI address) {
        this.orchestratorRelay = address;
    }

    /** 한 DB 를 함께 쓰는 다른 인스턴스가 있을 때, 한 대화의 턴이 한 곳에서만 돌게 하는 것. */
    void place(TurnPlace place) {
        this.place = place;
    }

    /** 릴레이가 오케스트레이터에게 주는 일하는 규칙과 custom context 를 짓는 곳. */
    void orchestratorInstructions(OrchestratorInstructions instructions) {
        this.instructions = instructions;
    }

    /** 릴레이로 내는 quring 에만 있는 도구의 길들. 비면 릴레이는 붙은 서버의 도구만 낸다. */
    void relayToolServices(RelayTools.Services services) {
        this.relayToolServices = services;
    }

    /** 오케스트레이터의 턴이 쓰는 게이트에 걸리는 Group 의 도구 규칙. */
    void toolRules(BiFunction<String, Long, ToolRules> toolRules) {
        this.toolRules = toolRules;
    }

    /** 턴이 끝나도 돌게 둔 명령을 아는 곳. */
    interface CommandsLeft {
        CommandsLeft NONE = new CommandsLeft() {
            @Override
            public Set<String> among(Collection<String> sessionIds) {
                return Set.of();
            }

            @Override
            public List<BackgroundTask> running(String sessionId, String person) {
                return List.of();
            }

            @Override
            public boolean end(String sessionId, String person, String id) {
                return false;
            }

            @Override
            public void beforeEnding(String sessionId) {
            }

            @Override
            public void ended(String sessionId) {
            }
        };

        /** 이 가운데 그런 명령이 아직 도는 대화. */
        Set<String> among(Collection<String> sessionIds);

        /** 그 사람이 띄워 두고 기다리는, 아직 도는 명령. */
        List<BackgroundTask> running(String sessionId, String person);

        /** {@link #running} 의 하나를 끝내고 그 소식도 기다리지 않는다. 그런 것이 없으면 false 다. */
        boolean end(String sessionId, String person, String id);

        /** 곧 그 대화의 샌드박스에서 도는 것을 모두 끝낸다. */
        void beforeEnding(String sessionId);

        /** 모두 끝냈다 — 남은 명령의 소식은 오지 않는다. */
        void ended(String sessionId);
    }

    void commandsLeft(CommandsLeft commandsLeft) {
        this.commandsLeft = commandsLeft;
    }

    /** 이 사람이 이 대화의 샌드박스에 명령을 띄워 둘 수 없는 까닭. 있으면 에이전트가 읽는 글, 없으면 null. */
    String whyNoCommand(String sessionId, String person) {
        if (!hasWorkspace() || !Executor.SHELL_PROCESS.equals(executor.shell())) {
            return "this deployment has no sandbox that can run a command after the turn";
        }
        ToolRules rules = toolRules.apply(person, universe(sessionId)).choosing(sessionToolset.toolsOnly(sessionId));
        // 셸을 끄거나 물어보게 한 Group 을 이 길로 비켜 가지 못한다.
        return rules.turnsOff(BashTool.NAME) || rules.asksFirst(BashTool.NAME)
                ? "commands are turned off or need a confirmation for this person, so none can be left running" : null;
    }

    /** 도구를 골라 좁힌 대화인데 {@code tool} 을 고르지 않았는가. */
    boolean choseWithout(String sessionId, String tool) {
        ToolChoice chosen = sessionToolset.toolsOnly(sessionId);
        return chosen != null && !chosen.names().contains(tool);
    }

    /** 턴은 돌지 않고 백그라운드 작업만 도는 대화를 {@code background} 로 바꾼 것 — 보이는 데만 쓴다. 새 턴을 막는 상태가 아니다. */
    List<SessionInfo> shown(List<SessionInfo> infos) {
        List<String> idle = infos.stream().filter(s -> "idle".equals(s.state()) && !s.room()).map(SessionInfo::id).toList();
        if (idle.isEmpty()) {
            return infos;
        }
        Set<String> commands = commandsLeft.among(idle);
        return infos.stream().map(s -> "idle".equals(s.state()) && !s.room()
                && (commands.contains(s.id()) || ownBackgroundWork(s.id())) ? s.withState("background") : s).toList();
    }

    private boolean ownBackgroundWork(String sessionId) {
        OrchestratorSession opened = live.get(sessionId);
        return opened != null && opened.hasBackgroundWork();
    }

    /** 턴 뒤에 남은 백그라운드 작업이 도는가 — 화면이 {@code background} 로 보이는 것과 같은 기준이다. */
    boolean backgroundWorkRuns(String sessionId) {
        return ownBackgroundWork(sessionId) || !commandsLeft.among(List.of(sessionId)).isEmpty();
    }

    /**
     * 이 사람의 턴이 남긴 백그라운드 작업 — 다른 사람이 시킨 것이면 없다고 답한다(무엇을 시켰는지는 그 사람의 것이다).
     *
     * @throws Rejected 그 일을 쥔 쪽이나 샌드박스가 답하지 않을 때
     */
    BackgroundTask.Running backgroundTasks(String sessionId, String person) {
        requireConversation(sessionId, person);
        Optional<AgentInstance> there = place == null ? Optional.empty() : place.holder(sessionId);
        return there.isPresent() ? place.background(there.get(), sessionId, person) : backgroundTasksHere(sessionId, person);
    }

    BackgroundTask.Running backgroundTasksHere(String sessionId, String person) {
        requireConversation(sessionId, person);
        List<BackgroundTask> tasks = new ArrayList<>(commandsLeft.running(sessionId, person));
        OrchestratorSession opened = live.get(sessionId);
        if (opened == null || followsAnother(sessionId, person)) {
            return new BackgroundTask.Running(tasks, 0);
        }
        try {
            BackgroundTask.Running own = opened.backgroundTasks();
            tasks.addAll(own.tasks());
            return new BackgroundTask.Running(tasks, own.unlisted());
        } catch (RuntimeException e) {
            log.warn("[session] {} 의 백그라운드 작업을 읽지 못했다: {}", sessionId, e.toString());
            throw new Rejected("session.sandboxUnavailable", "what runs in the background could not be read; try again");
        }
    }

    /**
     * @param notRunning 이 사람의 백그라운드 작업으로 돌고 있지 않은 것 — 그새 끝난 것도 든다
     * @param failed     끝냈는지 알 수 없는 것
     */
    record StoppedWork(List<String> stopped, List<String> notRunning, List<String> failed) {
    }

    /** {@link #backgroundTasks} 가운데 {@code taskIds} 를 끝낸다 — 도는 턴과 다른 작업은 그대로다. */
    StoppedWork stopBackground(String sessionId, String person, List<String> taskIds) {
        requireConversation(sessionId, person);
        if (taskIds == null || taskIds.isEmpty() || taskIds.stream().anyMatch(id -> id == null || id.isBlank())) {
            throw new Rejected("request.invalid", "taskIds is required");
        }
        Optional<AgentInstance> there = place == null ? Optional.empty() : place.holder(sessionId);
        return there.isPresent() ? place.stopBackground(there.get(), sessionId, person, taskIds)
                : stopBackgroundHere(sessionId, person, taskIds);
    }

    StoppedWork stopBackgroundHere(String sessionId, String person, List<String> taskIds) {
        requireConversation(sessionId, person);
        OrchestratorSession opened = followsAnother(sessionId, person) ? null : live.get(sessionId);
        StoppedWork done = new StoppedWork(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (String id : new LinkedHashSet<>(taskIds)) {
            try {
                boolean ended = commandsLeft.end(sessionId, person, id) || opened != null && opened.stopBackgroundTask(id);
                (ended ? done.stopped() : done.notRunning()).add(id);
            } catch (RuntimeException e) {
                log.warn("[session] {} 의 백그라운드 작업 {} 를 멈추지 못했다: {}", sessionId, id, e.toString());
                done.failed().add(id);
            }
        }
        if (!done.stopped().isEmpty()) {
            store.markListChanged(sessionId);
        }
        return done;
    }

    /** 턴이 기다리지 않고 물어 둔 질문이 참가자 누구에게든 답을 기다리는가. */
    boolean questionWaits(String sessionId) {
        return store.members(sessionId).stream().filter(Member::isPerson)
                .anyMatch(m -> !store.openQuestions(sessionId, m.id()).isEmpty());
    }

    void modelChoices(ModelChoices modelChoices) {
        this.modelChoices = modelChoices;
    }

    /** 자기 기록을 쥐는 오케스트레이터의 턴 뒤에 이어 물을 질문을 짓는 것 — 대화를 만든 사람·선 Universe·고른 모델로 정한다. */
    @FunctionalInterface
    interface FollowUpsFor {

        OrchestratorBridge.FollowUps of(String owner, Long universe, String model);
    }

    void followUps(FollowUpsFor followUps) {
        this.followUps = followUps;
    }

    void purposes(InquiryPurposeHolds purposes) {
        this.purposes = purposes;
    }

    /** 다른 MCP client 가 연 대화의 표시를 적고 읽는 곳. */
    interface ClientMarks {
        ClientMarks NONE = new ClientMarks() {
            @Override
            public void mark(String sessionId, String client) {
                throw new IllegalStateException("no place to keep who opened the session");
            }

            @Override
            public boolean marked(String sessionId) {
                return false;
            }
        };

        void mark(String sessionId, String client);

        boolean marked(String sessionId);
    }

    void clientMarks(ClientMarks clientMarks) {
        this.clientMarks = clientMarks;
    }

    /** 이 대화에만 내는 내장 도구와, 그 대화가 고른 도구를 답하는 곳. */
    interface SessionToolset {
        SessionToolset NONE = new SessionToolset() {
            @Override
            public SessionTools.Offer offer(String sessionId, String person, ZoneId zone) {
                return null;
            }

            @Override
            public ToolChoice toolsOnly(String sessionId) {
                return null;
            }
        };

        SessionTools.Offer offer(String sessionId, String person, ZoneId zone);

        /** @return 좁히지 않은 대화면 null */
        ToolChoice toolsOnly(String sessionId);
    }

    void sessionToolset(SessionToolset sessionToolset) {
        this.sessionToolset = sessionToolset;
    }

    /** @param desktopLinked 그 사람의 데스크톱 앱이 지금 이어져 있는가 */
    void desktopLinked(Predicate<String> desktopLinked) {
        this.desktopLinked = desktopLinked;
    }

    /** 사람이 대화에 말한 뒤에 부를 것을 하나 더한다 — 던지지 않아야 한다. */
    void afterSaid(BiConsumer<String, String> afterSaid) {
        this.afterSaid = this.afterSaid.andThen(afterSaid);
    }

    void askCards(AskCards askCards) {
        this.askCards = askCards;
    }

    List<AskCards.Standing> askedOf(String person) {
        return askCards == null ? List.of() : askCards.standing(person);
    }

    List<AskCards.Standing> askAnswersOf(String person, int limit) {
        return askCards == null ? List.of() : askCards.answered(person, limit);
    }

    /** 말 속의 사람을 태그로 세운다 — {@code agents} 는 사람이 아닌 이름이다. */
    interface Tagging {
        String tagged(String text, String writer, Collection<String> agents);
    }

    void tagging(Tagging tagging) {
        this.tagging = tagging;
    }

    /** 사람 찾기가 꺼진 사람 — 대화에 남을 부르지도, 불려 들어가지도 않는다. */
    void unreachable(Predicate<String> unreachable) {
        this.unreachable = unreachable;
    }

    /** 그 사람이 대화를 세울 수 있는 Universe 와 기본 — 화면이 고를 자리를 그린다. */
    List<Long> universesOf(String person) {
        return universes.of(person);
    }

    Long defaultUniverseOf(String person) {
        return universes.defaultOf(person);
    }

    /** 이 배포가 가진 오케스트레이터들 — 기본은 생성자에 준 어댑터 하나다. */
    void adapters(OrchestratorAdapters adapters) {
        this.adapters = adapters;
    }

    OrchestratorAdapters adapters() {
        return adapters;
    }

    // 세션 기록이 쥔 오케스트레이터. 기록이 없으면 배포의 기본이다. 지금 서 있는지는 따지지 않는다 — 서지 못하면 턴 앞에서 다른 것으로
    // 옮기고(moveOffUnavailable), 옮길 곳도 없으면 여기서 말한다.
    private OrchestratorAdapter adapterOf(String sessionId) {
        Optional<String> stored = store.orchestratorOf(sessionId);
        if (stored.isEmpty()) {
            return adapters.advertised();
        }
        return adapters.find(stored.get()).orElseThrow(() -> new Rejected("orchestrator.notAvailable",
                "this conversation runs on " + SessionCapabilities.wireAdapter(stored.get())
                        + ", which this deployment does not have, and nothing else can run it now"));
    }

    // 사람이 계정에 고른 오케스트레이터 — 못 읽으면 고르지 않은 것이다.
    private String accountDefaultOrchestrator(String person) {
        try {
            return choicesOf.apply(person).get(UserSettingService.ORCHESTRATOR);
        } catch (RuntimeException e) {
            log.warn("[session] 사람의 계정 기본 오케스트레이터를 읽지 못해 배포의 기본으로 연다: {}", e.toString());
            return null;
        }
    }

    // AGH-C16 3~7행 — 새 세션이 설 오케스트레이터. person 이 null 이면 화면 앞의 사람이 없는 세션이라 계정의 기본은 건너뛴다.
    private OrchestratorAdapter pick(String person, String requested) {
        if (requested != null && !requested.isBlank()) {
            OrchestratorAdapter named = adapters.find(requested.strip()).orElse(null);
            if (named == null || !adapters.stands(named)) {
                throw new Rejected("orchestrator.notAvailable", "the orchestrator " + requested.strip()
                        + " is not available in this deployment");
            }
            return named;
        }
        // 이름을 대지 않았으면 그 사람이 계정에 고른 기본이 서 있을 때 그것이고, 아니면 배포의 기본이다(AGH-C16 5·6행).
        String own = person == null ? null : accountDefaultOrchestrator(person);
        if (own != null) {
            OrchestratorAdapter chosen = adapters.find(own).orElse(null);
            if (chosen != null && adapters.stands(chosen)) {
                return chosen;
            }
        }
        return adapters.defaultAdapter().orElseThrow(() -> new Rejected("orchestrator.noneAvailable",
                "no orchestrator can run a conversation here: register a model, or connect an account on the container sandbox"));
    }

    SessionSettings settings() {
        return settings;
    }

    Executor executor() {
        return executor;
    }

    /** 이 면이 세션에 작업 공간을 붙이는가 — 배포가 작업 공간 디렉토리를 주었을 때다. 없으면 첨부·파일·셸이 없다. */
    boolean hasWorkspace() {
        return files != null && files.isActive();
    }

    Optional<SessionInfo> find(String id, String person) {
        return store.find(id, person).map(this::withLiveState);
    }

    /** 여럿을 한 번에 읽는 {@link #find} — 거기서 빈 값일 것은 키가 없다. */
    Map<String, SessionInfo> findAll(Collection<String> ids, String person) {
        Map<String, SessionInfo> found = new HashMap<>(store.findAll(ids, person));
        found.replaceAll((id, info) -> withLiveState(info));
        return found;
    }

    List<Member> members(String id, String person) {
        requireParticipant(id, person);
        return store.members(id);
    }

    // 말을 받은 직후에는 턴의 첫 줄이 아직 저장소에 없을 수 있다 — 이 프로세스가 도는 턴을 알면 그것이 먼저다.
    private SessionInfo withLiveState(SessionInfo info) {
        OrchestratorSession orchestratorSession = live.get(info.id());
        if ("idle".equals(info.state()) && orchestratorSession != null && orchestratorSession.runningWorkflowId().isPresent()) {
            return info.withState("running");
        }
        return info;
    }

    /**
     * @param personName 만드는 사람의 보일 이름. 모르면 null
     * @param model      대화가 고른 등록 모델의 id. null 이면 그 사람이 계정에 고른 기본 모델이다
     * @param effort     대화가 고른 effort. null 이면 그 사람이 계정에 고른 effort 다
     * @param universeId 대화가 설 Universe — 그 사람의 Universe 가운데 하나여야 한다. null 이면 그 사람의 기본 Universe, 그것도 없으면
     *                   어느 Universe 에도 서지 않는다
     * @return 만든 대화. 같은 {@code clientRequestId} 로 다시 부르면 먼저 만든 것
     */
    SessionInfo create(String person, String personName, String model, String effort,
                       String firstMessage, String clientRequestId) {
        return create(person, personName, model, effort, firstMessage, clientRequestId, null);
    }

    SessionInfo create(String person, String personName, String model, String effort,
                       String firstMessage, String clientRequestId, Long universeId) {
        return create(person, personName, model, effort, firstMessage, clientRequestId, universeId, null);
    }

    /** @param orchestrator 대화가 설 오케스트레이터의 이름(native|codex|claude). null 이면 배포의 기본이다(AGH-C16) */
    SessionInfo create(String person, String personName, String model, String effort,
                       String firstMessage, String clientRequestId, Long universeId, String orchestrator) {
        return create(person, personName, model, effort, firstMessage, clientRequestId, universeId, orchestrator, true,
                null, null);
    }

    /**
     * 다른 quring 이나 MCP client 가 그 사람의 이름으로 여는 대화 — 그 사람이 화면에서 새로 연 것과 같이 서되, 다른 quring 의 문은 붙지 않는다.
     * 붙으면 두 quring 의 대화가 서로를 끝없이 부를 수 있다.
     */
    SessionInfo createForClient(String person, String personName, String client, String firstMessage) {
        return create(person, personName, null, null, firstMessage, null, null, null, true, null, client);
    }

    /**
     * 화면 앞에 사람이 없이 여는 대화 — Conversation Trigger 가 주인의 이름으로 연다. 오케스트레이터는 그 일이 쥔 것이거나 배포의
     * 기본이고, 주인이 계정에 고른 기본은 쓰지 않는다(AGH-C16 2·6·7행).
     */
    SessionInfo createUnattended(String person, String personName, Long universeId, String orchestrator) {
        return createUnattended(person, personName, universeId, orchestrator, null, null);
    }

    /** @param model 그 일이 쥔 모델(자체 루프는 등록 모델의 id). null 이면 고른 것이 없다 */
    SessionInfo createUnattended(String person, String personName, Long universeId, String orchestrator, String model,
                                 String effort) {
        return create(person, personName, model, effort, null, null, universeId, orchestrator, false, null, null);
    }

    /**
     * 기본 채팅이 여는 서브 세션 — 기본 채팅이 선 Universe·오케스트레이터·모델·effort 로 열린다. 다른 오케스트레이터를 지명하면 기본
     * 채팅의 모델·effort 는 따라가지 않는다(그 오케스트레이터의 것이 아니다).
     *
     * @param tools 이 대화가 쓸 도구. null 이면 좁히지 않는다 — 다시 열 때는 {@link SessionToolset#toolsOnly} 가 같은 것을 답해야 한다
     * @param asked 지명한 것. 비운 칸은 기본 채팅의 것이다
     */
    SessionInfo createBeside(String person, String defaultChat, ToolChoice tools, Named asked) {
        Long universe = store.universe(defaultChat).orElse(null);
        String name = store.memberNames(defaultChat).get(person);
        String current = orchestrator(defaultChat);
        String target = asked.orchestrator() == null ? current : asked.orchestrator().strip().toLowerCase(Locale.ROOT);
        Chosen inherited = Objects.equals(target, current) ? store.chosen(defaultChat) : Chosen.NONE;
        String running = target != null ? target : SessionCapabilities.wireAdapter(pick(null, null).id());
        // 지명한 이름이 틀렸으면 오케스트레이터가 서는지부터 답한다.
        pick(null, running);
        String model = asked.model() == null ? inherited.model() : namedModel(person, universe, running, asked.model());
        String effort = asked.effort() == null ? inherited.effort() : namedEffort(running, asked.effort());
        try {
            return create(person, name, model, effort, null, null, universe, target, false, tools, null);
        } catch (Rejected e) {
            if (!"model.notOffered".equals(e.code()) || asked.model() != null || model == null) {
                throw e;
            }
            // 기본 채팅이 고른 모델이 그 뒤에 닫혔다 — 기본 채팅의 턴처럼 그 사람의 기본이 답한다.
            return create(person, name, null, effort, null, null, universe, target, false, tools, null);
        }
    }

    SessionInfo createBeside(String person, String defaultChat, ToolChoice tools) {
        return createBeside(person, defaultChat, tools, Named.NONE);
    }

    /** 도구가 지명한 것 — 비운 칸은 null 이다. */
    record Named(String orchestrator, String model, String effort) {
        static final Named NONE = new Named(null, null, null);
    }

    private String namedModel(String person, Long universe, String orchestrator, String model) {
        try {
            return modelChoices.named(person, universe, orchestrator, model);
        } catch (IllegalArgumentException e) {
            throw new Rejected("model.notOffered", e.getMessage());
        }
    }

    private static String namedEffort(String orchestrator, String effort) {
        try {
            return LlmModels.namedEffort(orchestrator, effort);
        } catch (IllegalArgumentException e) {
            throw new Rejected("request.invalid", e.getMessage());
        }
    }

    // Claude Code·Codex 대화의 고름 — 계정의 기본(자체 루프의 등록 모델과 그 effort)은 얹지 않는다. 비면 배포의 어댑터 설정이 선다.
    private Chosen ownChoice(String person, Long universe, String orchestrator, String model, String effort, String kept) {
        String m = model == null || model.isBlank() ? null : model.strip();
        if (m != null && !m.equals(kept)) {
            m = namedModel(person, universe, orchestrator, m);
        }
        return new Chosen(m, namedEffort(orchestrator, effort));
    }

    private SessionInfo create(String person, String personName, String model, String effort,
                               String firstMessage, String clientRequestId, Long universeId, String orchestrator,
                               boolean atScreen, ToolChoice tools, String client) {
        if (clientRequestId != null) {
            String known = (String) retried(person + "|create|" + clientRequestId);
            if (known != null) {
                Optional<SessionInfo> found = store.find(known, person);
                if (found.isPresent()) {
                    return found.get();
                }
            }
        }
        // PID-I30 — 연 사람의 Universe 가운데 하나에만 선다. 고르지 않았으면 기본 Universe, 그것도 없으면 어느 Universe 에도 서지 않는다.
        Long universe = universeId != null ? universeId : universes.defaultOf(person);
        if (universeId != null && !universes.of(person).contains(universeId)) {
            throw new Rejected("universe.notYours", "the conversation can stand only in one of your Universes");
        }
        OrchestratorAdapter picked = pick(atScreen ? person : null, orchestrator);
        Chosen chosen;
        if (picked.keepsOwnSessionId()) {
            chosen = ownChoice(person, universe, SessionCapabilities.wireAdapter(picked.id()), model, effort, null);
            refuseUnopenable(person, universe, null);
        } else {
            Chosen requested = chosen(model, effort);
            refuseClosedModel(person, universe, requested.model(), null);
            chosen = withAccountDefaults(person, requested);
            refuseUnopenable(person, universe, chosen.model());
        }
        String id = "c-" + UUID.randomUUID();
        try {
            if (client != null) {
                // 표시는 대화의 줄에 적히고, 붙일 서버를 고르기 전에 있어야 한다 — 줄을 먼저 세운다.
                store.open(id, picked.keepsOwnSessionId() ? SessionStore.PENDING_PREFIX + UUID.randomUUID() : null,
                        picked.id(), person);
                clientMarks.mark(id, client);
            }
            live.put(id, openOn(picked, id, person, chosen, true, universe, tools));
        } catch (RuntimeException e) {
            forgetUnopened(id, person);
            throw e;
        }
        store.stampUniverse(id, universe);
        if (personName != null && !personName.isBlank()) {
            store.addPerson(id, person, personName);
        }
        if (clientRequestId != null) {
            remember(person + "|create|" + clientRequestId, id);
        }
        if (firstMessage != null && !firstMessage.isBlank()) {
            if (client == null) {
                say(id, person, firstMessage, null);
            } else {
                sayForClient(id, person, firstMessage);
            }
        }
        return find(id, person).orElseThrow();
    }

    // 오케스트레이터를 열기 전에 대화의 줄이 먼저 선다 — 열지 못하면 아무도 연 적 없는 대화가 주인의 목록에 남는다.
    private void forgetUnopened(String id, String person) {
        try {
            if (store.find(id, person).isPresent()) {
                delete(id, person);
            }
        } catch (RuntimeException e) {
            log.warn("[session] 열지 못한 대화 {} 를 거두지 못했다: {}", id, e.toString());
        }
    }

    /**
     * 말을 받는다. 사람이 한 명뿐인 대화는 메시지마다 에이전트 턴을 시작하거나 합류하고, 사람이 둘 이상이면 메시지가 에이전트를
     * {@code @이름} 으로 부를 때만 그렇게 한다 — 아니면 사람의 말로만 쌓이고 턴은 없다.
     */
    Said say(String sessionId, String person, String text, String clientRequestId) {
        return say(sessionId, person, text, clientRequestId, null);
    }

    /**
     * @param attachments 이 말과 함께 보낸 작업 공간의 파일 이름. 에이전트를 부르지 않는 말(여러 사람의 대화)에는 싣지 않는다 — 파일은
     *                    작업 공간에 남아 다음 턴이 본다
     */
    Said say(String sessionId, String person, String text, String clientRequestId, List<String> attachments) {
        return say(sessionId, person, text, clientRequestId, attachments, false, null, null, null);
    }

    /**
     * @param appScreen {@link UserInput#appScreen}
     * @param screen    말할 때 그 사람의 화면에 있던 것. 화면이 알려 주지 않았으면 null
     * @param spoken    {@link Entry.UserMessage#spoken}
     * @param edits     이 말이 고쳐 묻는, 물러난 말의 id — 보이스로 한 부탁이면 그때 함께 간 것이 다시 간다. 아니면 null
     */
    Said say(String sessionId, String person, String text, String clientRequestId, List<String> attachments,
            boolean appScreen, SessionApi.Screen screen, String spoken, String edits) {
        return say(sessionId, person, text, clientRequestId, attachments, appScreen, screen, spoken, edits, false,
                With.NO_MARK);
    }

    /** 바깥 에이전트가 그 사람의 이름으로 하는 말 — {@link #say} 와 같되 그 사람의 읽음 표시를 올리지 않는다. */
    Said sayForClient(String sessionId, String person, String text) {
        return say(sessionId, person, text, null, null, false, null, null, null, true, With.NO_MARK);
    }

    /**
     * 사람의 말을 그대로 전하되 에이전트에게 넘기기 바로 앞에서 {@code before} 를 부른다 — 던지면 말은 가지 않고 {@link TurnNotStarted} 다.
     */
    Said sayAfter(String sessionId, String person, String text, Runnable before) {
        return say(sessionId, person, text, null, null, false, null, null, null, false, before);
    }

    /** 다른 인스턴스가 받은 {@link #sayForClient} 의 말을 여기서 도는 턴에 합류시킨다. */
    Said joinForClient(String sessionId, String person, String text, List<String> attachments) {
        return puttingIn(sessionId, person, text, () -> sayAsAgent(sessionId, person, text, attachments));
    }

    private Said puttingIn(String sessionId, String person, String text, Supplier<Said> saying) {
        store.putInFor(sessionId, person, text);
        try {
            return saying.get();
        } catch (Rejected | TurnNotStarted e) {
            store.notPutIn(sessionId, person, text);
            throw e;
        }
    }

    private Said say(String sessionId, String person, String text, String clientRequestId, List<String> attachments,
            boolean appScreen, SessionApi.Screen screen, String spoken, String edits, boolean byClient,
            Runnable before) {
        Said said;
        try {
            said = untilHandedOver(handingOver -> post(sessionId, person, text, clientRequestId, attachments, appScreen,
                    screen, spoken, edits, byClient, before, handingOver));
        } catch (Rejected e) {
            log.info("[session] a person's words to {} were refused: {} ({})", sessionId, e.code(), e.getMessage());
            throw e;
        }
        afterSaid.accept(sessionId, person);
        return said;
    }

    // 말을 넘기기 전의 실패는 거절이 아니면 TurnNotStarted 로 나간다 — 부른 쪽은 그것만 같은 말로 다시 해도 된다. saying 은 받은 것을
    // 말을 넘기기 바로 앞에서 부른다.
    private static Said untilHandedOver(Function<Runnable, Said> saying) {
        AtomicBoolean handedOver = new AtomicBoolean();
        try {
            return saying.apply(() -> handedOver.set(true));
        } catch (Rejected e) {
            throw e;
        } catch (RuntimeException e) {
            throw handedOver.get() ? e : TurnNotStarted.of(e);
        }
    }

    private Said post(String sessionId, String person, String text, String clientRequestId, List<String> attachments,
            boolean appScreen, SessionApi.Screen screen, String spoken, String edits, boolean byClient,
            Runnable before, Runnable handingOver) {
        boolean blank = text == null || text.isBlank();
        boolean onlyAttachments = blank && attachments != null && !attachments.isEmpty();
        if (blank && !onlyAttachments) {
            throw new Rejected("request.invalid", "text is required");
        }
        // 첨부만 보낸 말에도 글을 세운다 — 빈 말은 모델의 기록에 남아 다음 턴 요청이 빈 content 로 거절된다(400).
        String words = onlyAttachments ? "📎 " + String.join(", ", attachments) : text;
        String key = person + "|say|" + sessionId + "|" + clientRequestId;
        if (clientRequestId != null) {
            Said known = (Said) retried(key);
            if (known != null) {
                return known;
            }
        }
        SessionInfo session = requireConversation(sessionId, person);
        List<Member> members = store.members(sessionId);
        String message = onlyAttachments ? words : tagging.tagged(words, person, members.stream()
                .filter(m -> Member.AGENT.equals(m.kind())).map(Member::name).filter(Objects::nonNull).toList());
        boolean toAgent = callsAgent(members, message);
        // 첨부는 에이전트에게 가는 말에만 실린다 — 부르지 않은 첨부만의 말은 빈 말로 남고 첨부는 소리 없이 빠진다.
        if (onlyAttachments && !toAgent) {
            throw new Rejected("request.invalid", "attachments alone go only to the agent; mention it with @name");
        }
        // 사람이 말하면 한도로 멈춘 일은 사람이 이어 받는다 — 앱이 따로 이어 가지 않는다(AGH-I21a).
        store.clearLimitStop(sessionId);
        if (session.title() == null) {
            store.titleIfUntitled(sessionId, onlyAttachments ? attachments.get(0) : message);
        }
        String with = edits == null ? spoken : correctedByTyping(store.spokenWith(sessionId, person, edits));
        String whole = with == null || with.isBlank() ? message : store.keepSpoken(sessionId, message, with);
        With ahead = new With(null, appScreen, screenAhead(sessionId, members, person, message, screen),
                before, false);
        handingOver.run();
        Supplier<Said> saying = () -> toAgent
                ? startOrJoin(session, person, whole, attachments, ahead, TurnPlace.WORDS_WAIT, there -> {
                    if (byClient) {
                        // 그 턴의 기록은 그쪽 인스턴스가 쓴다.
                        store.notPutIn(sessionId, person, whole);
                    }
                    return place.join(there, sessionId, person, whole, attachments, byClient);
                })
                : post(sessionId, person, whole);
        Said said = byClient ? puttingIn(sessionId, person, whole, saying) : saying.get();
        if (clientRequestId != null) {
            remember(key, said);
        }
        return said;
    }

    // 말한 그대로를 앞세우는 규칙(voice.prompt)이 고친 글을 되돌리지 않게 한다.
    private static String correctedByTyping(String spoken) {
        return spoken == null || spoken.startsWith(CORRECTED) ? spoken : CORRECTED + "\n\n" + spoken;
    }

    /**
     * 앱의 알림을 대화를 만든 사람의 다음 말로 넣는다(RD-I12) — 여러 사람의 대화에서도 {@code @이름} 없이 그 사람의 턴을 열거나 도는 턴에 합류한다(다른
     * 인스턴스에서 도는 턴에도). 턴이 서지 못하면(다른 참가자의 턴이 돈다, 계정이 막혔다) 말로만 남긴다. 알림은 그 사람만 본다. 제목은 사람이 친 말로만 짓는다.
     *
     * @return 대화가 없거나 그 사람이 참가자가 아니거나 방이 에이전트에게 닫혔으면 null — 아무것도 남지 않는다
     */
    Said tellAsApp(String sessionId, String owner, String text) {
        SessionInfo session = store.find(sessionId, owner).orElse(null);
        if (session == null) {
            return null;
        }
        store.clearLimitStop(sessionId);
        Optional<AgentInstance> there = turnRunning(sessionId) ? Optional.empty() : elsewhere(sessionId);
        if (there.isPresent()) {
            try {
                return place.join(there.get(), sessionId, owner, text, null);
            } catch (Rejected e) {
                // 그 사이 턴이 끝났으면 아래에서 새 턴이 서고, 아직 돌면 아래도 거절되어 말로 남는다.
                log.info("[session] app notice did not join the turn on {} in {}: {}", there.get().instanceId(), sessionId, e.code());
            }
        }
        try {
            return startOrJoin(session, owner, text, null);
        } catch (Rejected e) {
            if ("room.agentsClosed".equals(e.code())) {
                log.info("[session] app notice dropped, {} is closed to agents", sessionId);
                return null;
            }
            log.info("[session] app notice posted without a turn in {}: {}", sessionId, e.code());
            return post(sessionId, owner, text);
        }
    }

    /**
     * 주인의 대화에 다음 턴을 연다 — 사람이 여럿인 대화에서도 {@code @이름} 없이 서고, 도는 턴에는 합류하지 않는다.
     *
     * @throws Rejected 대화가 없거나({@code session.notFound}) 턴이 돈다({@code session.busy}). 그 밖은 {@link #say} 와 같다
     */
    Said startNext(String sessionId, String owner, String text) {
        return startNext(sessionId, owner, text, null, With.NO_MARK);
    }

    /** @param attachments 이 말과 함께 보일 작업 공간의 파일 이름. 없으면 null */
    Said startNext(String sessionId, String owner, String text, List<String> attachments) {
        return startNext(sessionId, owner, text, attachments, With.NO_MARK);
    }

    /** @param before {@link #sayAfter} 의 같은 이름 */
    Said startNext(String sessionId, String owner, String text, List<String> attachments, Runnable before) {
        return untilHandedOver(handingOver -> {
            SessionInfo session = requireConversation(sessionId, owner);
            if (!"idle".equals(withLiveState(session).state())) {
                throw new Rejected("session.busy", "a request is running in this conversation");
            }
            store.clearLimitStop(sessionId);
            handingOver.run();
            return startOrJoin(session, owner, text, attachments, new With(null, false, null, before, true),
                    TurnPlace.SHORT_WAIT, null);
        });
    }

    /**
     * 그 사람의 말로 에이전트에게 말한다 — 도는 턴에는 합류하고 아니면 턴을 연다. 제목은 사람이 친 말로만 짓는다.
     *
     * @param attachments 이 말과 함께 보일 작업 공간의 파일 이름. 없으면 null
     * @throws Rejected 다른 인스턴스에서 도는 턴이 그 사이 끝났거나 그 인스턴스가 답하지 않는다({@code session.busy}). 그 밖은
     *                  {@link #say} 와 같다
     */
    Said sayAsAgent(String sessionId, String person, String text, List<String> attachments) {
        SessionInfo session = requireConversation(sessionId, person);
        boolean here = turnRunning(sessionId);
        Optional<AgentInstance> there = here ? Optional.empty() : elsewhere(sessionId);
        if (there.isPresent()) {
            return place.join(there.get(), sessionId, person, text, attachments);
        }
        if (!here && !"idle".equals(session.state())) {
            throw new Rejected("session.busy", "a request is running in this conversation");
        }
        store.clearLimitStop(sessionId);
        return startOrJoin(session, person, text, attachments);
    }

    /**
     * 사람의 방에서 에이전트를 부른다 — 그 사람의 턴을 열거나 그 사람의 도는 턴에 합류한다.
     *
     * @param replyTo  답장이면 원본의 메시지 id. 도는 턴에 합류한 말에는 적히지 않는다. 아니면 null
     * @param ahead    새 턴의 에이전트에게만 보일 글({@link UserInput#ahead}). 없으면 null
     * @param standing 턴을 열기 전에 방에 오케스트레이터를 세우는 일 — 고른 어댑터의 이름을 받는다
     */
    Said askInRoom(String roomId, String person, String text, List<String> attachments, String replyTo,
                   String ahead, Consumer<String> standing) {
        // 방의 파일은 턴의 줄에 붙는다 — 합류한 말의 파일은 그 턴을 연 말의 것으로 보인다.
        if (attachments != null && !attachments.isEmpty() && turnRunning(roomId)) {
            throw new Rejected("workflow.running", "files go with a new request; send them when the running one ends");
        }
        standing.accept(store.orchestratorOf(roomId).orElseGet(() -> pick(null, null).id()));
        SessionInfo room = requireParticipant(roomId, person);
        store.clearLimitStop(roomId);
        store.stampNextReply(roomId, person, replyTo);
        boolean started = false;
        Said said;
        try {
            said = startOrJoin(room, person, text, attachments, new With(ahead, false, null, With.NO_MARK, false));
            started = "started".equals(said.mode());
        } finally {
            if (!started) {
                store.stampNextReply(roomId, person, null);
            }
        }
        return !said.workflowId().isEmpty() ? said
                : new Said(store.latestTurn(roomId).orElse(null), said.mode());
    }

    /**
     * 말과 함께 에이전트에게만 가는 것 — {@link UserInput} 의 같은 이름.
     *
     * @param before    {@link #sayAfter} 의 같은 이름
     * @param opensOnly 새 턴만 연다 — 도는 턴이 있으면 합류하지 않고 {@code session.busy} 다
     */
    private record With(String ahead, boolean appScreen, String screen, Runnable before, boolean opensOnly) {
        static final Runnable NO_MARK = () -> {
        };
        static final With NOTHING = new With(null, false, null, NO_MARK, false);
    }

    // 여러 사람이 읽는 대화에는 한 사람의 화면을 싣지 않는다 — 답에 옮겨질 수 있다. "/" 로 시작하는 말은 오케스트레이터의 명령이라 맨 앞에 선다.
    private String screenAhead(String sessionId, List<Member> members, String person, String message, SessionApi.Screen screen) {
        return screen == null || message.startsWith("/") || members.stream().filter(Member::isPerson).count() > 1 ? null
                : PersonScreen.ahead(sessionId, screen, desktopLinked.test(person));
    }

    private Said startOrJoin(SessionInfo session, String person, String text, List<String> attachments) {
        return startOrJoin(session, person, text, attachments, With.NOTHING);
    }

    // 거절되면 스스로 다시 하는 쪽의 것 — 한 대화를 오래 기다리는 동안 다른 대화의 일이 밀리지 않게 한다.
    private Said startOrJoinSoon(SessionInfo session, String person, String text, List<String> attachments) {
        return startOrJoin(session, person, text, attachments, With.NOTHING, TurnPlace.SHORT_WAIT, null);
    }

    private Said startOrJoin(SessionInfo session, String person, String text, List<String> attachments, With with) {
        return startOrJoin(session, person, text, attachments, with, TurnPlace.WORDS_WAIT, null);
    }

    /** @param joinThere {@link TurnPlace#open} 의 같은 이름 */
    private Said startOrJoin(SessionInfo session, String person, String text, List<String> attachments, With with,
                             Duration wait, Function<AgentInstance, Said> joinThere) {
        return untilHandedOver(handingOver -> startOrJoinInPlace(session, person, text, attachments, with, wait, joinThere,
                handingOver));
    }

    private Said startOrJoinInPlace(SessionInfo session, String person, String text, List<String> attachments, With with,
                                    Duration wait, Function<AgentInstance, Said> joinThere, Runnable handingOver) {
        opening.incrementAndGet();
        // 계정을 옮기는 중이면 다 옮긴 뒤에 새 계정에서 선다.
        Lock moving = accountMoves.computeIfAbsent(session.id(), id -> new ReentrantReadWriteLock()).readLock();
        moving.lock();
        try {
            return place == null ? startOrJoinHere(session, person, text, attachments, with, handingOver)
                    : place.open(session.id(), () -> turnRunning(session.id()),
                            () -> startOrJoinHere(session, person, text, attachments, with, handingOver), wait, joinThere);
        } finally {
            moving.unlock();
            opening.decrementAndGet();
        }
    }

    private Said startOrJoinHere(SessionInfo session, String person, String text, List<String> attachments, With with,
                                 Runnable handingOver) {
        // 자리(place)가 없으면 턴을 여는 말끼리의 차례도 여기서 세운다 — 여는 중인 턴은 아직 도는 것으로 보이지 않는다.
        boolean inLine = place != null || turnRunning(session.id());
        if (inLine && store.members(session.id()).stream().filter(Member::isPerson).count() <= 1
                && !followsAnother(session.id(), person)) {
            return openTurn(session, person, text, attachments, with, handingOver);
        }
        // 앞 사람의 것을 치우는 일과 턴이 서는 일 사이에 다른 사람의 턴이 끼어들지 못하게 한다.
        synchronized (turnLocks.computeIfAbsent(session.id(), id -> new Object())) {
            return openTurn(session, person, text, attachments, with, handingOver);
        }
    }

    private boolean followsAnother(String sessionId, String person) {
        return !person.equals(unrecorded.getOrDefault(sessionId, person))
                || store.lastTurn(sessionId).filter(last -> !person.equals(last.person())).isPresent();
    }

    private Said openTurn(SessionInfo session, String person, String text, List<String> attachments, With with,
                          Runnable handingOver) {
        // 방의 턴이 서는 길은 부르는 말만이 아니다 — 남은 질문의 답, 앱의 알림, 재시작 뒤의 이어 가기도 여기를 지난다.
        if (store.closedToAgents(session.id())) {
            throw new Rejected("room.agentsClosed", "agents do not read this room, so none can be called in it");
        }
        // PID-I30 — 대화의 Universe 에 그 사람이 아직 닿을 때만 턴이 선다. 거절은 턴이 서기 전이라 대화에 아무것도 남기지 않는다.
        SessionUniverse standing = standing(session.id(), person);
        // 턴은 그 사람의 지금 계정으로 시작한다 — 막힌 계정이면 시작하지 않는다.
        if (!runs.startRun(person, standing)) {
            throw new Rejected("auth.accountUnavailable", "the account is not active");
        }
        Entry.Failure moved = moveOffUnavailable(session);
        refuseClosedOwnModel(session);
        endWorkOfAnother(session.id(), person);
        leaveHeldAccount(session.id());
        OrchestratorSession orchestratorSession = liveOnStoredChoice(session);
        Map<String, String> choices = choices(person);
        Entry.Failure ended = backgroundEnded.get(session.id());
        List<Entry.Failure> notices = Stream.of(moved, ended).filter(Objects::nonNull).toList();
        UserInput input = new UserInput(text, person, choices.get(UserSettingService.LANGUAGE), attachments,
                choices.get(UserSettingService.TIME_ZONE), !"off".equals(choices.get(UserSettingService.FOLLOW_UPS)),
                notices, with.ahead(), with.appScreen(), with.screen());
        SayMode mode;
        // 차례를 기다리는 사이 다른 말이 턴을 열었을 수 있다.
        if (with.opensOnly() && turnRunning(session.id())) {
            throw new Rejected("session.busy", "a request is running in this conversation");
        }
        with.before().run();
        handingOver.run();
        try {
            mode = orchestratorSession.say(input);
        } catch (WorkflowBusyException e) {
            throw new Rejected("session.busy", "another person's request is running; try again when it ends");
        } catch (OrchestratorBridge.NotRecorded e) {
            unrecorded.put(session.id(), person);
            throw new Rejected("session.notRecorded", e.getMessage() + "; send them again");
        }
        keepOwnSessionId(session.id(), adapterOf(session.id()), orchestratorSession);
        unrecorded.remove(session.id());
        if (mode == SayMode.STARTED && ended != null) {
            backgroundEnded.remove(session.id(), ended);
        }
        String workflowId = orchestratorSession.runningWorkflowId().orElse("");
        String seen = workflowId.isEmpty() ? store.latestTurn(session.id()).orElse(null) : workflowId;
        if (seen == null) {
            seenTurn.remove(session.id());
        } else {
            seenTurn.put(session.id(), seen);
        }
        // 턴이 서는 사이에 닫은 쪽은 멈출 턴을 보지 못했다.
        if (store.closedToAgents(session.id())) {
            interruptForMove(session.id());
        }
        return new Said(workflowId, mode == SayMode.JOINED ? "joined" : "started");
    }

    /**
     * 앞 턴이 다른 사람의 것이면 그 사람이 남긴 것을 모두 끝낸다 — 샌드박스에서 나가는 요청은 지금 도는 턴의 사람의 이름으로 가고,
     * 오케스트레이터는 백그라운드 작업이 끝나면 스스로 턴을 연다. 파일은 남는다.
     *
     * @throws Rejected 앞 사람의 턴이 돈다({@code session.busy}), 끝냈다고 말할 수 없다({@code session.sandboxUnavailable})
     */
    private void endWorkOfAnother(String sessionId, String person) {
        OrchestratorSession opened = live.get(sessionId);
        if (opened != null && opened.runningWorkflowId().isPresent()) {
            String running = opened.runningInitiator()
                    .or(() -> store.lastTurn(sessionId).map(SessionStore.LastTurn::person)).orElse(person);
            if (!running.equals(person)) {
                throw busyWithAnother();
            }
            return;
        }
        if (!followsAnother(sessionId, person)) {
            return;
        }
        awaitRecordedEnd(sessionId);
        // 세션을 닫으면 백그라운드 작업이 따라 끝날 수 있어, 있었는지는 닫기 전에 본다.
        boolean background = executor.hasBackgroundWork(sessionId);
        if (turnRunning(sessionId)) {
            // 그 사이 앞 사람의 백그라운드 작업이 끝나 오케스트레이터가 턴을 열었다.
            throw busyWithAnother();
        }
        if (background) {
            leftRunning.add(sessionId);
        }
        commandsLeft.beforeEnding(sessionId);
        if (adapterOf(sessionId).keepsOwnSessionId()) {
            closeLive(sessionId);
        }
        try {
            executor.endProcesses(sessionId);
        } catch (IOException | RuntimeException e) {
            log.warn("[session] {} 에 앞 사람이 남긴 프로세스를 끝내지 못해 턴을 시작하지 않는다: {}", sessionId, e.toString());
            throw new Rejected("session.sandboxUnavailable",
                    "what the person before left running could not be ended, so the request was not started; try again");
        }
        // 새 사람의 세션이 열리기 전에 적는다 — 그 사람의 턴이 기록에 서기 전에 나간 요청이 앞 사람의 것이 되지 않게.
        store.lastTurn(sessionId).ifPresent(last -> clearedAfter.put(sessionId, last.workflowId()));
        commandsLeft.ended(sessionId);
        if (leftRunning.remove(sessionId)) {
            backgroundEnded.put(sessionId, TurnFailures.backgroundEnded());
        }
        log.info("[session] {} 의 턴의 사람이 바뀌어 샌드박스의 프로세스를 끝냈다", sessionId);
    }

    @Override
    public Optional<String> personLeftBehind(String sessionId) {
        // 마지막 턴을 먼저 읽고 표시를 나중에 본다 — 반대면 그 사이에 비운 샌드박스를 앞 사람의 것으로 답한다.
        return store.lastTurn(sessionId)
                .filter(last -> !last.running() && last.person() != null)
                .filter(last -> !last.workflowId().equals(clearedAfter.get(sessionId)))
                .map(SessionStore.LastTurn::person)
                .filter(person -> store.members(sessionId).stream().anyMatch(m -> m.isPerson() && m.id().equals(person)))
                .filter(runs::isUsable);
    }

    // 끝난 턴의 파일을 가져오는 동안에는 기록이 아직 도는 중이다 — 그때 끝내면 그 턴의 결과를 잃는다.
    private void awaitRecordedEnd(String sessionId) {
        long deadline = System.nanoTime() + TURN_END_WAIT_MS * 1_000_000L;
        while (store.lastTurn(sessionId).filter(SessionStore.LastTurn::running).isPresent()) {
            if (!live.containsKey(sessionId) || System.nanoTime() > deadline) {
                throw busyWithAnother();
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw busyWithAnother();
            }
        }
    }

    private static Rejected busyWithAnother() {
        return new Rejected("session.busy", "another person's request is running; try again when it ends");
    }

    /**
     * 대화가 선 Universe — 그 사람이 거기 더는 닿지 않으면 거절한다(PID-I30 row 6). 어느 Universe 에도 서지 않은 대화는 누구의 턴이든 받는다.
     */
    private SessionUniverse standing(String sessionId, String person) {
        Long opened = store.universe(sessionId).orElse(null);
        if (opened != null && !universes.of(person).contains(opened)) {
            throw new Rejected("session.universeChanged",
                    "you no longer reach the Universe this conversation stands in; ask again in a new conversation");
        }
        return SessionUniverse.of(opened);
    }

    // 대화를 돌리던 것이 지금 설 수 없으면 설 수 있는 것으로 옮긴다(AGH-A12) — 새 대화처럼 만든 사람의 기본, 없으면 배포의 기본이다. 도는 턴이
    // 있거나 옮길 곳이 없으면 그대로 둔다. 돌려주는 것은 그 사실 한 줄이고, 옮기지 않았으면 null 이다.
    private Entry.Failure moveOffUnavailable(SessionInfo session) {
        String sessionId = session.id();
        String stored = store.orchestratorOf(sessionId).orElse(null);
        if (stored == null || turnRunning(sessionId)
                || adapters.find(stored).filter(adapters::stands).isPresent()) {
            return null;
        }
        OrchestratorAdapter next;
        try {
            next = pick(session.ownerId(), null);
        } catch (Rejected none) {
            return null;
        }
        if (!store.moveOrchestrator(sessionId, next.id())) {
            return null;
        }
        closeTellingOfWork(sessionId);
        String from = SessionCapabilities.wireAdapter(stored);
        String to = SessionCapabilities.wireAdapter(next.id());
        log.info("[session] {} moved from {} to {}: the first is not available", sessionId, from, to);
        return TurnFailures.moved(from, to);
    }

    // PID-I31 — 자체 루프는 LLM 호출마다 Group 의 목록을 보지만 Claude Code·Codex 는 이름을 받아 스스로 부른다. 그래서 고른 뒤에 닫힌
    // 이름은 턴이 서기 전에 거절한다. 고른 것은 남아 다시 열리면 그대로 쓰인다. 도는 턴에 합류하는 말은 막지 않는다.
    private void refuseClosedOwnModel(SessionInfo session) {
        String orchestrator = orchestrator(session.id());
        if (!"claude".equals(orchestrator) && !"codex".equals(orchestrator) || turnRunning(session.id())) {
            return;
        }
        String model = model(session.id());
        if (model != null) {
            namedModel(session.ownerId(), store.universe(session.id()).orElse(null), orchestrator, model);
        }
    }

    // 열린 세션의 계정이 빠졌고(한도·정지·로그아웃) 줄 계정이 있으면 놓는다 — 다시 열며 풀이 기록과 함께 옮긴다.
    private void leaveHeldAccount(String sessionId) {
        if (!live.containsKey(sessionId) || turnRunning(sessionId)) {
            return;
        }
        store.credentialAccount(sessionId).ifPresent(account -> store.orchestratorOf(sessionId).ifPresent(stored -> {
            if (credentials.canContinue(SessionCapabilities.wireAdapter(stored), account)) {
                closeTellingOfWork(sessionId);
            }
        }));
    }

    // 백그라운드 작업이 끝나기를 기다릴 수 없는 닫기 — 작업은 세션과 함께 끝나므로 다음에 서는 턴이 그렇다고 말한다.
    private void closeTellingOfWork(String sessionId) {
        if (ownBackgroundWork(sessionId)) {
            backgroundEnded.put(sessionId, TurnFailures.backgroundEndedByReopening());
        }
        closeLive(sessionId);
    }

    // 고름이 바뀌어 닫는다 — 백그라운드 작업이 돌면 두고, 다음 턴이 liveOnStoredChoice 에서 모델을 얹거나 작업이 끝났으면 다시 연다.
    private void closeUnlessWorking(String sessionId) {
        if (!ownBackgroundWork(sessionId)) {
            closeLive(sessionId);
        }
    }

    // 다음 턴이 저장소의 고름으로 다시 열게 이 인스턴스의 열린 세션을 놓는다.
    private void closeLive(String sessionId) {
        OrchestratorSession closed = live.remove(sessionId);
        openedOn.remove(sessionId);
        seenTurn.remove(sessionId);
        if (closed != null) {
            closed.close();
        }
    }

    /** 다른 인스턴스가 이 대화를 이어 열려 한다 — 열린 채로는 그쪽이 열지 못하는 쉬는 세션이면 닫는다. 도는 턴은 건드리지 않는다. */
    boolean letGoIdle(String sessionId) {
        OrchestratorSession idle = live.get(sessionId);
        if (idle == null || !idle.holdsRecordAlone() || idle.runningWorkflowId().isPresent() || !live.remove(sessionId, idle)) {
            return false;
        }
        openedOn.remove(sessionId);
        seenTurn.remove(sessionId);
        idle.close();
        return true;
    }

    /**
     * {@code rest} 넘게 쉰 세션을 놓는다 — 열린 세션마다 docker·ssh 프로세스 한 쌍이 이 컨테이너의 메모리를 쓰고, 샌드박스는 쓰는 중으로 보여
     * 멈추지 않는다. 다음 말이 이어 연다.
     */
    void letGoRested(Duration rest) {
        live.forEach((sessionId, session) -> {
            if (session instanceof OrchestratorBridge bridge && bridge.restedFor(rest)) {
                try {
                    letGoRested(sessionId, bridge, rest);
                } catch (RuntimeException e) {
                    log.warn("[session] {} 의 쉬는 세션을 놓지 못했다: {}", sessionId, e.toString());
                }
            }
        });
    }

    // 말이 오는 중이면 그 말이 이 세션을 쓴다 — 놓지 않는다. 놓는 동안 온 말은 다 놓은 뒤에 새로 연다.
    private void letGoRested(String sessionId, OrchestratorBridge bridge, Duration rest) {
        Lock moving = accountMoves.computeIfAbsent(sessionId, id -> new ReentrantReadWriteLock()).writeLock();
        if (!moving.tryLock()) {
            return;
        }
        try {
            Supplier<Boolean> letGo = () -> {
                if (!bridge.restedFor(rest) || !live.remove(sessionId, bridge)) {
                    return false;
                }
                openedOn.remove(sessionId);
                seenTurn.remove(sessionId);
                bridge.letGo();
                return true;
            };
            if (place == null ? letGo.get() : place.whileNoneOpens(sessionId, letGo).orElse(false)) {
                log.info("[session] {} 가 쉬어 통로를 놓았다 — 열린 세션 {}", sessionId, live.size());
            }
        } finally {
            moving.unlock();
        }
    }

    // 모델 고르기(chooseModel)는 다른 인스턴스가 했을 수 있다 — 그쪽은 저장소의 고름만 바꾸고 이 인스턴스의 열린 세션은 모른다.
    // 그래서 도는 턴이 없는 열린 세션은 턴 앞에서 저장소의 고름과 맞대고, 다르면 닫고 고른 대로 다시 연다.
    // 닫으면 그 세션의 백그라운드 작업이 끝난다 — 고름만 다르면 작업이 끝난 뒤의 턴까지 미루고, 미룰 수 없으면 끝냈다고 말한다.
    // 모델은 미루지 않는다: 끝나지 않는 작업이 있으면 옛 모델로 계속 답하게 되므로 열린 세션에 얹는다.
    private OrchestratorSession liveOnStoredChoice(SessionInfo session) {
        String sessionId = session.id();
        OrchestratorSession opened = live.get(sessionId);
        if (opened != null && opened.runningWorkflowId().isEmpty()) {
            Chosen chosen = store.chosen(sessionId);
            OpenedOn stored = openedOn(sessionId, session.ownerId(), chosen);
            OpenedOn at = openedOn.get(sessionId);
            boolean working = opened.hasBackgroundWork();
            boolean cannotWait = at == null || !stored.place().equals(at.place()) || movedOn(sessionId, opened) || opened.gone();
            if ((cannotWait || !working && !stored.equals(at)) && live.remove(sessionId, opened)) {
                if (working) {
                    backgroundEnded.put(sessionId, TurnFailures.backgroundEndedByReopening());
                }
                opened.close();
            } else {
                // 고름이 열 때와 같아도 얹는다 — 작업이 도는 동안 다른 모델을 얹었다가 되돌린 것일 수 있다.
                opened.useModel(chosen.model());
            }
        }
        return live.computeIfAbsent(sessionId, id -> open(id, session.ownerId()));
    }

    // Conversation Trigger 의 턴은 tick 을 쥔 인스턴스에서 돈다 — 사람이 붙은 인스턴스의 열린 세션은 그 턴을 모르므로 저장소에서 다시 연다.
    // 오케스트레이터가 스스로 연 턴은 열린 세션이 돌린 것이라 세지 않는다.
    private boolean movedOn(String sessionId, OrchestratorSession opened) {
        String seen = seenTurn.get(sessionId);
        return seen != null && store.turnsAfter(sessionId, seen).stream().anyMatch(turn -> !opened.ran(turn));
    }

    private static String chosenKey(Chosen chosen) {
        return chosen.model() + "|" + chosen.effort();
    }

    // 열린 세션이 선 자리 — 대화를 돌리는 것, 고른 모델·effort, 풀이 준 계정, 등록된 MCP 서버 목록. 다른 인스턴스나 계정 이동이 저장소의 것을 바꾸면
    // 다음 턴 앞에서 닫고 새로 연다(계정이 바뀌면 오케스트레이터의 기록이 따라 옮겨졌고, 새로 열며 그것으로 이어진다). 서버 목록은
    // 열 때 세션에 박히므로, 등록·삭제가 다음 턴에 닿으려면 다시 열어야 한다.
    private OpenedOn openedOn(String sessionId, String owner, Chosen chosen) {
        return new OpenedOn(store.orchestratorOf(sessionId).orElse("") + "|" + store.credentialAccount(sessionId).orElse(""),
                chosenKey(chosen) + "|" + serversKey(owner) + "|" + executor.orchestratorEnvironment(sessionId));
    }

    /**
     * @param place  기록이 놓인 곳(대화를 돌리는 것, 계정) — 바뀌면 열린 세션으로는 더 이을 수 없다
     * @param choice 다음에 열 때 얹힐 것 — 바뀌어도 열린 세션은 옛것으로 이어 갈 수 있다
     */
    private record OpenedOn(String place, String choice) {
    }

    private String serversKey(String owner) {
        // 사람이 자기 것으로 등록한 서버의 토큰은 등록한 로그인 방식에 묶인다 — 같은 이름·주소로 다시 등록해도 방식이 다르면 옛 것은 던진다.
        return Stream.concat(settings.servers().inConversation().stream().map(SessionService::serverKey),
                        personalServers.of(owner).stream().map(PersonalServers.Attached::server)
                                .map(s -> serverKey(s) + "#" + s.authMode()))
                .collect(Collectors.joining(","));
    }

    private static String serverKey(McpServer server) {
        return server.name() + "=" + server.listed() + (server.viaPc() ? "@pc" : "");
    }

    /**
     * 이 인스턴스에서 도는 턴을 멈추고, 멈출 때까지(한도 안에서) 기다린다 — 이 인스턴스가 연 세션이 없거나 도는 턴이 없으면 아무것도
     * 하지 않는다.
     *
     * @return 도는 턴을 멈췄으면 true
     */
    boolean interruptForMove(String sessionId) {
        OrchestratorSession orchestratorSession = live.get(sessionId);
        if (orchestratorSession == null || orchestratorSession.runningWorkflowId().isEmpty()) {
            return false;
        }
        String workflowId = orchestratorSession.runningWorkflowId().get();
        orchestratorSession.interruptOnly();
        awaitStopped(orchestratorSession, workflowId);
        return true;
    }

    /**
     * 가득 찬 계정의 대화 하나를 {@code carry} 로 옮긴다 — 무엇까지 끝내고 옮길지는 {@code step} 이 정한다. 옮긴 대화의 열린 세션은 닫혀 다음
     * 턴이 새 계정에서 열린다. 다른 인스턴스가 쥔 대화는 그 인스턴스가 자기 읽기에서 옮긴다.
     */
    OrchestratorAccounts.LiveSessions.Moved moveOffFullAccount(String sessionId, String account, OrchestratorAccounts.Step step,
                                                              BooleanSupplier carry) {
        if (place != null && place.heldElsewhere(sessionId)) {
            return OrchestratorAccounts.LiveSessions.Moved.LEFT;
        }
        boolean stopped = false;
        if (turnRunning(sessionId)) {
            if (step != OrchestratorAccounts.Step.TURNS || !stopToContinue(sessionId, account)) {
                return OrchestratorAccounts.LiveSessions.Moved.LEFT;
            }
            stopped = true;
        }
        // 샌드박스에 묻는 것은 오래 걸릴 수 있어 새 턴을 세워 두기 전에 한다. 답이 없으면 도는 것이 있다고 본다.
        boolean left = executor.hasBackgroundWork(sessionId);
        Lock moving = accountMoves.computeIfAbsent(sessionId, id -> new ReentrantReadWriteLock()).writeLock();
        if (!moving.tryLock()) {
            return OrchestratorAccounts.LiveSessions.Moved.LEFT;
        }
        try {
            BooleanSupplier move = () -> moveIdle(sessionId, step, left, carry);
            boolean moved = place == null ? move.getAsBoolean()
                    : place.whileNoneOpens(sessionId, move::getAsBoolean).orElse(false);
            return !moved ? OrchestratorAccounts.LiveSessions.Moved.LEFT
                    : stopped ? OrchestratorAccounts.LiveSessions.Moved.STOPPED_AND_MOVED
                    : OrchestratorAccounts.LiveSessions.Moved.MOVED;
        } finally {
            moving.unlock();
        }
    }

    private boolean moveIdle(String sessionId, OrchestratorAccounts.Step step, boolean left, BooleanSupplier carry) {
        boolean background = left || backgroundWorkRuns(sessionId);
        if (turnRunning(sessionId) || background && step == OrchestratorAccounts.Step.IDLE || !carry.getAsBoolean()) {
            return false;
        }
        if (background) {
            commandsLeft.beforeEnding(sessionId);
        }
        // 기다리던 명령은 그 기다림이 없어졌다고 말한다 — 그 밖에 남은 프로세스만 다음에 서는 턴이 말한다.
        boolean leftUnwaited = left && commandsLeft.among(List.of(sessionId)).isEmpty();
        closeTellingOfWork(sessionId);
        if (background) {
            try {
                // 기다리던 명령의 기다림은 거두지 않는다 — 없어진 것으로 읽혀 대화가 그 소식으로 다시 돈다.
                executor.endProcesses(sessionId);
                if (leftUnwaited) {
                    backgroundEnded.put(sessionId, TurnFailures.backgroundEndedByReopening());
                }
            } catch (IOException | RuntimeException e) {
                log.warn("[session] {} 를 가득 찬 계정에서 옮겼지만 샌드박스에 남은 것을 끝내지 못했다: {}", sessionId, e.toString());
            }
            log.info("[session] {} 를 가득 찬 계정에서 옮기며 백그라운드 작업을 끝냈다", sessionId);
        }
        return true;
    }

    // 멈춤을 먼저 적는다 — 멈추는 사이에 사람이 한 말이 그 표시를 지워, 앱이 겹쳐 이어 가지 않는다.
    private boolean stopToContinue(String sessionId, String account) {
        store.limitStopped(sessionId, account, Instant.now());
        boolean stopped = false;
        try {
            stopped = interruptForMove(sessionId);
        } finally {
            if (!stopped) {
                store.clearLimitStop(sessionId);
            }
        }
        if (!stopped || turnRunning(sessionId)) {
            return false;
        }
        long deadline = System.nanoTime() + TURN_END_WAIT_MS * 1_000_000L;
        while (store.lastTurn(sessionId).filter(SessionStore.LastTurn::running).isPresent() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /**
     * 이 대화의 턴이 다른 인스턴스에서 돌면 그쪽에서 멈춘다 — 누가 멈출 수 있는지는 부르는 쪽이 이미 보았다.
     *
     * @throws Rejected 그 인스턴스에 닿지 못했다. 멈추라 한 것은 적혀, 그것이 죽어도 턴이 이어지지 않는다
     */
    void stopElsewhere(String sessionId) {
        Optional<AgentInstance> there = turnRunning(sessionId) ? Optional.empty() : elsewhere(sessionId);
        if (there.isPresent()) {
            store.noteStopRequested(sessionId);
            place.stop(there.get(), sessionId);
        }
    }

    // 계정의 기본 모델·effort 는 새 대화의 시작값일 뿐이다 — 요청이 정한 것이 이기고, 설정을 읽지 못해도 대화는 연다. 열린 대화의
    // 고름을 바꿀 때(chooseModel)는 얹지 않는다 — 화면이 사람이 고른 것을 보낸다.
    private Chosen withAccountDefaults(String person, Chosen requested) {
        String model = requested.model();
        if (model == null) {
            try {
                model = modelChoices.accountDefault(person);
            } catch (RuntimeException e) {
                log.warn("[session] 사람의 계정 기본 모델을 읽지 못해 배포의 기본으로 대화를 연다: {}", e.toString());
            }
        }
        String effort = requested.effort();
        if (effort == null) {
            try {
                effort = choicesOf.apply(person).get(UserSettingService.EFFORT);
            } catch (RuntimeException e) {
                log.warn("[session] 사람의 계정 effort 를 읽지 못해 모델의 effort 로 대화를 연다: {}", e.toString());
            }
        }
        return new Chosen(model, effort);
    }

    private static Chosen chosen(String model, String effort) {
        String m = model == null || model.isBlank() ? null : model.strip();
        if (m != null && m.length() > MAX_MODEL) {
            throw new Rejected("request.invalid", "model is at most " + MAX_MODEL + " characters");
        }
        String e = effort == null || effort.isBlank() ? null : effort.strip().toLowerCase(Locale.ROOT);
        if (e != null && !EFFORTS.contains(e)) {
            throw new Rejected("request.invalid", "effort is none, low, medium or high");
        }
        return new Chosen(m, e);
    }

    /** 대화가 선 Universe — 어느 Universe 에도 서지 않았으면 null. */
    Long universe(String sessionId) {
        return store.universe(sessionId).orElse(null);
    }

    /** 대화가 고른 모델(등록한 모델의 id). 고르지 않았으면 null — 계정·배포의 기본으로 답한다. */
    String model(String sessionId) {
        return store.chosen(sessionId).model();
    }

    /** 대화를 돌리는 오케스트레이터의 계약 이름(native|codex|claude). 기록이 없으면 null. */
    String orchestrator(String sessionId) {
        return store.orchestratorOf(sessionId).map(SessionCapabilities::wireAdapter).orElse(null);
    }

    /** 대화가 고른 effort. 고르지 않았으면 null — 모델의 것으로 답한다. */
    String effort(String sessionId) {
        return store.chosen(sessionId).effort();
    }

    // 언어는 답할 말씨의 힌트, 시간대는 프롬프트의 오늘 날짜, 이어 물을 질문은 보조다 — 설정을 읽지 못해도 턴은 시작한다
    // (언어 힌트 없이, 시간대는 제품의 기본, 질문은 기본대로).
    private Map<String, String> choices(String person) {
        try {
            Map<String, String> choices = choicesOf.apply(person);
            return choices == null ? Map.of() : choices;
        } catch (RuntimeException e) {
            log.warn("[session] 사람의 개인 설정을 읽지 못해 언어 힌트 없이 턴을 연다: {}", e.toString());
            return Map.of();
        }
    }

    /** 대화 제목을 바꾼다 — 참가자면 누구나. 바꾼 제목은 첫 말이 덮지 않는다. */
    void rename(String sessionId, String person, String title) {
        requireConversation(sessionId, person);
        if (!store.rename(sessionId, title)) {
            throw new Rejected("request.invalid", "title is required");
        }
    }

    /** @throws Rejected 이 사람이 이 대화에 남긴 그 토막이 없다 */
    Entry.VoiceTalk voiceTalk(String sessionId, String person, String talkId) {
        requireConversation(sessionId, person);
        return store.voiceTalk(sessionId, person, talkId)
                .orElseThrow(() -> new Rejected("session.notFound", "no such talk in this conversation"));
    }

    /** @throws Rejected 글이 비었거나 모르는 쪽의 말이거나, {@code talkId} 가 UUID 가 아니거나 다른 대화의 것이다 */
    void keepVoiceTalk(String sessionId, String person, String talkId, List<Entries.VoiceLine> lines) {
        requireConversation(sessionId, person);
        if (!TALK_ID.matcher(talkId).matches() || lines == null || lines.isEmpty() || !lines.stream().allMatch(l -> l != null
                && VOICE_SIDES.contains(l.by()) && l.at() != null && l.text() != null && !l.text().isBlank())) {
            throw new Rejected("request.invalid", "a talk has a UUID and lines, each with by, text and at");
        }
        if (!store.keepVoiceTalk(sessionId, person, talkId, lines.stream()
                .map(l -> new Entry.VoiceTalk.Line(l.by(), l.text(), l.at())).toList())) {
            throw new Rejected("request.invalid", "this talk stands in another conversation");
        }
        lines.stream().filter(l -> Entry.VoiceTalk.BY_PERSON.equals(l.by())).findFirst()
                .ifPresent(l -> store.titleIfUntitled(sessionId, l.text()));
    }

    private Said post(String sessionId, String person, String text) {
        store.recordPersonMessage(sessionId, person, text);
        return new Said(null, "posted");
    }

    // 사람이 하나뿐이면 지금과 같다. 둘 이상이면 에이전트 이름을 @ 로 부른 말만 에이전트에게 간다.
    private static boolean callsAgent(List<Member> members, String text) {
        long people = members.stream().filter(Member::isPerson).count();
        if (people <= 1) {
            return true;
        }
        return members.stream().filter(m -> Member.AGENT.equals(m.kind())).anyMatch(m -> mentions(text, m.name()));
    }

    /** 대소문자를 무시하고 {@code @이름} 이 이름 그대로 한 낱말로 들어 있는가. 사람의 태그는 이름이 같아도 세지 않는다. */
    static boolean mentions(String text, String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String haystack = PersonTags.without(text).toLowerCase(Locale.ROOT);
        String needle = "@" + name.strip().toLowerCase(Locale.ROOT);
        for (int at = haystack.indexOf(needle); at >= 0; at = haystack.indexOf(needle, at + 1)) {
            int end = at + needle.length();
            boolean startsWord = at == 0 || !isNameChar(haystack.codePointBefore(at));
            boolean endsWord = end == haystack.length() || !isNameChar(haystack.codePointAt(end));
            if (startsWord && endsWord) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNameChar(int codePoint) {
        return Character.isLetterOrDigit(codePoint) || codePoint == '_' || codePoint == '-';
    }

    /** 질문에 답한다 — 그 턴을 일으킨 사람만. 다른 사람은 없는 질문과 같은 답이다. */
    void answer(String sessionId, String person, String questionId, Answer answer) {
        Optional<AgentInstance> there = turnRunning(sessionId) ? Optional.empty() : elsewhere(sessionId);
        if (there.isPresent()) {
            requireParticipant(sessionId, person);
            place.answer(there.get(), sessionId, person, questionId, answer);
            return;
        }
        answerHere(sessionId, person, questionId, answer);
    }

    void answerHere(String sessionId, String person, String questionId, Answer answer) {
        SessionInfo session = requireParticipant(sessionId, person);
        if (AskCards.isAsk(questionId)) {
            // 쉬는 Claude Code 세션은 모르는 질문의 답을 새 말로 받는다 — 에이전트도 지나는 이 길에서 먼저 거절한다.
            throw new Rejected("question.notFound", "no such question");
        }
        SessionStore.OpenQuestion later = store.openQuestions(sessionId, person).stream()
                .filter(q -> q.question().id().equals(questionId)).findFirst().orElse(null);
        if (later != null) {
            answerLater(session, person, later, answer);
            return;
        }
        OrchestratorSession orchestratorSession = live.get(sessionId);
        if (orchestratorSession == null || orchestratorSession.gone() || !orchestratorSession.runningInitiator()
                .or(() -> Optional.ofNullable(session.ownerId())).filter(person::equals).isPresent()) {
            throw new Rejected("question.notFound", "no such question");
        }
        // 같은 카드가 두 곳에 선다 — 늦은 쪽의 답이 새 말로 들어가 일이 두 번 돌지 않는다(SBS-C7).
        if (store.questionAnswered(sessionId, questionId)) {
            throw new Rejected("question.notFound", "no such question");
        }
        try {
            orchestratorSession.answer(questionId, answer);
        } catch (IllegalArgumentException e) {
            throw new Rejected("question.notFound", "no such question");
        }
    }

    // 턴이 기다리지 않은 질문의 답은 그 사람의 다음 말이다 — 도는 턴에 합류하거나 새 턴을 연다. 먼저 닫아, 두 번 누른 답이 턴을 둘 열지 않는다.
    // 새 턴은 물은 턴을 잇는다 — 맡긴 일이면 그 결과와 카드도 기본 채팅으로 간다(SBS-C7).
    private void answerLater(SessionInfo session, String person, SessionStore.OpenQuestion open, Answer answer) {
        Entry.Question question = open.question();
        String id = session.id();
        String text = answerWords(question, answer);
        if (text == null || text.isBlank()) {
            throw new Rejected("request.invalid", "an answer is required");
        }
        if (!turnRunning(id) && !"idle".equals(session.state())) {
            throw new Rejected("session.busy", "a request is running in this conversation");
        }
        if (!store.closeQuestion(id, person, question.id(), text)) {
            throw new Rejected("question.notFound", "no such question");
        }
        store.stampNextAsContinuing(id, open.workflowId());
        boolean started = false;
        try {
            store.clearLimitStop(id);
            started = "started".equals(startOrJoin(session, person, SubSessionMessages.naming(question, text), null).mode());
        } catch (RuntimeException e) {
            store.reopenQuestion(id, person, question.id());
            throw e;
        } finally {
            if (!started) {
                store.stampNextAsContinuing(id, null);
            }
        }
        afterSaid.accept(id, person);
    }

    // 머리글이 없는 질문도 있어, 여럿이면 어느 답이 어느 질문의 것인지 질문의 글로 적는다.
    private static String answerWords(Entry.Question question, Answer answer) {
        List<UserQuestion> asked = question.questions();
        if (asked.size() < 2 || answer.answers().size() != asked.size()
                || SubSessionMessages.answeredByDefaultChat(answer.text())) {
            return answer.text();
        }
        return IntStream.range(0, asked.size())
                .mapToObj(i -> asked.get(i).question() + ": " + answer.answers().get(i).words())
                .collect(Collectors.joining("\n"));
    }

    /** 쓰기 확인의 결정 — 확인은 그 턴을 일으킨 사람의 권한으로 도는 것이라 그 사람의 결정만 받는다. */
    DecisionResult decide(String sessionId, String person, String confirmationId, Decision decision) {
        return decide(sessionId, person, confirmationId, decision, CardSecrets.NONE);
    }

    DecisionResult decide(String sessionId, String person, String confirmationId, Decision decision,
                          CardSecrets secrets) {
        return decide(sessionId, person, confirmationId, decision, secrets, Map.of());
    }

    DecisionResult decide(String sessionId, String person, String confirmationId, Decision decision,
                          CardSecrets secrets, Map<String, Object> content) {
        return decide(sessionId, person, confirmationId, decision, secrets, content, null);
    }

    DecisionResult decide(String sessionId, String person, String confirmationId, Decision decision,
                          CardSecrets secrets, Map<String, Object> content, String text) {
        requireParticipant(sessionId, person);
        return relay.decide(confirmationId, decision, person, secrets, content, text);
    }

    /** 이 사람이 답할, 이 프로세스에서 기다리는 카드에서 바꿀 수 있는 값. */
    Optional<CardEdits> cardEdits(String sessionId, String person, String confirmationId) {
        requireParticipant(sessionId, person);
        return relay.edits(confirmationId, person);
    }

    /**
     * 턴의 답을 대화에 공유한다 — 그 턴을 일으킨 사람만. 다른 사람에게는 없는 턴과 같은 답이다(턴이 있다는 것도 알리지 않는다).
     *
     * @return 새로 공유한 답의 수. 이미 공유했거나 공유할 것이 없으면 0 — 감사도 남기지 않는다
     */
    int share(String sessionId, String person, String workflowId) {
        requireParticipant(sessionId, person);
        SessionStore.Shared shared = store.share(sessionId, workflowId, person);
        switch (shared.outcome()) {
            case NOT_FOUND -> throw new Rejected("workflow.notFound", "no such workflow");
            case RUNNING -> throw new Rejected("workflow.running", "the workflow is still running; share it when it ends");
            case SHARED -> {
                audit.record(new AuditEntry(Instant.now(), sessionId, workflowId, person,
                        AuditEntry.Action.MESSAGE_SHARED, null, null, "OK", null, null));
            }
            case NOTHING -> {
            }
        }
        return shared.entries();
    }

    /**
     * 도구 호출이 낸 결과 표의 한 쪽을 부른 사람으로 다시 읽는다 — quvi-data 가 그 사람의 토큰으로, 그 사람의 Access Rule·Masking
     * 으로 다시 돈다. 표를 낸 호출의 사람이 받은 행을 내주는 길은 없다. quvi-data 의 거절은 그 글 그대로 {@code table.refused} 다.
     * quvi-data 가 붙지 않은 배포에는 표가 없다 — 어느 표든 없는 표와 같다.
     *
     * @param n        그 도구 호출에서 이 사람에게 선 표 목록({@link Wire#shownTables})의 자리
     * @param showsSql 이 사람이 {@link SqlFloor} 를 넘는다 — 화면에 실린 목록과 같은 판정이어야 자리가 맞는다
     */
    SessionApi.TablePage tablePage(String sessionId, String person, boolean showsSql, String workflowId,
                                   String entryId, int n, int offset, int limit) {
        if (attachedServers().isEmpty()) {
            throw new Rejected("table.notFound", "no such table");
        }
        List<Entry.ResultTable> tables = Wire.shownTables(store.tablesOf(sessionId, workflowId, entryId, person)
                .orElseThrow(() -> new Rejected("table.notFound", "no such table")), showsSql);
        if (n < 0 || n >= tables.size()) {
            throw new Rejected("table.notFound", "no such table");
        }
        Entry.ResultTable table = tables.get(n);
        if (table.failed()) {
            throw new Rejected("table.notFound", "no such table");
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put(ScreenTools.WORKFLOW_ID, table.workflowId());
        args.put(ScreenTools.INDEX, table.index());
        args.put("offset", offset);
        args.put("limit", limit);
        // 표를 다시 읽는 것도 그 사람의 일이다 — 지금 계정을 보고, 막힌 계정이면 읽지 않는다.
        SessionUniverse standing = standing(sessionId, person);
        if (!runs.startRun(person, standing)) {
            throw new Rejected("auth.accountUnavailable", "the account is not active");
        }
        ToolGate gate = relay.reader(person, sessionId, serversMetBy(person, sessionId), ownTokens(person), pcRoute(sessionId, person));
        ToolGate.Read read;
        try {
            // 읽는 도구는 서버가 밝힌 입력·출력 schema 의 모양으로 고른다 — 그런 도구가 없는 서버의 표는 없는 표와 같다.
            String pageTool;
            try {
                pageTool = ResultTables.pageTool(gate.listAllTools());
            } catch (ToolGate.ListUnavailable e) {
                log.warn("table page of session {} could not be read: {}", sessionId, e.getMessage());
                throw new Rejected("table.unavailable", "the data server could not be reached");
            }
            if (pageTool == null) {
                throw new Rejected("table.notFound", "no such table");
            }
            read = gate.read(workflowId, pageTool, args);
        } finally {
            gate.close();
        }
        if (read instanceof ToolGate.Read.Refused refused) {
            throw new Rejected("table.refused", refused.text());
        }
        if (read instanceof ToolGate.Read.ActionRequired action) {
            throw new Rejected("table.refused", action.message());
        }
        if (read instanceof ToolGate.Read.Unreachable unreachable) {
            log.warn("table page of session {} could not be read: {}", sessionId, unreachable.reason());
            throw new Rejected("table.unavailable", "the data server could not be reached");
        }
        return page(((ToolGate.Read.Done) read).text(), offset);
    }

    private SessionApi.TablePage page(String text, int offset) {
        JsonNode body;
        try {
            body = json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new Rejected("table.unavailable", "the data server answered with no table");
        }
        List<SessionApi.TableColumn> columns = new ArrayList<>();
        for (JsonNode c : body.path("columns")) {
            columns.add(new SessionApi.TableColumn(c.path("name").asText(""),
                    c.hasNonNull("label") ? c.get("label").asText() : null));
        }
        List<List<JsonNode>> rows = new ArrayList<>();
        for (JsonNode row : body.path("rows")) {
            List<JsonNode> cells = new ArrayList<>();
            row.forEach(cells::add);
            rows.add(cells);
        }
        return new SessionApi.TablePage(columns, rows, body.path("offset").asLong(offset),
                body.path("rowCount").canConvertToLong() ? body.get("rowCount").asLong() : null,
                body.path("hasMore").asBoolean(false) ? Boolean.TRUE : null);
    }

    // ===== 화면이 데이터 서버의 도구를 부르는 문 =====
    //
    // 어느 도구를 부를 수 있는지·어떤 인자를 받는지·사람에게 묻는지는 서버가 그 도구에 밝힌 MCP 표준의 표시가 정한다(ScreenTools) — 이
    // 면은 서버의 도구 이름을 모른다(조회 목적의 둘만 예외다 — 아래). 문은 넷이다: 읽기(GET data — readOnlyHint 가 참인 도구), 문장
    // 실행(POST data — SQL 을 받는다고 밝힌 인자가 있는 도구), 화면 도구(screen — 바꾸는 도구는 서버의 물음이 부른 사람의 화면에 간다),
    // 파일(screen …/file — 결과의 resource_link 를 흘린다). 넷 모두 부른 사람이 지금 계정으로 찍은 토큰으로 부르고, 결과는 어디에도
    // 남기지 않는다. 같은 사람의 모델이 그 도구를 어떤 인자로든 부를 수 있으니, 서버가 밝힌 인자를 화면에서 더 좁히지 않는다.

    /**
     * 작업 공간(SQL 편집기·표 목록·완성 목록)의 읽기 하나 — 서버가 앱이 부른다고, 아무것도 바꾸지 않는다고 밝힌 도구만이다. 인자는 쿼리로
     * 와 그 도구의 입력 schema 대로 읽는다({@link ScreenTools#queryArguments}).
     *
     * @param workflowId 작업 공간의 자리가 딸린 이 Session 의 Workflow. 없으면 null — 감사의 Workflow 칸이 빈다
     * @param showsSql   이 사람이 {@link SqlFloor} 를 넘는다 — 결과를 자리로 가리키는 도구의 자리를 화면에 실린 목록과 같은 판정으로 센다
     */
    SessionApi.DataLookup lookup(String sessionId, String person, boolean showsSql, String workflowId, String tool,
                                 Map<String, List<String>> query) {
        ToolGate gate = openGate(sessionId, person);
        try {
            McpToolSpec spec = appTool(gate, sessionId, tool);
            tool = spec.name();
            if (!spec.declaredReadOnly()) {
                throw new Rejected("data.notFound", "no such data read");
            }
            Map<String, Object> args = ScreenTools.queryArguments(spec, query);
            args = resultArguments(sessionId, person, showsSql, workflowId, spec, args);
            return new SessionApi.DataLookup(envelopeData(read(gate, sessionId, workflowId, tool, args)));
        } finally {
            gate.close();
        }
    }

    /**
     * 화면이 부를 수 있는 도구 하나를 부른 사람으로 부른다. 서버가 앱이 부른다고 밝히지 않은 도구·서버가 모르는 도구는 없는 도구이고, 그
     * 도구의 입력 schema 밖의 인자는 서버를 부르지 않고 끝난다. 아무것도 바꾸지 않는다고 밝힌 도구는 읽기다 — 서버가 물으면 거절로 끝난다.
     * 그 밖의 도구는 쓰기다 — 서버가 사람의 답을 구하면 그 물음을 결과 대신 돌려주고, 쓰기 전에 스스로 묻는다고 등록되지 않은 서버면 부르기
     * 전에 quring 의 물음을 돌려준다. 이 면은 답하지 않는다.
     */
    SessionApi.ScreenResult screen(String sessionId, String person, boolean showsSql, String loginSession,
                                   String workflowId, String tool, JsonNode arguments) {
        ScreenTools.envelope(arguments);
        ToolGate gate = openGate(sessionId, person);
        try {
            McpToolSpec spec = appTool(gate, sessionId, tool);
            tool = spec.name();
            Map<String, Object> args = ScreenTools.arguments(spec, arguments);
            args = resultArguments(sessionId, person, showsSql, workflowId, spec, args);
            if (spec.declaredReadOnly()) {
                JsonNode body = envelopeData(read(gate, sessionId, workflowId, tool, args));
                return new SessionApi.ScreenResult(McpToolSpec.ROLE_INQUIRY_PURPOSE_POLICY.equals(spec.role())
                        ? purposeView(person, body) : body, null, spec.uiResourceUri());
            }
            if (McpToolSpec.ROLE_INQUIRY_PURPOSE_CHOICE.equals(spec.role())) {
                mayChoose(gate, sessionId, person, loginSession, workflowId);
            }
            McpServer server = serverOf(gate, sessionId, person, tool);
            if (!server.asksBeforeWrites()) {
                return askBeforeCall(server, sessionId, person, workflowId, spec, args);
            }
            return screenWrite(gate, sessionId, person, workflowId, tool, args, null, null, null);
        } finally {
            gate.close();
        }
    }

    // 도구를 낸 서버의 등록 — PC 를 거치지 않는 서버 하나만 붙었으면 문이 서버 이름을 달지 않는다.
    private McpServer serverOf(ToolGate gate, String sessionId, String person, String tool) {
        AttachedServers met = serversMetBy(person, sessionId);
        String name = gate.toolServers().get(tool);
        List<McpServer> servers = name == null ? met.all() : met.inConversation();
        return servers.stream().filter(s -> name == null ? servers.size() == 1 : name.equals(s.name())).findFirst()
                .orElseThrow(() -> new Rejected("data.unavailable", "the server that offers this tool is no longer attached"));
    }

    // 서버가 쓰기마다 묻는지 알 수 없다 — 부르기 전에 무엇을 부르는지로 quring 이 묻는다.
    private SessionApi.ScreenResult askBeforeCall(McpServer server, String sessionId, String person, String workflowId,
                                                  McpToolSpec spec, Map<String, Object> args) {
        ScreenAsks asks = mayAsk();
        List<String> lines = new ArrayList<>(CallLines.of(server.name(), spec.name(), args));
        lines.addAll(CallLines.files(spec.inputSchema(), args));
        return pending(sessionId, workflowId, person, spec.name(), asks.issueOwn(person, sessionId, workflowId, spec.name(),
                args, server, String.join("\n", lines), OWN_QUESTION));
    }

    private ScreenAsks mayAsk() {
        if (screenAsks == null) {
            throw new Rejected("data.refused", "This needs your answer, which this deployment cannot ask for. "
                    + "Nothing was written.");
        }
        return screenAsks;
    }

    private SessionApi.ScreenResult pending(String sessionId, String workflowId, String person, String tool,
                                            ScreenAsks.Pending pending) {
        auditAsk(sessionId, workflowId, person, AuditEntry.Action.CONFIRMATION_REQUESTED, tool, pending.id(), null,
                pending.callId());
        return new SessionApi.ScreenResult(null, new SessionApi.ScreenPending(pending.id(), pending.message(),
                pending.requestedSchema(), pending.state(), pending.token(), pending.expiresAt()));
    }

    /**
     * 도구 호출 하나의 Tool Screen 과 그 결과 — 결과는 도구를 다시 부르지 않고 그 턴이 둔 것이고, 화면은 지금 붙은 것이다.
     *
     * @param head 화면과 결과 없이 자리만
     * @throws Rejected {@code toolScreen.notFound} — 그 턴을 시작한 사람이 아니거나, 둔 결과가 없거나, 지금 붙은 화면이 없다. 어느 쪽인지
     *                  가르지 않는다
     */
    SessionApi.ToolScreen toolScreen(String sessionId, String person, String workflowId, String callId, boolean head) {
        ToolResultStore.Kept kept = keptResult(sessionId, person, workflowId, callId);
        if (kept.html() != null) {
            // 확인 카드의 미리 보기 — 아직 붙지 않은 화면이라 붙은 것을 찾지 않는다.
            return head ? new SessionApi.ToolScreen(kept.server(), kept.tool(), PREVIEW_VERSION, kept.input(), null, null, null)
                    : new SessionApi.ToolScreen(kept.server(), kept.tool(), PREVIEW_VERSION, kept.input(), kept.html(),
                            kept.content(), kept.structuredContent());
        }
        if (head) {
            return toolScreens.attached(kept.server(), kept.tool()).map(a -> new SessionApi.ToolScreen(a.server(),
                    a.tool(), a.version(), kept.input(), null, null, null)).orElseThrow(SessionService::noToolScreen);
        }
        return toolScreens.drawn(kept.server(), kept.tool()).map(d -> new SessionApi.ToolScreen(d.server(), d.tool(),
                        d.version(), kept.input(), d.html(), kept.content(), kept.structuredContent()))
                .orElseThrow(SessionService::noToolScreen);
    }

    /** 그 사람의 화면이 결과를 그리지 못했다 — 때만 적고, 결과의 내용은 적지 않는다. */
    void toolScreenFailed(String sessionId, String person, String workflowId, String callId, Long version) {
        if (version == null) {
            throw new Rejected("request.invalid", "version is the version of the Tool Screen that could not draw");
        }
        ToolResultStore.Kept kept = keptResult(sessionId, person, workflowId, callId);
        if (kept.html() == null) {
            toolScreens.failed(kept.server(), kept.tool(), version);
        }
    }

    private ToolResultStore.Kept keptResult(String sessionId, String person, String workflowId, String callId) {
        requireParticipant(sessionId, person);
        if (toolResults == null) {
            throw noToolScreen();
        }
        return toolResults.find(sessionId, workflowId, callId, person).orElseThrow(SessionService::noToolScreen);
    }

    private static Rejected noToolScreen() {
        return new Rejected("toolScreen.notFound", "no Tool Screen draws this call");
    }

    private static final long PREVIEW_VERSION = 0;

    private static final String UI_SCHEME = "ui://";
    private static final String UI_MIME = "text/html";
    private static final int UI_MAX_BYTES = 1_000_000;
    // MCP 의 resources/read 가 모르는 자원에 내는 code.
    private static final int RESOURCE_NOT_FOUND = -32002;

    /**
     * 도구가 자기 화면으로 밝힌 MCP Apps 자원 하나 — 붙은 서버의 목록에서 어느 도구의 {@code _meta.ui.resourceUri} 로 밝혀진 주소만
     * 읽는다(서버가 낸 화면이 아닌 자원을 이 문으로 읽지 못하게 한다). 같은 서버에서 부른 사람의 토큰으로 읽고 어디에도 남기지 않는다.
     *
     * @throws Rejected {@code request.invalid}(주소가 {@code ui://} 가 아님) · {@code data.notFound}(어느 도구도 밝히지 않았거나 서버가
     *                  모르는 자원) · {@code data.refused} · {@code data.unavailable}(HTML 이 아니거나 너무 큼, 닿지 못함)
     */
    SessionApi.UiResource uiResource(String sessionId, String person, String uri) {
        if (uri == null || !uri.startsWith(UI_SCHEME) || uri.length() == UI_SCHEME.length()) {
            throw new Rejected("request.invalid", "uri is a ui:// address");
        }
        ToolGate gate = openGate(sessionId, person);
        try {
            List<McpToolSpec> listed;
            try {
                listed = gate.listAllTools();
            } catch (ToolGate.ListUnavailable e) {
                log.warn("the data server's tools for session {} could not be listed: {}", sessionId, e.getMessage());
                throw new Rejected("data.unavailable", "the data server could not be reached");
            }
            if (listed.stream().noneMatch(t -> uri.equals(t.uiResourceUri()))) {
                throw new Rejected("data.notFound", "no tool of the data server names this screen");
            }
            McpClient.Resource resource;
            try {
                resource = gate.uiResource(uri);
            } catch (McpConsentRequired e) {
                throw e;
            } catch (McpClientException e) {
                if (e.rpcCode() == RESOURCE_NOT_FOUND) {
                    throw new Rejected("data.notFound", "the data server has no such screen");
                }
                if (e.rpcCode() != 0) {
                    throw new Rejected("data.refused", e.rpcMessage());
                }
                log.warn("screen {} of session {} could not be read: {}", uri, sessionId, e.getMessage());
                throw new Rejected("data.unavailable", "the data server could not be reached");
            }
            String mime = resource.mimeType();
            if (mime == null || !mime.toLowerCase(Locale.ROOT).startsWith(UI_MIME) || resource.bytes().length > UI_MAX_BYTES) {
                throw new Rejected("data.unavailable", "the data server gave no screen of the size and kind a screen is");
            }
            return new SessionApi.UiResource(uri, mime, new String(resource.bytes(), StandardCharsets.UTF_8));
        } finally {
            gate.close();
        }
    }

    /** 화면의 호출 하나가 지나는 문 — 참가자이고, 데이터 서버가 붙었고, 쓸 수 있는 계정이어야 연다. 닫는 것은 부른 쪽이다. */
    private ToolGate openGate(String sessionId, String person) {
        requireParticipant(sessionId, person);
        if (attachedServers().isEmpty()) {
            throw new Rejected("data.notFound", "this deployment has no data server");
        }
        startRun(sessionId, person);
        return relay.reader(person, sessionId, serversMetBy(person, sessionId), ownTokens(person), pcRoute(sessionId, person));
    }

    private void startRun(String sessionId, String person) {
        SessionUniverse standing = standing(sessionId, person);
        if (!runs.startRun(person, standing)) {
            throw new Rejected("auth.accountUnavailable", "the account is not active");
        }
    }

    /** 등록된 서버 하나를 그 사람으로 부르는 문과 그 사람에게 적용되는 Group 이 도구에 건 것. */
    record ServerGate(McpServer server, ToolGate gate, ToolRules rules) {
    }

    /** 부른 쪽이 문을 닫는다. 그런 서버가 없거나, 이 사람이 만나지 못하거나, 그 서버를 사람 자신의 것으로 부르지 않으면 비어 있다. */
    Optional<ServerGate> openGateTo(String sessionId, String person, String server) {
        requireParticipant(sessionId, person);
        AttachedServers one = serversMetBy(person, sessionId).calledAsPerson().only(server::equals);
        Optional<McpServer> found = (pcRoutes == null ? one.all() : one.inConversation()).stream().findFirst();
        if (found.isEmpty()) {
            return Optional.empty();
        }
        startRun(sessionId, person);
        return Optional.of(new ServerGate(found.get(),
                relay.reader(person, sessionId, one, ownTokens(person), pcRoute(sessionId, person)),
                toolRules.apply(person, universe(sessionId))));
    }

    /** 확인 카드가 기다리는 동안 둔 화면을 걷는다. */
    void dropScreen(String workflowId, String callId) {
        if (toolResults != null) {
            toolResults.drop(workflowId, callId);
        }
    }

    private AttachedServers serversMetBy(String person, String sessionId) {
        return settings.servers().only(toolRules.apply(person, universe(sessionId))::meets);
    }

    // 이름은 등록한 사람이 짓는 것이라 주소로 안다.
    private static boolean isQuringDoor(McpServer server) {
        String path = server.url().getPath();
        return path != null && path.replaceAll("/+$", "").endsWith(IssuerSettings.MCP_PATH);
    }

    // 길을 낼 앱이 없는 배포에서는 PC 를 거쳐야 닿는 서버가 붙지 않는다.
    private List<McpServer> attachedServers() {
        return pcRoutes == null ? settings.servers().all() : settings.servers().inConversation();
    }

    private PcRoute pcRoute(String sessionId, String person) {
        return pcRoutes == null ? null : pcRoutes.of(sessionId, person);
    }

    // 화면의 읽기는 그 사람이 직접 한 호출이다 — 붙은 서버마다 그 사람이 그 서버에 준 grant 로 부르고, 도구는 그것을 낸 서버로 간다.
    private Function<McpServer, Supplier<String>> ownTokens(String person) {
        return s -> mcpTokens.supplier(person, s.url());
    }

    /** 서버가 앱이 부른다고 밝힌 그 이름의 도구. 없으면 없는 도구다. */
    private static McpToolSpec appTool(ToolGate gate, String sessionId, String tool) {
        List<McpToolSpec> listed;
        try {
            listed = gate.listAllTools();
        } catch (ToolGate.ListUnavailable e) {
            log.warn("the data server's tools for session {} could not be listed: {}", sessionId, e.getMessage());
            throw new Rejected("data.unavailable", "the data server could not be reached");
        }
        return ScreenTools.find(listed, tool).orElseThrow(() -> new Rejected("data.notFound", "no such data read"));
    }

    private void requireVisible(String sessionId, String person, String workflowId) {
        if (workflowId != null && !store.workflowVisible(sessionId, workflowId, person)) {
            throw new Rejected("workflow.notFound", "no such workflow");
        }
    }

    // ===== 조회 목적 — 로그인이 든다(web_quvi 의 InquiryPurposeSession 과 같다) =====

    // 로그인이 드는 것은 서버가 확인한 고르기여야 한다(화면이 보낸 값을 들면 그 사람이 제 토큰에 아무 목적이나 싣는다). 그래서 어느 도구의
    // 결과가 그것인지는 이름이 아니라 서버가 도구에 밝힌 자리(McpToolSpec#role)로 안다 — MCP 표준에는 그 표시가 없어 서버의 이름 공간
    // 키다. 서버가 그 자리를 밝히지 않으면 아무 일도 하지 않는다.

    private static final String TIMING_AT_LOGIN = "AT_LOGIN";
    private static final String TIMING_AT_EACH_INQUIRY = "AT_EACH_INQUIRY";
    private static final String REASON_REQUIRED = "REQUIRED";

    /**
     * 고를 수 있는가 — 들고 있을 로그인 세션이 있어야 하고, 로그인 때 한 번 고르는 Universe 가 바꾸기를 막으면 quvi-data 가 아직 받는 목적을
     * 든 로그인은 다시 고르지 못한다(그 판정은 로그인을 아는 이쪽의 것이다 — quvi-data 는 로그인을 모른다).
     */
    private void mayChoose(ToolGate gate, String sessionId, String person, String loginSession, String workflowId) {
        if (purposes == null || loginSession == null) {
            throw new Rejected("inquiryPurpose.noLogin",
                    "an inquiry purpose is held by a browser sign-in; sign in on the screen to choose one");
        }
        InquiryPurposeHolds.Held previous = purposes.current(person).orElse(null);
        if (previous == null || previous.oneShot()) {
            return;
        }
        McpToolSpec policyTool = policyTool(gate, sessionId);
        if (policyTool == null) {
            return;
        }
        JsonNode policy = envelopeData(read(gate, sessionId, workflowId, policyTool.name(), Map.of()));
        // quvi-data 가 이미 거절할 목적이면 고르기를 막지 않는다 — 막으면 그 사람은 다시 로그인할 때까지 아무것도 묻지 못한다.
        if (TIMING_AT_LOGIN.equals(timingOf(policy)) && !policy.path("allowChange").asBoolean(false)
                && admissible(previous, policy)) {
            throw new Rejected("inquiryPurpose.alreadyChosen",
                    "the inquiry purpose cannot be changed during this sign-in; sign in again to change it");
        }
    }

    // 설정을 읽는 도구 — 서버가 그 자리를 밝힌 것. 없으면 null.
    private static McpToolSpec policyTool(ToolGate gate, String sessionId) {
        try {
            return gate.listAllTools().stream()
                    .filter(t -> McpToolSpec.ROLE_INQUIRY_PURPOSE_POLICY.equals(t.role())).findFirst().orElse(null);
        } catch (ToolGate.ListUnavailable e) {
            log.warn("the data server's tools for session {} could not be listed: {}", sessionId, e.getMessage());
            throw new Rejected("data.unavailable", "the data server could not be reached");
        }
    }

    /** 승인돼 quvi-data 가 확인한 고르기만 든다 — 화면이 보낸 값이 아니라 quvi-data 가 돌려준 고르기다. */
    private JsonNode held(String person, String loginSession, JsonNode chosen) {
        if (purposes == null || loginSession == null || !chosen.hasNonNull("code")
                || !chosen.hasNonNull("attributeName")) {
            return chosen;
        }
        InquiryPurposeHolds.Held held = new InquiryPurposeHolds.Held(loginSession, chosen.get("code").asText(),
                chosen.path("name").asText(null), chosen.hasNonNull("reason") ? chosen.get("reason").asText() : null,
                chosen.get("attributeName").asText(),
                chosen.hasNonNull("reasonAttributeName") ? chosen.get("reasonAttributeName").asText() : null,
                chosen.hasNonNull("chosenAt") ? chosen.get("chosenAt").asText() : null,
                TIMING_AT_EACH_INQUIRY.equals(chosen.path("timing").asText(null)));
        purposes.hold(person, held);
        return current(held);
    }

    /**
     * web_quvi 의 화면이 읽던 모양 — 설정에 이 로그인이 든 목적({@code current})을 더한다. 운영자가 그 사이 목록·이름·시점을 바꿔 quvi-data 가
     * 이제 받지 않을 목적은 버린다 — 화면이 "고른 것이 없다" 로 읽고 다시 묻게.
     */
    private JsonNode purposeView(String person, JsonNode policy) {
        boolean enabled = policy.path("enabled").asBoolean(false);
        String timing = timingOf(policy);
        ObjectNode out = json.createObjectNode();
        out.put("enabled", enabled);
        out.put("timing", timing);
        out.put("countOutputs", policy.path("countOutputs").asBoolean(false));
        // 바꾸기를 막는 설정은 로그인 때 한 번 고르는 시점에만 뜻이 있다.
        out.put("allowChange", !TIMING_AT_LOGIN.equals(timing) || policy.path("allowChange").asBoolean(false));
        out.set("options", policy.path("options").isArray() ? policy.get("options") : json.createArrayNode());
        InquiryPurposeHolds.Held held = purposes == null ? null : purposes.current(person).orElse(null);
        if (held != null && (!enabled || held.oneShot() != TIMING_AT_EACH_INQUIRY.equals(timing)
                || !admissible(held, policy))) {
            purposes.forget(person);
            held = null;
        }
        // 한 번짜리 목적은 다음 조회 하나를 실으려고 들고 있을 뿐이라 "고른 것" 으로 보이지 않는다.
        out.set("current", held != null && !held.oneShot() ? current(held) : json.nullNode());
        return out;
    }

    private JsonNode current(InquiryPurposeHolds.Held held) {
        ObjectNode out = json.createObjectNode();
        out.put("code", held.code());
        out.put("name", held.name());
        out.put("reason", held.reason());
        out.put("chosenAt", held.chosenAt());
        out.put("oneShot", held.oneShot());
        return out;
    }

    // 정책에 시점이 없으면 로그인 때다 — 기본값이 그것이다.
    private static String timingOf(JsonNode policy) {
        String timing = policy.path("timing").asText("");
        return timing.isBlank() ? TIMING_AT_LOGIN : timing;
    }

    // quvi-data 의 질문 입구가 지금 설정으로 받는 목적인가 — 같은 이름으로 실리고, 목록에 있고, 사유가 필수면 사유가 있다.
    private static boolean admissible(InquiryPurposeHolds.Held held, JsonNode policy) {
        if (!held.attributeName().equals(policy.path("attributeName").asText(null))) {
            return false;
        }
        for (JsonNode option : policy.path("options")) {
            if (held.code().equals(option.path("code").asText(null))) {
                return !REASON_REQUIRED.equals(option.path("reason").asText(null))
                        || held.reason() != null && !held.reason().isBlank();
            }
        }
        return false;
    }

    /**
     * 화면이 받는 파일 하나 — 서버가 앱이 부른다고, 아무것도 바꾸지 않는다고 밝힌 도구를 부른 사람으로 부르고, 그 결과의
     * {@code resource_link} 를 같은 사람의 토큰으로 같은 서버에서 읽는다({@link ToolGate#file}). 결과가 그 링크가 아닌 도구는 파일을
     * 내지 않는다. 파일은 이 면을 지나갈 뿐 어디에도 남지 않는다.
     *
     * @param showsSql 이 사람이 {@link SqlFloor} 를 넘는다 — 결과의 자리를 화면에 실린 목록과 같은 판정으로 센다
     */
    ScreenFile screenFile(String sessionId, String person, boolean showsSql, String workflowId, String tool,
                          JsonNode arguments) {
        ScreenTools.envelope(arguments);
        ToolGate gate = openGate(sessionId, person);
        ToolGate.FileRead read;
        try {
            McpToolSpec spec = appTool(gate, sessionId, tool);
            tool = spec.name();
            if (!spec.declaredReadOnly()) {
                throw new Rejected("data.notFound", "no such file");
            }
            Map<String, Object> args = ScreenTools.arguments(spec, arguments);
            args = resultArguments(sessionId, person, showsSql, workflowId, spec, args);
            read = gate.file(workflowId, spec, args);
        } finally {
            gate.close();
        }
        if (read instanceof ToolGate.FileRead.Done done) {
            McpCallResult.ResourceLink link = done.link();
            String name = done.file().fileName() != null ? done.file().fileName()
                    : link.name() != null && !link.name().isBlank() ? link.name() : "export";
            String mimeType = done.file().mimeType() != null ? done.file().mimeType() : link.mimeType();
            return new ScreenFile(done.file().bytes(), name, mimeType);
        }
        if (read instanceof ToolGate.FileRead.Refused refused) {
            throw new Rejected("data.refused", refused.text());
        }
        if (read instanceof ToolGate.FileRead.NotFound) {
            throw new Rejected("data.notFound", "the file the data server handed out could not be found");
        }
        ToolGate.FileRead.Unreachable unreachable = (ToolGate.FileRead.Unreachable) read;
        if (unreachable.toolAbsent()) {
            throw new Rejected("data.notFound", "this data server has no such tool");
        }
        log.warn("screen file {} of session {} could not be made: {}", tool, sessionId, unreachable.reason());
        throw new Rejected("data.unavailable", "the data server could not be reached");
    }

    /** 화면이 받는 파일 — 이름과 형식은 데이터 서버가 적은 그대로다(형식을 모르면 null). */
    record ScreenFile(byte[] bytes, String name, String mimeType) {
    }

    /**
     * 결과 하나를 가리키는 도구({@link ScreenTools#onResult})면 화면이 준 자리(그 Workflow 의 도구 호출과 표 자리)를 그 자리에 저장된
     * 서버의 좌표로 바꾼다 — 표를 다시 읽을 때({@link #tablePage})와 같은 판정이라, 부른 사람에게 그 표가 보이지 않으면 서버를 부르지
     * 않고 없는 표다(보이지 않는 Workflow 의 표도). 자리를 주지 않았으면 인자는 그대로이고, 준 Workflow 가 부른 사람에게 보여야 한다.
     */
    private Map<String, Object> resultArguments(String sessionId, String person, boolean showsSql, String workflowId,
                                                McpToolSpec spec, Map<String, Object> args) {
        if (!ScreenTools.onResult(spec) || !args.containsKey(ScreenTools.NODE)) {
            requireVisible(sessionId, person, workflowId);
            return args;
        }
        if (workflowId == null) {
            throw new Rejected("request.invalid", "workflowId is required to point at a result");
        }
        List<Entry.ResultTable> tables = Wire.shownTables(store.tablesOf(sessionId, workflowId,
                (String) args.get(ScreenTools.NODE), person)
                .orElseThrow(() -> new Rejected("table.notFound", "no such table")), showsSql);
        int n = ((Number) args.get(ScreenTools.TABLE)).intValue();
        if (n >= tables.size() || tables.get(n).failed()) {
            throw new Rejected("table.notFound", "no such table");
        }
        Entry.ResultTable table = tables.get(n);
        Map<String, Object> mapped = new LinkedHashMap<>();
        mapped.put(ScreenTools.WORKFLOW_ID, table.workflowId());
        mapped.put(ScreenTools.INDEX, table.index());
        args.forEach((name, value) -> {
            if (!ScreenTools.NODE.equals(name) && !ScreenTools.TABLE.equals(name)) {
                mapped.put(name, value);
            }
        });
        return mapped;
    }

    /**
     * 부른 사람이 화면에서 답한 물음을 그 호출에 실어 데이터 서버에 다시 보낸다. 물음을 받은 그 사람이, 그 대화에서, 같은 도구·인자로
     * 답할 때만 간다 — 다른 사람·다른 호출의 답은 물음이 없는 것과 같고(404), 지난 답은 만료다(409). 한 번만 쓰이는 것은 서버가
     * 정한다(받아들인 답이 그 물음을 소진한다) — quring 이 부르기 전에 물은 것이면 quring 이 정하고, 승인일 때만
     * 서버를 부른다. 아무것도 바꾸지 않는다고 밝힌 도구에는 물음이 없다.
     */
    SessionApi.ScreenResult screenAnswer(String sessionId, String person, boolean showsSql, String loginSession,
                                         String tool, SessionApi.ScreenAnswerRequest answer) {
        if (answer == null) {
            throw new Rejected("request.invalid", "an answer is required");
        }
        ScreenTools.envelope(answer.arguments());
        String action = answer.action();
        if (!McpAnswer.ACCEPT.equals(action) && !McpAnswer.DECLINE.equals(action) && !CANCEL.equals(action)) {
            throw new Rejected("request.invalid", "action is accept, decline or cancel");
        }
        if (answer.token() == null || answer.state() == null) {
            throw new Rejected("request.invalid", "token and state are required");
        }
        String workflowId = answer.workflowId() == null || answer.workflowId().isBlank() ? null : answer.workflowId();
        ToolGate gate = openGate(sessionId, person);
        try {
            McpToolSpec spec = appTool(gate, sessionId, tool);
            tool = spec.name();
            if (spec.declaredReadOnly()) {
                throw new Rejected("data.notFound", "no such data read");
            }
            Map<String, Object> given = ScreenTools.arguments(spec, answer.arguments());
            // 물음은 서버에 간 인자에 묶였다 — 같은 자리를 다시 좌표로 바꿔 그 인자로 연다.
            Map<String, Object> args = resultArguments(sessionId, person, showsSql, workflowId, spec, given);
            if (screenAsks == null) {
                throw new Rejected("confirmation.notFound", "no such question");
            }
            ScreenAsks.Opened opened = screenAsks.open(answer.token(), answer.state(), person, sessionId, workflowId,
                    tool, args);
            if (opened instanceof ScreenAsks.Opened.NotYours notYours) {
                // 남의 물음은 있다는 것도 알리지 않는다 — 결정 카드의 남의 결정과 같은 답이다.
                auditAsk(sessionId, workflowId, person, AuditEntry.Action.CONFIRMATION_DENIED, tool, notYours.id(),
                        "NOT_OWNER", notYours.callId());
                throw new Rejected("confirmation.notFound", "no such question");
            }
            if (opened instanceof ScreenAsks.Opened.Expired expired) {
                auditAsk(sessionId, workflowId, person, AuditEntry.Action.CONFIRMATION_DENIED, tool, expired.id(),
                        "EXPIRED", expired.callId());
                throw new Rejected("confirmation.expired", "the question expired before it was answered");
            }
            if (!(opened instanceof ScreenAsks.Opened.Valid valid)) {
                auditAsk(sessionId, workflowId, person, AuditEntry.Action.CONFIRMATION_DENIED, tool, null, "UNKNOWN",
                        null);
                throw new Rejected("confirmation.notFound", "no such question");
            }
            Map<String, Object> content = McpAnswer.ACCEPT.equals(action)
                    ? answerContent(answer.content(), valid.fields()) : Map.of();
            boolean approved = McpAnswer.ACCEPT.equals(action) && APPROVE.equals(content.get(CHOICE));
            boolean choosing = McpToolSpec.ROLE_INQUIRY_PURPOSE_CHOICE.equals(spec.role());
            if (choosing && approved) {
                // 든 로그인이 없으면 고른 줄만 남고 실리지 않는다 — 쓰기 전에 멈춘다.
                mayChoose(gate, sessionId, person, loginSession, workflowId);
            }
            if (valid.own() && !screenAsks.spend(valid, serverOf(gate, sessionId, person, tool))) {
                auditAsk(sessionId, workflowId, person, AuditEntry.Action.CONFIRMATION_DENIED, tool, valid.id(), "USED",
                        valid.callId());
                throw new Rejected("confirmation.notFound", "no such question");
            }
            // 거절의 줄은 어떻게 거절했는지를 단다 — 물음의 거절(decline)과 창을 닫은 것(cancel·decline action)은 다르다.
            auditAsk(sessionId, workflowId, person, approved ? AuditEntry.Action.CONFIRMATION_APPROVED
                    : AuditEntry.Action.CONFIRMATION_REJECTED, tool, valid.id(),
                    approved ? null : McpAnswer.ACCEPT.equals(action) ? "decline" : action, valid.callId());
            if (valid.own() && !approved) {
                return new SessionApi.ScreenResult(json.createObjectNode().put("message", "Nothing was written."), null);
            }
            if (valid.own()) {
                gate.decidedByPerson();
            }
            SessionApi.ScreenResult done = screenWrite(gate, sessionId, person, workflowId, tool, args, valid.own() ? null
                    : new McpAnswer(valid.inputKey(), answer.state(), action, content), valid.id(),
                    valid.callId());
            if (choosing && approved && done.result() != null && done.pending() == null) {
                return new SessionApi.ScreenResult(held(person, loginSession, done.result()), null);
            }
            return done;
        } finally {
            gate.close();
        }
    }

    private static final String CANCEL = "cancel";
    private static final String APPROVE = "approve";
    private static final String CHOICE = "choice";
    // quring 의 물음 — 화면이 서버의 물음과 같은 [승인]·[거절] 로 그린다.
    private static final Map<String, Object> OWN_QUESTION = Map.of("type", "object", "required", List.of(CHOICE),
            "properties", Map.of(CHOICE, Map.of("type", "string", "enum", List.of(APPROVE, "decline"))));
    private static final int MAX_ANSWER_CHARS = 2000;
    private static final String CURSOR = "cursor";

    // 답은 물음의 칸만 싣는다 — 글·참거짓·수 하나씩이고 글은 길이를 둔다. 이 면은 칸을 채우지 않는다(고른 것은 그 사람의 것이다).
    private static Map<String, Object> answerContent(JsonNode content, List<String> fields) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (content == null || content.isNull() || content.isMissingNode()) {
            return values;
        }
        if (!content.isObject()) {
            throw new Rejected("request.invalid", "content is an object of the question's fields");
        }
        for (Map.Entry<String, JsonNode> field : (Iterable<Map.Entry<String, JsonNode>>) content::fields) {
            JsonNode value = field.getValue();
            if (!fields.contains(field.getKey())) {
                throw new Rejected("request.invalid", "unknown field " + field.getKey());
            }
            if (value.isTextual() && value.asText().length() <= MAX_ANSWER_CHARS) {
                values.put(field.getKey(), value.asText());
            } else if (value.isBoolean()) {
                values.put(field.getKey(), value.booleanValue());
            } else if (value.isNumber()) {
                values.put(field.getKey(), value.numberValue());
            } else {
                throw new Rejected("request.invalid", field.getKey() + " is a string, a number or true or false");
            }
        }
        return values;
    }

    // 바꾸는 화면 도구 한 번 — 답이 없는 호출이면 서버가 묻고, 답을 실은 호출이면 그 답대로 끝난다(다시 물을 수도 있다).
    private SessionApi.ScreenResult screenWrite(ToolGate gate, String sessionId, String person, String workflowId,
                                                String tool, Map<String, Object> args, McpAnswer answer,
                                                String answeredId, String callId) {
        ToolGate.Read read = gate.screen(workflowId, tool, args, answer, callId);
        if (read instanceof ToolGate.Read.Asked asked) {
            return pending(sessionId, workflowId, person, tool,
                    mayAsk().issue(person, sessionId, workflowId, tool, args, asked.ask(), asked.callId()));
        }
        if (read instanceof ToolGate.Read.Refused refused) {
            throw new Rejected("data.refused", refused.text());
        }
        if (read instanceof ToolGate.Read.ActionRequired action) {
            throw new Rejected("data.refused", action.message());
        }
        if (read instanceof ToolGate.Read.Unreachable unreachable && unreachable.toolAbsent()) {
            throw new Rejected("data.notFound", "this data server has no such tool");
        }
        if (read instanceof ToolGate.Read.Unreachable unreachable) {
            log.warn("screen write {} of session {} could not be made{}: {}", tool, sessionId,
                    answeredId == null ? "" : " (answer " + answeredId + ")", unreachable.reason());
            throw new Rejected("data.unavailable", "the data server could not be reached");
        }
        String text = ((ToolGate.Read.Done) read).text();
        // 사람이 답한 뒤의 끝은 서버가 글 한 줄로 낼 수 있다 — JSON 이 아니라도 썼다거나 쓰지 않았다는 그 말을 그대로 건넨다.
        if (answeredId != null && !text.strip().startsWith("{")) {
            return new SessionApi.ScreenResult(json.createObjectNode().put("message", text), null);
        }
        return new SessionApi.ScreenResult(envelopeData(text), null);
    }

    void auditAsk(String sessionId, String workflowId, String actor, AuditEntry.Action action, String tool,
                          String askId, String code, String callId) {
        auditAsk(sessionId, workflowId, actor, action, tool, askId, code, callId, null);
    }

    /**
     * @param callId 묻는 호출의 id. 알 수 없으면 null
     * @param basis  null 이면 행위가 말하는 근거다
     */
    void auditAsk(String sessionId, String workflowId, String actor, AuditEntry.Action action, String tool,
                          String askId, String code, String callId, AuditEntry.Basis basis) {
        audit.record(new AuditEntry(Instant.now(), sessionId, workflowId, actor, action, tool, askId, code, null, null,
                null, null, callId).because(basis));
    }

    /**
     * 문장 하나를 부른 사람으로 돌리거나 이어 읽는다 — 서버가 앱이 부른다고 밝히고 SQL 문장을 받는다고 밝힌 인자
     * ({@code contentMediaType: application/sql})가 꼭 하나인 도구만이다. 문장은 그 인자로, 이어 읽기는 그 도구가 밝힌
     * {@code cursor} 로 간다. 서버가 물으면 확인을 물을 자리가 없어 거절로 끝난다.
     *
     * <p>SQL 하한선은 여기서 막지 않는다 — 하한선은 화면에 무엇이 보이는지를 가를 뿐, 같은 사실을 내는 면은 열려 있다(CW-A4).
     * 무엇이 돌고 어떤 행이 나오는지는 서버가 이 사람의 Tool Policy·Access Rule·Masking 으로 정한다.
     *
     * @param sql    돌릴 문장. {@code cursor} 와 꼭 하나만 준다
     * @param cursor 앞 쪽이 준 이어 읽기
     */
    SessionApi.SqlPage runSql(String sessionId, String person, String workflowId, String tool, String sql,
                              String cursor) {
        ToolGate gate = openGate(sessionId, person);
        JsonNode body;
        try {
            McpToolSpec spec = appTool(gate, sessionId, tool);
            tool = spec.name();
            if (spec.sqlArguments().size() != 1) {
                throw new Rejected("data.notFound", "no such data read");
            }
            ObjectNode given = json.createObjectNode();
            if (sql != null) {
                given.put(spec.sqlArguments().iterator().next(), sql);
            } else {
                given.put(CURSOR, cursor);
            }
            Map<String, Object> args = ScreenTools.arguments(spec, given);
            requireVisible(sessionId, person, workflowId);
            body = envelopeData(textOf(gate.inquire(workflowId, spec, args), sessionId, tool));
        } finally {
            gate.close();
        }
        // 돌기 전의 거절(문장 판정·Access Rule 이 닫은 열·묶음이 갈린 SQL)은 성공 봉투 안의 rejected 로 온다 — 아무것도 돌지 않았다.
        JsonNode rejected = body.path("rejected");
        if (rejected.isObject()) {
            throw new Rejected("data.refused", rejected.hasNonNull("message") ? rejected.get("message").asText()
                    : rejected.path("error").asText("the data server refused this SQL"));
        }
        if (body.path("confirmRequired").asBoolean(false)) {
            throw new Rejected("data.refused", body.hasNonNull("message") ? body.get("message").asText()
                    : "This SQL needs a confirmation, which the workspace cannot ask for. Nothing ran.");
        }
        if (!body.path("columns").isArray() || !body.path("rows").isArray()) {
            throw new Rejected("data.unavailable", "the data server answered with no rows");
        }
        List<SessionApi.SqlColumn> columns = new ArrayList<>();
        for (JsonNode c : body.path("columns")) {
            columns.add(c.isTextual() ? new SessionApi.SqlColumn(c.asText(), null)
                    : new SessionApi.SqlColumn(c.path("name").asText(""), c.hasNonNull("type") ? c.get("type").asText()
                            : null));
        }
        List<List<JsonNode>> rows = new ArrayList<>();
        for (JsonNode row : body.path("rows")) {
            List<JsonNode> cells = new ArrayList<>();
            row.forEach(cells::add);
            rows.add(cells);
        }
        List<SessionApi.ResolvedName> resolved = new ArrayList<>();
        for (JsonNode r : body.path("resolvedNames")) {
            resolved.add(new SessionApi.ResolvedName(r.hasNonNull("kind") ? r.get("kind").asText() : null,
                    r.hasNonNull("from") ? r.get("from").asText() : null, r.hasNonNull("to") ? r.get("to").asText() : null));
        }
        // notice 는 모델에게 하는 말이라 화면에 옮기지 않는다.
        return new SessionApi.SqlPage(columns, rows,
                body.path("offset").canConvertToLong() ? body.get("offset").asLong() : null,
                body.path("rowCount").canConvertToLong() ? body.get("rowCount").asLong() : null,
                body.hasNonNull("cursor") && !body.get("cursor").asText().isBlank() ? body.get("cursor").asText() : null,
                resolved.isEmpty() ? null : resolved);
    }

    // 읽기 하나 — 서버가 물으면 물을 자리가 없어 거절로 끝난다.
    private String read(ToolGate gate, String sessionId, String workflowId, String tool, Map<String, Object> args) {
        return textOf(gate.read(workflowId, tool, args), sessionId, tool);
    }

    private static String textOf(ToolGate.Read read, String sessionId, String tool) {
        // 조회 목적이 없어 받지 않은 것은 화면이 목적 창을 열 수 있게 따로 가른다 — 글은 서버의 거절 그대로다.
        if (read instanceof ToolGate.Read.Refused refused
                && ToolResponse.INQUIRY_PURPOSE_REQUIRED.equals(refused.errorCode())) {
            throw new Rejected("inquiryPurpose.required", refused.text());
        }
        if (read instanceof ToolGate.Read.Refused refused) {
            throw new Rejected("data.refused", refused.text());
        }
        if (read instanceof ToolGate.Read.ActionRequired action) {
            throw new Rejected("data.refused", action.message());
        }
        if (read instanceof ToolGate.Read.Unreachable unreachable && unreachable.toolAbsent()) {
            throw new Rejected("data.notFound", "this data server has no such tool");
        }
        if (read instanceof ToolGate.Read.Unreachable unreachable) {
            log.warn("workspace read {} of session {} could not be made: {}", tool, sessionId, unreachable.reason());
            throw new Rejected("data.unavailable", "the data server could not be reached");
        }
        return ((ToolGate.Read.Done) read).body();
    }

    // 도구의 답은 성공 봉투({"success":true,"data":…})이거나 그 안의 것 그대로다 — 어느 쪽이든 안의 것을 낸다.
    private JsonNode envelopeData(String text) {
        JsonNode body;
        try {
            body = json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new Rejected("data.unavailable", "the data server answered with no JSON");
        }
        if (body == null || !body.isObject()) {
            throw new Rejected("data.unavailable", "the data server answered with no JSON");
        }
        if (body.has("success") && !body.path("success").asBoolean(true)) {
            JsonNode error = body.path("error");
            throw new Rejected("data.refused", error.hasNonNull("message") ? error.get("message").asText() : text);
        }
        return body.path("success").asBoolean(false) && body.has("data") ? body.get("data") : body;
    }

    void interrupt(String sessionId, String person) {
        Optional<AgentInstance> there = turnRunning(sessionId) ? Optional.empty() : elsewhere(sessionId);
        if (there.isPresent()) {
            requireParticipant(sessionId, person);
            // 그 인스턴스에 닿지 못하고 그것이 곧 죽더라도 사람이 멈춘 턴이다 — 이어 열리지 않게 먼저 적는다.
            store.noteStopRequested(sessionId);
            place.interrupt(there.get(), sessionId, person);
            return;
        }
        interruptHere(sessionId, person);
    }

    /** 멈추라 한 것만 적는다 — 이미 턴을 돌리는 인스턴스에 넘겼는데 답을 받지 못한 멈추기다. 다시 넘기지 않는다. */
    void noteStop(String sessionId, String person) {
        requireParticipant(sessionId, person);
        store.noteStopRequested(sessionId);
    }

    void interruptHere(String sessionId, String person) {
        interruptHere(sessionId, person, StopCause.PERSON);
    }

    private void interruptHere(String sessionId, String person, StopCause cause) {
        requireParticipant(sessionId, person);
        OrchestratorSession orchestratorSession = live.get(sessionId);
        if (orchestratorSession != null) {
            try {
                store.noteStopRequested(sessionId);
            } catch (RuntimeException e) {
                log.warn("[session] {} 를 사람이 멈춘 것을 적지 못했다 — 멈추기는 한다: {}", sessionId, e.toString());
            }
            orchestratorSession.interrupt(cause);
        }
    }

    /**
     * 이 사람이 도는 턴에 보탰고 아직 받지 않은 말을 지금 받게 한다 — 도는 도구를 백그라운드로 옮길 수 있으면 같은 턴이 받고, 아니면 턴을 끊어
     * 다음 턴이 보낸 차례대로 받는다.
     *
     * @return 기다리는 말이 없었으면 false — 도는 답은 그대로다
     */
    boolean sendNow(String sessionId, String person) {
        requireParticipant(sessionId, person);
        Optional<AgentInstance> there = turnRunning(sessionId) ? Optional.empty() : elsewhere(sessionId);
        return there.isPresent() ? place.sendNow(there.get(), sessionId, person) : sendNowHere(sessionId, person);
    }

    boolean sendNowHere(String sessionId, String person) {
        requireParticipant(sessionId, person);
        OrchestratorSession orchestratorSession = live.get(sessionId);
        if (orchestratorSession == null || waitingWordsHere(sessionId, person).texts().isEmpty()) {
            return false;
        }
        boolean yielded = false;
        try {
            yielded = orchestratorSession.yieldToWords();
        } catch (RuntimeException e) {
            log.warn("[session] {} 의 도는 일을 백그라운드로 옮기지 못해 답을 끊는다: {}", sessionId, e.toString());
        }
        // 옮기려는 사이에 받았으면 그 말의 답을 끊지 않는다.
        if (!yielded && !waitingWordsHere(sessionId, person).texts().isEmpty()) {
            interruptHere(sessionId, person, StopCause.WORDS_SENT_NOW);
        }
        return true;
    }

    /** 도는 도구 호출 하나만 끊는다 — 턴은 이어진다. 그새 끝난 호출이면 아무 일도 없다. */
    void interruptTool(String sessionId, String person, String toolCallId) {
        requireParticipant(sessionId, person);
        OrchestratorSession orchestratorSession = live.get(sessionId);
        if (orchestratorSession == null) {
            return;
        }
        try {
            orchestratorSession.interruptTool(toolCallId);
        } catch (UnsupportedOperationException e) {
            throw new Rejected("toolStop.unsupported", "this orchestrator cannot stop one tool call; stop the whole answer");
        }
    }

    /** 물린 자리의 도는 턴이 멈추기를 기다리는 한도 — 고친 말이 죽어 가는 턴에 합류하지 않게 한다. */
    private static final long RETRACT_STOP_WAIT_MS = 10_000;

    /** 이 대화의 질문을 걷어낼 수 있는가 — 대화를 스스로 쥔 오케스트레이터의 것은 자르지 못한다. */
    boolean canRetract(String sessionId) {
        return adapterOf(sessionId).rebuildsHistory();
    }

    /**
     * 질문 고치기의 앞 절반 — 그 말부터 아래를 화면과 다음 턴의 맥락에서 같은 자리로 물린다. 고친 문장은 여기 실리지 않고
     * {@link #say} 로 새 턴이 된다. 물린 자리에 도는 턴이 있으면 멈추고, 멈출 때까지(한도 안에서) 기다린다.
     */
    SessionStore.Retraction retract(String sessionId, String person, String entryId) {
        requireConversation(sessionId, person);
        if (!adapterOf(sessionId).rebuildsHistory()) {
            throw new Rejected("retract.unsupported", "this orchestrator keeps the conversation itself; it cannot be cut");
        }
        SessionStore.Retraction done = store.retract(sessionId, person, entryId);
        switch (done.outcome()) {
            case NOT_FOUND -> throw new Rejected("entry.notFound", "no such message");
            case NOT_PERSON_MESSAGE -> throw new Rejected("request.invalid", "only a person's message can be edited");
            case OTHERS_WORDS -> throw new Rejected("auth.forbidden",
                    "editing it would take back another person's words or workflows");
            case RETRACTED -> {
            }
        }
        OrchestratorSession orchestratorSession = live.get(sessionId);
        Optional<String> running = orchestratorSession == null ? Optional.empty()
                : orchestratorSession.runningWorkflowId();
        if (running.isPresent() && done.workflowIds().contains(running.get())) {
            // 이 면에서는 도는 턴에 보낸 말이 그 턴에 합류한다 — 물린 턴이 멈추기 전에 고친 말이 오면 죽어 가는 턴에 실린다.
            orchestratorSession.interruptOnly();
            awaitStopped(orchestratorSession, running.get());
        }
        audit.record(new AuditEntry(Instant.now(), sessionId, done.workflowIds().isEmpty() ? null
                : done.workflowIds().get(0), person, AuditEntry.Action.MESSAGES_RETRACTED, null, null,
                Integer.toString(done.workflows()), null, null));
        return done;
    }

    /** 도는 턴이 아직 가져가지 않은 말이 있는가. */
    boolean hasUntakenWords(String sessionId) {
        OrchestratorSession orchestratorSession = live.get(sessionId);
        return orchestratorSession != null && !orchestratorSession.untakenWords().isEmpty();
    }

    /**
     * 이 사람이 도는 턴에 보탠 말 가운데 아직 받지 않은 것, 보낸 차례대로 — 앱이 지은 말은 뺀다. 턴이 다른 인스턴스에서 돌면 그쪽에
     * 묻고, 답이 없으면 빈 것이다.
     */
    WaitingWords waitingWords(String sessionId, String person) {
        Optional<AgentInstance> there = elsewhere(sessionId);
        if (there.isEmpty()) {
            return waitingWordsHere(sessionId, person);
        }
        try {
            return place.waiting(there.get(), sessionId, person);
        } catch (Rejected e) {
            return WaitingWords.NONE;
        }
    }

    /** {@link #waitingWords} 가운데 이 인스턴스가 돌리는 턴의 것. */
    WaitingWords waitingWordsHere(String sessionId, String person) {
        OrchestratorSession orchestratorSession = live.get(sessionId);
        if (orchestratorSession == null || orchestratorSession.runningInitiator().filter(person::equals).isEmpty()) {
            return WaitingWords.NONE;
        }
        List<String> texts = new ArrayList<>();
        List<String> spoken = new ArrayList<>();
        List<List<String>> attachments = new ArrayList<>();
        for (AttachedNote.Words words : orchestratorSession.untaken()) {
            String whole = words.text();
            if (SubSessionMessages.originOf(whole) != null) {
                continue;
            }
            Entry.UserMessage said = store.spokenWords(sessionId, whole);
            texts.add(said == null ? whole : said.text());
            attachments.add(words.attachments());
            if (said != null) {
                spoken.add(said.text());
            }
        }
        return new WaitingWords(texts, orchestratorSession.canWithdraw(), spoken, attachments);
    }

    // 화면은 보이스로 한 부탁의 글만 안다 — 거둘 것은 에이전트에게 간 글이다.
    private String sentAs(String sessionId, List<String> untaken, String text) {
        return untaken.contains(text) ? text : untaken.stream().filter(whole -> {
            Entry.UserMessage said = store.spokenWords(sessionId, whole);
            return said != null && said.text().equals(text);
        }).reduce((first, last) -> last).orElse(text);
    }

    /**
     * @param withdrawable 이 말들을 거둘 수 있는가 — 기다리는 말이 없으면 늘 false
     * @param spoken       {@code texts} 가운데 보이스로 한 부탁
     * @param attachments  {@code texts} 와 같은 차례로, 그 말과 함께 보낸 파일 이름. 첨부가 있는 말이 없으면 빈 목록
     */
    record WaitingWords(List<String> texts, boolean withdrawable, List<String> spoken, List<List<String>> attachments) {

        static final WaitingWords NONE = new WaitingWords(List.of(), false, List.of(), List.of());

        WaitingWords {
            texts = List.copyOf(texts);
            spoken = List.copyOf(spoken);
            attachments = attachments.stream().allMatch(List::isEmpty) ? List.of() : List.copyOf(attachments);
            withdrawable = withdrawable && !texts.isEmpty();
        }
    }

    /**
     * 이 사람이 도는 턴에 보탰고 아직 받지 않은 말을 거둔다 — {@link #waitingWords} 가 이 사람에게 말한 것만.
     *
     * @return 거뒀으면 true. 이미 받았거나 이 사람의 기다리는 말이 아니면 false
     */
    boolean withdraw(String sessionId, String person, String text) {
        requireParticipant(sessionId, person);
        if (text == null || text.isBlank()) {
            throw new Rejected("request.invalid", "text is required");
        }
        Optional<AgentInstance> there = turnRunning(sessionId) ? Optional.empty() : elsewhere(sessionId);
        return there.isPresent() ? place.withdraw(there.get(), sessionId, person, text)
                : withdrawHere(sessionId, person, text);
    }

    boolean withdrawHere(String sessionId, String person, String text) {
        requireParticipant(sessionId, person);
        OrchestratorSession orchestratorSession = live.get(sessionId);
        if (orchestratorSession == null || !waitingWordsHere(sessionId, person).texts().contains(text)) {
            return false;
        }
        try {
            return orchestratorSession.withdraw(sentAs(sessionId, orchestratorSession.untakenWords(), text));
        } catch (RuntimeException e) {
            log.warn("[session] {} 에 보탠 말을 거뒀는지 알 수 없다: {}", sessionId, e.toString());
            throw new Rejected("words.unsettled", "it is not known whether the words were withdrawn; look again");
        }
    }

    /**
     * 물린 턴의 끝이 저장소에 적힐 때까지(한도 안에서) 기다린다 — 오케스트레이터는 턴을 먼저 놓고 끝을 나중에 적어서, 그 사이의
     * {@link #sayAsAgent} 는 거절된다.
     *
     * @return 대화가 새 턴을 받을 수 있으면 true
     */
    boolean awaitIdle(String sessionId, String person) {
        long deadline = System.nanoTime() + RETRACT_STOP_WAIT_MS * 1_000_000L;
        while (find(sessionId, person).filter(s -> "idle".equals(s.state())).isEmpty()) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private static void awaitStopped(OrchestratorSession session, String workflowId) {
        long deadline = System.nanoTime() + RETRACT_STOP_WAIT_MS * 1_000_000L;
        while (session.runningWorkflowId().filter(workflowId::equals).isPresent() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * 대화를 지운다 — 지우지 않고 숨긴다. 부른 사람이 대화에서 나가고(그 사람의 목록·주소·새 말에서 없는 대화가 된다), 그가 마지막
     * 사람이었으면 대화가 누구에게도 숨는다. 줄·말·Node·작업 공간의 파일은 남는다. Tool Screen 이 그리도록 둔 그 사람의 결과만은 지운다.
     */
    void delete(String sessionId, String person) {
        SessionInfo session = requireConversation(sessionId, person);
        store.removePerson(sessionId, person);
        if (toolResults != null) {
            toolResults.forget(sessionId, person);
        }
        boolean hidden = afterLeaving(session);
        audit.record(new AuditEntry(Instant.now(), sessionId, null, person, AuditEntry.Action.SESSION_DELETED, null,
                null, hidden ? "HIDDEN" : "LEFT", null, null));
    }

    /**
     * 대화를 끝낸다 — 목록에서 빠지고 열린 세션과 컨테이너를 놓는다. 말·파일은 그대로이고 다음 말이 되돌린다.
     *
     * @return 턴이나 턴이 남긴 백그라운드 작업이 돌거나 이미 끝낸 대화라 아무것도 하지 않았으면 false
     */
    boolean finish(String sessionId, String person) {
        requireConversation(sessionId, person);
        // 세션을 닫으면 백그라운드 작업이 따라 끝난다 — 닫기 전에 본다.
        if (turnRunning(sessionId) || backgroundWorkRuns(sessionId) || executor.hasBackgroundWork(sessionId)
                || !store.finish(sessionId)) {
            return false;
        }
        OrchestratorSession opened = live.get(sessionId);
        // 끝냄을 적은 사이에 선 턴은 그대로 돈다 — 그 턴이 대화를 목록으로 되돌린다.
        if (opened == null || opened.runningWorkflowId().isEmpty()) {
            closeLive(sessionId);
            restSandbox(sessionId);
        }
        audit.record(new AuditEntry(Instant.now(), sessionId, null, person, AuditEntry.Action.SESSION_FINISHED, null,
                null, null, null, null));
        return true;
    }

    // 멈추지 못했으면 단계의 유휴 정리가 거둔다.
    private void restSandbox(String sessionId) {
        try {
            executor.endProcesses(sessionId);
        } catch (IOException | RuntimeException e) {
            log.warn("sandbox stop failed for {}: {}", sessionId, e.toString());
        }
    }

    /**
     * 사람이 나간 뒤 — 아무도 남지 않았으면 이 대화를 위해 쥔 것을 놓고 true. 숨은 대화는 새 턴을 받지 않으니 열린 세션과 단계의
     * 컨테이너는 쓰일 곳이 없다. 도는 턴은 멈추지 않는다(숨김은 그 사람의 화면의 일이다) — 그때는 열린 세션을 두고, 컨테이너는
     * 단계의 유휴 정리가 거둔다. 작업 공간의 파일은 지우지 않는다 — 마지막 활동에서 센 보관 기간이 거둔다.
     */
    boolean afterLeaving(SessionInfo session) {
        String sessionId = session.id();
        if (store.members(sessionId).stream().anyMatch(Member::isPerson)) {
            return false;
        }
        OrchestratorSession orchestratorSession = live.get(sessionId);
        if (orchestratorSession != null && orchestratorSession.runningWorkflowId().isPresent()) {
            return true;
        }
        if (orchestratorSession != null && live.remove(sessionId, orchestratorSession)) {
            openedOn.remove(sessionId);
            seenTurn.remove(sessionId);
            orchestratorSession.close();
        }
        // 못 놓아도 숨김은 끝난 것이다 — 단계의 정리가 다시 한다.
        try {
            undrawn.remove(sessionId);
            executor.discard(session.ownerId(), sessionId);
        } catch (RuntimeException e) {
            log.warn("sandbox discard failed for {}: {}", sessionId, e.toString());
        }
        return true;
    }

    // ===== 작업 공간의 파일 =====

    // 파일은 대화를 만든 사람만 올리고 읽는다. 다른 참가자의 턴은 데이터를 그 사람의 권한으로 읽으므로, 한 작업 공간을 함께 쓰면 한
    // 사람의 권한으로 읽은 것이 다른 사람에게 건너간다 — 참가자 사이의 작업 공간은 설계가 정할 때까지 열지 않는다(quvi#10568).
    private SessionInfo requireFileOwner(String sessionId, String person) {
        SessionInfo session = requireParticipant(sessionId, person);
        if (!hasWorkspace()) {
            throw new Rejected("files.unavailable", "this deployment has no workspace");
        }
        if (!person.equals(session.ownerId())) {
            throw new Rejected("auth.forbidden", "only the person who made the session uses its files");
        }
        return session;
    }

    List<SessionWorkspaceService.Entry> files(String sessionId, String person) throws IOException {
        requireFileOwner(sessionId, person);
        return files.list(person, sessionId);
    }

    /**
     * 사람이 올린 파일을 둔다. 본문은 받는 만큼 디스크로 가고, 다 받은 뒤 이 대화의 것이 된다.
     *
     * @param overwrite 같은 이름의 첨부가 있으면 그것을 바꾼다 — 바뀌는 파일은 개수·합계에 세지 않는다. 올린 문서에서 뽑아 낸 글의
     *                  이름이면 덮지 않고 여느 올리기처럼 비켜 둔다
     * @param declared  본문이 밝힌 길이, 모르면 음수 — 넘칠 것을 받기 전에 거른다
     * @throws IllegalArgumentException 첨부 상한(CW-I21)을 넘었거나 디스크에 자리가 없거나({@link NoRoomException}) 받지 않는 종류이거나
     *                                  쓸 수 없는 이름
     */
    List<SessionWorkspaceService.Entry> upload(String sessionId, String person, String name, boolean overwrite,
                                               InputStream body, long declared) throws IOException {
        requireFileOwner(sessionId, person);
        boolean images = adapterOf(sessionId).admitsImages(person,
                store.universe(sessionId).orElse(ChatSurfaceFloors.NO_UNIVERSE));
        String placed = SessionWorkspaceService.sanitizeName(name);
        // 저장될 이름으로 본다 — 준 이름으로 보면 "tool.exe " 가 막은 확장자를 지나 tool.exe 로 선다.
        attachmentLimits.check(without(attachments(sessionId, person), placed, overwrite), placed, Math.max(0, declared), images);
        files.requireRoom(Math.max(0, declared));
        Path received = files.receiveKeepingRoom(body, attachmentLimits.perFile(placed));
        try {
            // 받는 사이 다른 첨부가 올랐을 수 있어 다시 센다.
            List<SessionWorkspaceService.Entry> attached = attachments(sessionId, person);
            attachmentLimits.check(without(attached, placed, overwrite), placed, Files.size(received), images);
            if (overwrite && attached.stream().anyMatch(e -> e.name().equals(placed))) {
                if (WorkspaceFileKinds.kindOf(placed) != WorkspaceFileKinds.Kind.ARCHIVE) {
                    return List.of(files.replaceUpload(person, sessionId, placed, FileBody.of(received)));
                }
                // 열리지 않는 zip 이 앞의 것을 지우지 않게 먼저 본다.
                files.requireOpenableZip(placed, FileBody.of(received));
                removeUpload(sessionId, person, placed);
            }
            return files.put(person, sessionId, name, FileBody.of(received));
        } finally {
            Files.deleteIfExists(received);
        }
    }

    /**
     * 사람이 Canvas 에서 고친 파일을 둔다 — {@link SessionWorkspaceService#saveEdited}. 첨부가 아니라 결과 파일이라 첨부의 상한을 세지 않는다.
     */
    SessionWorkspaceService.Entry saveEdited(String sessionId, String person, String name, String version, InputStream body)
            throws IOException {
        requireFileOwner(sessionId, person);
        Path received = files.receiveKeepingRoom(body, files.maxFileBytes(name));
        try {
            return files.saveEdited(person, sessionId, name, version, FileBody.of(received));
        } finally {
            Files.deleteIfExists(received);
        }
    }

    private static List<SessionWorkspaceService.Entry> without(List<SessionWorkspaceService.Entry> attached, String placed,
                                                               boolean overwrite) {
        return overwrite ? attached.stream().filter(e -> !e.name().equals(placed)).toList() : attached;
    }

    int canvasMaxTabs() {
        return canvasMaxTabs;
    }

    void canvasMaxTabs(int canvasMaxTabs) {
        this.canvasMaxTabs = canvasMaxTabs;
    }

    AttachmentLimits attachmentLimits() {
        return attachmentLimits;
    }

    /** 지금 디스크에 더 둘 수 있는 가장 큰 파일. */
    long attachmentRoom() {
        return hasWorkspace() ? files.room() : Long.MAX_VALUE;
    }

    /** 모델에 보일 때 줄인 사본이 가는 그림인가 — 읽지 못하면 아니라고 본다. */
    boolean shownReduced(String sessionId, String person, String name) {
        return WorkspaceImages.mediaType(name) != null
                && files.resolve(person, sessionId, name).map(ReducedImage::needed).orElse(false);
    }

    void attachmentLimits(AttachmentLimits attachmentLimits) {
        this.attachmentLimits = attachmentLimits;
    }

    /**
     * 앱 목록에서 고른 가져오기 파일(QAP-C18)을 이 대화의 {@code outputs/} 에 둔다 — 첨부가 아니라서 첨부의 상한(CW-I21)을 세지도
     * 받지도 않고, 대화가 가진 첨부의 개수·합계에도 들지 않는다. 가져오기({@code ImportApp})가 읽는 만큼이 상한이다.
     *
     * @return 둔 파일 하나 — 이름은 {@code outputs/...}
     * @throws IllegalArgumentException {@code .json} 이 아니거나 가져오기가 읽는 상한을 넘음
     */
    List<SessionWorkspaceService.Entry> uploadAppFile(String sessionId, String person, String name, byte[] bytes)
            throws IOException {
        requireFileOwner(sessionId, person);
        if (appTransfers == null) {
            throw new Rejected("files.unavailable", "this deployment keeps no apps");
        }
        String file = name == null ? "" : name;
        if (!file.toLowerCase(Locale.ROOT).endsWith(".json")) {
            throw new IllegalArgumentException("Only a .json file is imported as an app: " + file);
        }
        if (bytes != null && bytes.length > appTransfers.maxFileBytes()) {
            throw new IllegalArgumentException("The file is over the size limit of an app file ("
                    + appTransfers.maxFileBytes() + " bytes): " + file);
        }
        return List.of(files.write(person, sessionId, file, bytes));
    }

    void appTransfers(AppTransfers appTransfers) {
        this.appTransfers = appTransfers;
    }

    /**
     * 올린 파일 하나를 이 대화에서 뺀다 — 화면의 칩(입력 칸의 것이든 말 아래의 것이든)을 내리는 일이다. 파일이 남으면 칩 없이 개수와 합계를 차지한다.
     *
     * @return 남은 파일
     * @throws IllegalArgumentException 올린 파일의 이름이 아니다
     */
    List<SessionWorkspaceService.Entry> removeUpload(String sessionId, String person, String name) throws IOException {
        requireFileOwner(sessionId, person);
        if (files.deleteUpload(person, sessionId, name)) {
            extracts.forgetGone(files, person, sessionId);
        }
        return files.list(person, sessionId);
    }

    Set<String> attachmentNames(String sessionId, String person) throws IOException {
        return attachments(sessionId, person).stream().map(SessionWorkspaceService.Entry::name)
                .collect(Collectors.toSet());
    }

    // 이 대화에 사람이 올린 파일 — agent 가 만든 것(outputs/)·둔 도구 결과(tool-results/)와 올린 문서·표에서 뽑아 낸 글, zip 에서
    // 풀린 파일은 첨부가 아니다. 올린 파일은 언제나 맨 위에 선다.
    private List<SessionWorkspaceService.Entry> attachments(String sessionId, String person) throws IOException {
        Set<String> made = extracts.made(files, person, sessionId);
        return files.list(person, sessionId).stream()
                .filter(e -> !e.name().contains("/") && !made.contains(e.name()))
                .toList();
    }

    Set<String> partlyUnpacked(String sessionId, String person) throws IOException {
        return files.partlyUnpacked(person, sessionId);
    }

    /** 사람에게 보일 실패 이유 — 작업 공간의 절대 경로는 가린다. */
    String fileFailure(Throwable e) {
        return files == null ? String.valueOf(e.getMessage()) : files.failureReason(e);
    }

    Optional<Path> file(String sessionId, String person, String name) {
        requireFileOwner(sessionId, person);
        return files.resolve(person, sessionId, name);
    }

    /**
     * Canvas 에 그릴 작업 공간의 페이지 — 진입 파일에 같은 폴더의 stylesheet·script·그림을 합친 문서. 진입 파일이 없으면 empty.
     *
     * @throws IllegalArgumentException .html 이 아니다
     */
    Optional<CanvasPages.Page> canvasPage(String sessionId, String person, String name) throws IOException {
        requireFileOwner(sessionId, person);
        return CanvasPages.merged(files, person, sessionId, name);
    }

    /** 첨부한 페이지를 한 장으로 — {@link CanvasPages#attached}. */
    Optional<CanvasPages.Page> attachedPage(String sessionId, String person, String name, String language) throws IOException {
        requireFileOwner(sessionId, person);
        return CanvasPages.attached(files, person, sessionId, name, language);
    }

    /**
     * Canvas 의 초안을 그 사람의 앱으로 저장한다 — 사람이 단추를 눌렀으므로 확인을 더 묻지 않고, 판정과 쓰기는 에이전트의
     * {@code SaveAsApp} 과 같은 {@link AppSaves} 를 지난다. 초안이 부르는 도구의 선언은 받지 않는다: 도구를 부르는 초안은 거절되고,
     * 대화에서 저장한다.
     *
     * @throws Rejected 대화의 주인이 아니거나, 저장소가 없거나, 저장이 거절됐을 때 — 코드는 {@code app.*}
     */
    SessionApi.CanvasApp saveCanvasAsApp(String sessionId, String person, SessionApi.CanvasAppInput body)
            throws IOException {
        requireFileOwner(sessionId, person);
        if (appSaves == null) {
            throw new Rejected("files.unavailable", "this deployment keeps no apps");
        }
        if (body == null || body.page() == null || body.id() == null || body.name() == null) {
            throw new Rejected("request.invalid", "page, id and name are required");
        }
        try {
            String entry = CanvasPages.entryOf(body.page());
            Map<String, byte[]> folder = CanvasPages.draftFiles(files, person, sessionId, entry);
            if (folder.isEmpty()) {
                throw new Rejected("file.notFound", "no such file");
            }
            AppSaves.Saved saved = appSaves.commit(appSaves.plan(person,
                    new AppSaves.Request(body.id(), body.name(), body.visibility(), body.sharedWith(),
                            body.sharedWithGroups(), null),
                    AppSaves.asBundle(entry.substring(entry.lastIndexOf('/') + 1), folder)));
            return new SessionApi.CanvasApp(saved.id(), saved.name(), saved.created(), saved.visibility(),
                    saved.address(), saved.shareRefused(),
                    saved.dataEndpoints().isEmpty() ? null : saved.dataEndpoints());
        } catch (AppSaves.Rejected e) {
            throw new Rejected(switch (e.kind()) {
                case INVALID -> "app.invalidValue";
                case CONFLICT -> "app.conflict";
                case FORBIDDEN -> "app.shareForbidden";
            }, e.getMessage());
        }
    }

    /**
     * Canvas 에 열린 초안의 페이지가 부른 읽기 하나 — 대화를 만든 사람의 토큰으로 부른다. 저장된 앱과 달리 초안의 도구는 아무도 허락한 적이
     * 없으므로, 묻지 않아도 되는 것만 부른다: 이 대화의 모델이 부를 수 있고(Group·대화가 끈 것과 먼저 묻게 한 것은 아니다), 서버가 읽기만
     * 한다고 그리고 바깥 세계에 닿지 않는다고 밝힌 도구, 또는 이 배포 자신의 읽기({@link DeploymentReads})다. 뒤의 것이 없으면 페이지가 웹 조회 도구의 인자에 데이터를 실어 내보낸다.
     *
     * <p>함정: 페이지가 쥔 것은 저장한 파일·ControlCanvas 로 모델에게 돌아간다. 그래서 화면에만 가는 {@code structuredContent}(글과 다른
     * 것)는 싣지 않는다 — 실으면 모델에게 가린 값이 페이지를 거쳐 간다.
     */
    AppsApi.AppToolCallResult callFromCanvas(String sessionId, String person, String tool, JsonNode arguments) {
        requireFileOwner(sessionId, person);
        if (tool == null || tool.isBlank() || (arguments != null && !arguments.isNull() && !arguments.isObject())) {
            throw new Rejected("request.invalid", "name is a tool and arguments is an object");
        }
        ToolRules rules = toolRules.apply(person, universe(sessionId)).choosing(sessionToolset.toolsOnly(sessionId));
        Map<String, Object> args = arguments == null || arguments.isNull() ? Map.of()
                : json.convertValue(arguments, new TypeReference<Map<String, Object>>() { });
        // 내장 도구는 같은 이름의 서버 도구보다 앞선다 — 대화에서와 같다.
        if (ownReads != null && ownReads.offers(tool) && !rules.turnsOff(tool) && !rules.asksFirst(tool)) {
            DeploymentReads.Answer own = ownReads.read(person, sessionId, null, tool, args);
            return canvasAnswer(own.data() == null ? "error" : "done", own.text(), own.data());
        }
        ToolGate gate = openGate(sessionId, person);
        try {
            List<McpToolSpec> open;
            try {
                open = gate.listAllTools().stream().filter(McpToolSpec::visibleToModel)
                        .filter(McpToolSpec::declaredReadOnly).filter(McpToolSpec::declaredClosedWorld)
                        .filter(t -> !rules.turnsOff(t.name()) && !rules.asksFirst(t.name())).toList();
            } catch (ToolGate.ListUnavailable e) {
                log.warn("the tools for a canvas page of session {} could not be listed: {}", sessionId, e.getMessage());
                throw new Rejected("data.unavailable", "the data server could not be reached");
            } catch (McpConsentRequired e) {
                return canvasAnswer("actionRequired", e.getMessage(), null);
            }
            // 저장한 앱은 서버가 붙인 이름으로 부른다 — 이름이 겹쳐 <서버>__<이름> 으로 선 도구도 하나뿐이면 그 이름으로 찾는다.
            List<McpToolSpec> named = open.stream().filter(t -> t.name().equals(tool)).toList();
            if (named.isEmpty()) {
                named = open.stream().filter(t -> tool.equals(gate.ownToolName(t.name()))).toList();
            }
            if (named.size() != 1) {
                return canvasAnswer("error", tool + " cannot be called from an unsaved page. It can call only a tool this"
                        + " conversation offers without asking and whose server declares readOnlyHint true and openWorldHint"
                        + " false. Any other tool works once the page is saved as an app.", null);
            }
            ToolGate.Read read = gate.read(null, named.get(0).name(), args);
            if (read instanceof ToolGate.Read.Done done) {
                return canvasAnswer("done", done.text(), saysTheSame(done) ? done.structured() : null);
            }
            if (read instanceof ToolGate.Read.Refused refused) {
                return canvasAnswer("error", refused.text(), null);
            }
            if (read instanceof ToolGate.Read.ActionRequired action) {
                return canvasAnswer("actionRequired", action.message(), null);
            }
            log.warn("a canvas page of session {} could not read: {}", sessionId, read);
            throw new Rejected("data.unavailable", "the data server could not be reached");
        } finally {
            gate.close();
        }
    }

    private static AppsApi.AppToolCallResult canvasAnswer(String status, String text, JsonNode structured) {
        return new AppsApi.AppToolCallResult(status, text, structured, null, null, null, null);
    }

    private boolean saysTheSame(ToolGate.Read.Done done) {
        try {
            return done.structured() != null && done.structured().equals(json.readTree(done.text()));
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    void ownReads(DeploymentReads ownReads) {
        this.ownReads = ownReads;
    }

    void appSaves(AppSaves appSaves) {
        this.appSaves = appSaves;
    }

    void toolScreens(ToolScreenStore screens, ToolResultStore results) {
        this.toolScreens = screens;
        this.toolResults = results;
    }

    /** Canvas 문서를 frame 에 맡길 수 있는 사람인지 — 페이지를 읽는 것과 같은 작업 공간 주인 규칙이다. */
    void requireCanvasOwner(String sessionId, String person) {
        requireFileOwner(sessionId, person);
    }

    /** 도구의 화면을 frame 에 맡길 수 있는 사람인지 — 그 화면을 읽는 것과 같은 참가자 규칙이다. */
    void requireScreenReader(String sessionId, String person) {
        requireParticipant(sessionId, person);
    }

    // ===== 참가자 =====

    /**
     * 참가자를 더한다. 임시 규칙 — 더하는 것은 그 대화를 만든 사람만이다.
     *
     * @return 더한 참가자
     */
    Member addMember(String sessionId, String person, SessionApi.MemberAddRequest body) {
        SessionInfo session = requireConversation(sessionId, person);
        if (!person.equals(session.ownerId())) {
            throw new Rejected("auth.forbidden", "only the person who made the session adds participants");
        }
        String kind = body.kind() == null ? Member.PERSON : body.kind();
        if (Member.PERSON.equals(kind)) {
            if (unreachable.test(person)) {
                throw new Rejected("auth.forbidden", "finding people is turned off for this account");
            }
            if (body.personId() == null || !runs.isUsable(body.personId()) || unreachable.test(body.personId())) {
                throw new Rejected("request.invalid", "personId is the user id of an active account");
            }
            return store.addPerson(sessionId, body.personId(), cleanName(body.name()));
        }
        if (!Member.AGENT.equals(kind)) {
            throw new Rejected("request.invalid", "kind is person or agent");
        }
        String name = cleanName(body.name());
        if (name == null) {
            throw new Rejected("request.invalid", "an agent needs a name");
        }
        try {
            return store.addAgent(sessionId, name);
        } catch (SessionStore.AgentLimitException e) {
            throw new Rejected("session.agentLimit", "a session has at most one agent");
        }
    }

    /** 참가자를 내보낸다. 임시 규칙 — 누구나 자기 자신은 나갈 수 있고, 다른 사람은 대화를 만든 사람만 내보낸다. */
    void removeMember(String sessionId, String person, String memberId) {
        SessionInfo session = requireConversation(sessionId, person);
        if (!person.equals(memberId) && !person.equals(session.ownerId())) {
            throw new Rejected("auth.forbidden", "only the person who made the session removes another person");
        }
        Optional<Member> member = store.members(sessionId).stream().filter(m -> m.id().equals(memberId))
                .findFirst();
        if (member.isEmpty()) {
            throw new Rejected("member.notFound", "no such participant");
        }
        if (!member.get().isPerson()) {
            throw new Rejected("request.invalid", "the agent does not leave a session");
        }
        if (!store.removePerson(sessionId, memberId, person)) {
            throw new Rejected("member.notFound", "no such participant");
        }
        afterLeaving(session);
    }

    private static String cleanName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String stripped = name.strip();
        if (stripped.length() > MAX_NAME) {
            throw new Rejected("request.invalid", "name is at most " + MAX_NAME + " characters");
        }
        return stripped;
    }

    // ===== 세션 =====

    // 사람의 방은 방의 길(RoomService)로만 말하고 바꾼다 — 1:1 은 나가지 않고 공지방은 Group 을 따르는 규칙이 거기 있다.
    private SessionInfo requireConversation(String sessionId, String person) {
        SessionInfo session = requireParticipant(sessionId, person);
        if (session.room()) {
            throw new Rejected("session.isRoom", "this is a room between people; use /api/rooms");
        }
        return session;
    }

    private SessionInfo requireParticipant(String sessionId, String person) {
        return store.find(sessionId, person)
                .orElseThrow(() -> new Rejected("session.notFound", "no such session"));
    }

    // 세션을 여는 것이 곧 대화 줄을 만드는 일이다 — 이미 있는 대화면 저장소가 기록을 되살려 준다. 세션의 기본 사람은 대화 소유자지만
    // 도구는 턴마다 그 턴을 일으킨 사람의 토큰으로 부른다.
    private OrchestratorSession open(String sessionId, String owner) {
        return openOn(adapterOf(sessionId), sessionId, owner, store.chosen(sessionId), false,
                store.universe(sessionId).orElse(null), sessionToolset.toolsOnly(sessionId));
    }

    // 도구는 턴마다 그 턴을 일으킨 사람의 grant 로 부른다 — grant 가 없으면 그 동의 안내가 그 턴의 답이다.
    private OrchestratorSession openOn(OrchestratorAdapter adapter, String sessionId, String owner, Chosen chosen,
                                       boolean storeChoice, Long universe, ToolChoice tools) {
        boolean oneHop = clientMarks.marked(sessionId);
        List<McpEntry> attached = Stream.concat(attachedServers().stream().filter(s -> !oneHop || !isQuringDoor(s)).map(s -> new McpEntry(s.name(), s.url(),
                mcpTokens.supplier(owner, s.url()), p -> mcpTokens.supplier(p, s.url()),
                s.viaPc() ? pcRoute(sessionId, owner) : null, s.listed())),
                // 모두의 서버 뒤에 선다 — 같은 자원 주소를 내밀어도 앞선 것이 그대로다.
                personalServers.of(owner).stream().filter(p -> !oneHop || !isQuringDoor(p.server()))
                        .map(p -> new McpEntry(p.server().name(), p.server().url(), p.token(), null, p.route(), null, owner))).toList();
        List<McpEntry> servers = attached;
        Optional<String> resume = Optional.empty();
        boolean moved = false;
        if (adapter.keepsOwnSessionId()) {
            // 컨테이너 안의 오케스트레이터는 붙은 서버를 직접 만나지 않는다 — 릴레이 하나를 만나고, 서버들은 릴레이 뒤의 게이트가 부른다(AGH-A6).
            if (orchestratorRelay == null) {
                throw new Rejected("orchestrator.notAvailable",
                        "the orchestrator needs the relay address, which this deployment has not set");
            }
            servers = List.of(new McpEntry("relay", orchestratorRelay, () -> null, null));
            // 오케스트레이터가 쥔 기록은 그 id 로만 이어진다 — 대화 줄이 없으면 만들고, 아직 id 를 모르는 줄은 새로 연다.
            String stored = store.open(sessionId, SessionStore.PENDING_PREFIX + UUID.randomUUID(), adapter.id(), owner)
                    .orchestratorSessionId();
            resume = stored.startsWith(SessionStore.PENDING_PREFIX) ? Optional.empty() : Optional.of(stored);
            // 쉬던 사이드카가 전에 돌리던 세션을 아직 쥐고 있을 수 있다 — 그 위에 대화를 넘기면 앞의 턴을 두 번 만난다.
            moved = stored.startsWith(SessionStore.MOVED_PREFIX);
        }
        // 읽지 못하면 던진다 — 맥락 없이 연 채로 이어지면 그 뒤로도 모른다.
        String handover = adapter.keepsOwnSessionId() && resume.isEmpty() ? handover(sessionId, owner) : null;
        NumberedReading reading = turnTakeover && "claude".equals(adapter.id()) ? store.nextReading(sessionId) : null;
        OrchestratorSession orchestratorSession = adapter.open(new OpenRequest(sessionId, resume,
                new TurnSetup(chosen.model(), chosen.effort(), tools), workspace(owner), servers,
                credentials.forAdapter(adapter.id()), executor.tier(), owner, universe, (p, zone) -> sessionToolset.offer(sessionId, p, zone))
                .reading(reading).newRecord(moved));
        if (adapter.keepsOwnSessionId()) {
            if (resume.isPresent() && orchestratorSession.recordMissing()) {
                log.warn("[session] {} 의 {} 기록 {} 이 없거나 잘렸다 — 새 기록으로 열고 지금까지의 대화를 넘긴다", sessionId, adapter.id(), resume.get());
                try {
                    handover = handover(sessionId, owner);
                } catch (RuntimeException e) {
                    orchestratorSession.close();
                    throw e;
                }
            }
            orchestratorSession = new OrchestratorBridge(orchestratorSession, store, sessionId, owner, relay,
                    gatesOf(sessionId, owner, universe, attached, tools), () -> executor.prepareOrchestrator(owner, sessionId),
                    () -> executor.syncOrchestrator(owner, sessionId), turnFiles(sessionId, owner),
                    builtinsOf(sessionId, owner, universe, tools), handover,
                    // 이어 물을 질문은 등록 모델이 짓는다 — Claude Code·Codex 의 모델 이름은 거기 없다.
                    followUps.of(owner, universe, "codex".equals(adapter.id()) || "claude".equals(adapter.id())
                            ? null : chosen.model()), adapter.id());
        }
        keepOwnSessionId(sessionId, adapter, orchestratorSession);
        if (adapter.keepsOwnSessionId()) {
            watchLimits(sessionId, orchestratorSession);
        }
        if (storeChoice) {
            store.choose(sessionId, chosen);
        }
        openedOn.put(sessionId, openedOn(sessionId, owner, chosen));
        return orchestratorSession;
    }

    // 읽지 못하면 결과 파일을 남기지 못할 뿐이다 — 턴은 간다.
    private OrchestratorBridge.TurnFiles turnFiles(String sessionId, String owner) {
        return new OrchestratorBridge.TurnFiles() {
            @Override
            public List<SessionWorkspaceService.Entry> now() {
                return listFiles(sessionId, owner);
            }

            @Override
            public List<SessionWorkspaceService.Entry> atStart() {
                if (hasWorkspace()) {
                    files.turnBegins(owner, sessionId);
                }
                return now();
            }

            @Override
            public void placeUploads() {
                executor.placeUploads(owner, sessionId);
            }

            @Override
            public List<WorkspaceExtracts.Unreadable> drawUploads() {
                SessionService.this.drawUploads(owner, sessionId);
                return undrawn.getOrDefault(sessionId, List.of());
            }

            @Override
            public void undrawnTold(List<WorkspaceExtracts.Unreadable> told) {
                undrawn.computeIfPresent(sessionId, (id, waiting) -> {
                    List<WorkspaceExtracts.Unreadable> left = waiting.stream().filter(file -> !told.contains(file)).toList();
                    return left.isEmpty() ? null : left;
                });
            }
        };
    }

    // 자체 루프의 대화에는 부르지 않는다 — 뽑지 못한 까닭은 한 번만 나오고, 거기서는 셸이 받아 알린다. 던지지 않는다.
    private void drawUploads(String owner, String sessionId) {
        if (!hasWorkspace()) {
            return;
        }
        try {
            List<WorkspaceExtracts.Unreadable> now = extracts.sync(files, owner, sessionId);
            if (!now.isEmpty()) {
                undrawn.merge(sessionId, now, (before, more) -> Stream.concat(before.stream(), more.stream()).toList());
            }
        } catch (IOException | RuntimeException e) {
            log.warn("[session] {} 의 올린 문서에서 글을 뽑지 못했다: {}", sessionId, e.toString());
        }
    }

    /** 도는 턴이 작업 공간에 들인 파일을 그 턴의 오케스트레이터가 지금 읽게 한다. 던지지 않는다. */
    void placeNow(String owner, String sessionId) {
        if (live.get(sessionId) instanceof OrchestratorBridge) {
            drawUploads(owner, sessionId);
        }
        executor.prepareOrchestrator(owner, sessionId);
    }

    private List<SessionWorkspaceService.Entry> listFiles(String sessionId, String owner) {
        if (!hasWorkspace()) {
            return List.of();
        }
        try {
            return files.list(owner, sessionId);
        } catch (IOException | RuntimeException e) {
            log.warn("[session] {} 의 파일 목록을 읽지 못했다: {}", sessionId, e.toString());
            return List.of();
        }
    }

    // 오케스트레이터의 기록은 이 대화의 모든 사람이 이어 쓴다 — 사람이 여럿이면 모두에게 보이는 것만 넘긴다.
    // 넘길 것이 없는 새 대화는 빈 글이다.
    private String handover(String sessionId, String owner) {
        long people = store.members(sessionId).stream().filter(Member::isPerson).count();
        return Objects.requireNonNullElse(ConversationHandover.of(store.conversationOf(sessionId, people > 1 ? null : owner)), "");
    }

    // 릴레이로 내는 quring 에만 있는 도구 — 그 턴의 사람의 것이다.
    private OrchestratorBridge.BuiltinsFactory builtinsOf(String sessionId, String owner, Long universe,
                                                             ToolChoice tools) {
        if (relayToolServices == null || instructions == null) {
            return OrchestratorBridge.BuiltinsFactory.NONE;
        }
        return (person, gate, control, appScreen) -> {
            ZoneId zone = zoneOf(person);
            Workspace workspace = workspace(owner);
            ToolRules rules = toolRules.apply(person, universe);
            return new RelayTools(relayToolServices, person, universe, zone, gate, control, workspace, sessionId,
                    rules.choosing(tools)::turnsOff, rules::turnsOff, sessionToolset.offer(sessionId, person, zone),
                    products -> instructions.build(person, universe, zone,
                            choices(person).get(UserSettingService.LANGUAGE), gate, control.get(), workspace, sessionId, products),
                    () -> executor.syncOrchestrator(owner, sessionId), () -> placeNow(owner, sessionId), appScreen);
        };
    }

    private ZoneId zoneOf(String person) {
        try {
            String chosen = choices(person).get(UserSettingService.TIME_ZONE);
            return chosen == null || chosen.isBlank() ? ZoneId.of("Asia/Seoul") : ZoneId.of(chosen);
        } catch (RuntimeException e) {
            return ZoneId.of("Asia/Seoul");
        }
    }

    // 턴마다 그 턴을 일으킨 사람의 토큰으로 서버들을 묶는 게이트 — 소유자의 토큰을 다른 사람의 턴에 돌려쓰지 않는다. 자체 루프와 같은 길이다.
    private Function<String, ToolGate> gatesOf(String sessionId, String owner, Long universe, List<McpEntry> attached,
                                               ToolChoice tools) {
        McpServerSet.LastLists lastLists = new McpServerSet.LastLists();
        return person -> {
            String who = person == null ? owner : person;
            ToolRules rules = toolRules.apply(who, universe).owning(attached, who);
            List<McpServerSet.Member> members = attached.stream().filter(server -> rules.meets(server.name()))
                    .map(server -> server.forPerson(person, owner))
                    .map(entry -> entry.member(HttpMcpClient.stateless(entry.name(), entry.listed(), entry.token(), entry.route())))
                    .toList();
            // 작업 공간은 대화를 연 사람의 것이다 — 다른 참가자의 턴은 파일을 들이지도 내보내지도 못한다(SBX-I16).
            Workspace workspace = workspace(owner);
            ToolFiles files = workspace.isAvailable() && who.equals(owner)
                    ? new OrchestratorToolFiles(new WorkspaceToolFiles(workspace.files(), owner, sessionId),
                            () -> executor.syncOrchestrator(owner, sessionId),
                            () -> executor.prepareOrchestrator(owner, sessionId)) : null;
            return relay.gate(who, sessionId, ReusedReads.of(members, lastLists, Clock.systemUTC()),
                    rules.choosing(tools), files);
        };
    }

    // 계정의 한도로 턴이 끝났다고 오케스트레이터가 말하면(rate·quota) 대화 줄에 그 때와 계정을 적는다 — 1분 뒤 이어 가는 쪽이 읽는다.
    // 열린 세션은 다음 턴 앞에서 닫아, 풀이 한도 난 계정을 두고 다른 계정으로 옮기며 기록을 따라 옮기게 한다.
    private void watchLimits(String sessionId, OrchestratorSession session) {
        session.events().subscribe(new Flow.Subscriber<OrchestratorEvent>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(OrchestratorEvent event) {
                if (event instanceof OrchestratorEvent.Limit limit
                        && (limit.kind() == LimitKind.RATE || limit.kind() == LimitKind.QUOTA)) {
                    String account = store.credentialAccount(sessionId).orElse(null);
                    if (account != null && limit.resetAt() != null) {
                        store.orchestratorOf(sessionId).ifPresent(stored -> credentials
                                .forAdapter(SessionCapabilities.wireAdapter(stored)).heldUntil(account, limit.resetAt()));
                    }
                    store.limitStopped(sessionId, account, Instant.now());
                    openedOn.remove(sessionId);
                    seenTurn.remove(sessionId);
                }
            }

            @Override
            public void onError(Throwable error) {
            }

            @Override
            public void onComplete() {
            }
        });
    }

    /**
     * 한도로 멈춘 대화에 앱이 정한 말을 소유자의 말로 보내 이어 간다 — 여러 사람의 대화에서도 {@code @이름} 없이 턴이 선다. 말하면 멈춤
     * 표시가 비워진다. 거절되면 표시가 그대로 남는다. 사람이 말한 것이 아니므로 이어 선 턴은 멈춘 턴을 연 쪽의 것이다.
     *
     * @return 그 사이 사람이 말해 이어 갈 것이 없으면 false
     * @throws Rejected 턴이 돈다({@code session.busy}). 그 밖은 {@link #say} 와 같다
     */
    boolean continueAfterLimit(SessionStore.LimitStop stop, String words) {
        String sessionId = stop.sessionId();
        String owner = stop.owner();
        SessionInfo session = requireConversation(sessionId, owner);
        if (!"idle".equals(withLiveState(session).state())) {
            throw new Rejected("session.busy", "a request is running in this conversation");
        }
        if (!store.clearLimitStop(sessionId)) {
            return false;
        }
        store.stampNextAsContinuing(sessionId, store.latestTurn(sessionId).orElse(null));
        try {
            Said said = startOrJoinSoon(session, owner, words, null);
            if (!"started".equals(said.mode())) {
                store.stampNextAsContinuing(sessionId, null);
            }
            return true;
        } catch (RuntimeException e) {
            store.stampNextAsContinuing(sessionId, null);
            store.limitStopped(sessionId, stop.account(), stop.at());
            throw e;
        }
    }

    /**
     * 서버가 다시 떠 끊긴 턴을 앱이 정한 말로 이어 간다 — 그 턴을 일으킨 사람의 턴이고, 여러 사람의 대화와 방에서도 {@code @이름} 없이
     * 선다. 이어 선 턴은 트리거와, 결과를 받을 기본 채팅을 이어받는다.
     *
     * @throws Rejected 그 사람이 더는 참가하지 않거나 턴이 돈다. 그 밖은 {@link #say} 와 같다
     */
    Said continueAfterRestart(SessionStore.CutOffTurn cut, String words) {
        String sessionId = cut.sessionId();
        SessionInfo session = requireParticipant(sessionId, cut.person());
        if (!"idle".equals(withLiveState(session).state())) {
            throw new Rejected("session.busy", "a request is running in this conversation");
        }
        store.clearLimitStop(sessionId);
        store.stampNextTurn(sessionId, cut.triggerId());
        store.stampNextStarter(sessionId, new SessionStore.TurnStarter(SubSessionStore.STARTED_BY_RESTART, cut.reportTo()));
        boolean started = false;
        try {
            Said said = startOrJoinSoon(session, cut.person(), words, null);
            started = "started".equals(said.mode());
            return said;
        } finally {
            if (!started) {
                store.stampNextTurn(sessionId, null);
                store.stampNextStarter(sessionId, null);
            }
        }
    }

    /** 그 사람의 화면 언어 — 고르지 않았거나 모르면 null. */
    String languageOf(String person) {
        return choices(person).get(UserSettingService.LANGUAGE);
    }

    /** 이 인스턴스가 연 세션 가운데 턴이 도는 것의 수. */
    int runningHere() {
        return opening.get() + (int) live.values().stream().filter(s -> s.runningWorkflowId().isPresent()).count();
    }

    /** 턴은 끝났지만 오케스트레이터 자신의 백그라운드 작업이 이 인스턴스의 세션에 남은 대화의 수 — 끝나면 여기서 스스로 턴을 연다. */
    int backgroundHere() {
        return (int) live.values().stream()
                .filter(s -> s.runningWorkflowId().isEmpty() && s.hasBackgroundWork()).count();
    }

    /**
     * 끊긴 것으로 적힌 턴을 여기서 멈춘다 — 이 프로세스가 한도 넘게 멎었다가(긴 GC·멎은 호스트·끊긴 DB) 돌아오면, 그 사이 다른 인스턴스가 그
     * 턴을 이어 열었을 수 있다.
     */
    void stopTurnsCutElsewhere() {
        live.forEach((sessionId, session) -> session.runningWorkflowId().filter(store::cutOff).ifPresent(workflowId -> {
            log.warn("[session] {} 의 턴 {} 이 다른 인스턴스에서 끊긴 것으로 적혔다 — 여기서 멈춘다", sessionId, workflowId);
            session.interruptOnly();
        }));
    }

    /** 이 인스턴스에서 도는 턴 가운데 {@code timeout} 넘게 말이 없는 것을 멈춘다. */
    void stopSilentTurns(Duration timeout) {
        live.values().forEach(session -> {
            if (session instanceof OrchestratorBridge bridge) {
                bridge.stopIfSilent(timeout);
            }
        });
    }

    private Optional<AgentInstance> elsewhere(String sessionId) {
        return place == null ? Optional.empty() : place.elsewhere(sessionId);
    }

    /** 어느 인스턴스에서든 이 대화의 턴이 도는가. */
    boolean turnRunningAnywhere(String sessionId) {
        return turnRunning(sessionId) || elsewhere(sessionId).isPresent();
    }

    /** 이 인스턴스가 연 세션에서 도는 턴. */
    Optional<String> runningTurn(String sessionId) {
        return Optional.ofNullable(live.get(sessionId)).flatMap(OrchestratorSession::runningWorkflowId);
    }

    /** 이 인스턴스가 연 세션에서 턴이 도는가. */
    boolean turnRunning(String sessionId) {
        OrchestratorSession orchestratorSession = live.get(sessionId);
        return orchestratorSession != null && orchestratorSession.runningWorkflowId().isPresent();
    }

    // 이어 열 id 가 있으면 대화 줄에 적는다. 새 기록의 id 는 오케스트레이터가 답한 뒤 다리(OrchestratorBridge)가 적는다 — 말이 오기 전에
    // 닫힌 세션(계정 이동·설정 변경·배포)은 기록을 남기지 않아, 그 id 로 열면 모든 턴이 실패한다.
    private void keepOwnSessionId(String sessionId, OrchestratorAdapter adapter, OrchestratorSession session) {
        String id = session.orchestratorSessionId();
        if (adapter.keepsOwnSessionId() && id != null && !id.isBlank()) {
            store.orchestratorSessionId(sessionId, id);
        }
    }

    // 작업 공간은 대화당 하나이고 대화를 만든 사람의 것이다 — 어댑터는 그 사람이 일으킨 턴에만 파일 도구를 낸다.
    private Workspace workspace(String owner) {
        return hasWorkspace() ? new Workspace(files, extracts, owner, executor) : Workspace.none();
    }

    // 열리지 않은 모델을 새로 고르지 못한다(PID-I31) — 이미 고른 것이 나중에 닫힌 것은 거절하지 않는다: 그 자리에 기본이 답하고,
    // 다시 열리면 돌아온다.
    private void refuseClosedModel(String person, Long universe, String model, String kept) {
        if (model != null && !model.equals(kept) && modelChoices.refuses(person, universe, model)) {
            throw new Rejected("model.notOffered", "that model is not open to you");
        }
    }

    // PID-I31 — 대화가 설 모델을 그 대화에 적용되는 Group 이 허락하지 않으면 대화를 열지 않고 그렇다고 말한다.
    private void refuseUnopenable(String person, Long universe, String model) {
        if (modelChoices.refusesConversation(person, universe, model)) {
            throw new Rejected("model.notOffered",
                    "the conversation's model is not allowed by your Groups in this Universe; choose another model");
        }
    }

    /**
     * 열린 대화가 고른 모델·effort 를 통째로 바꾼다 — 턴 사이에만, 대화를 만든 사람만. 세션을 닫아 다음 턴이 새 고름으로 다시 연다.
     * 백그라운드 작업이 돌면 닫지 않는다: 모델은 다음 턴에 열린 세션에 얹고, effort 는 작업이 끝난 뒤의 턴부터다.
     *
     * @param model  null 이면 고른 것이 없다 — 대화를 만든 사람의 기본이 답한다
     * @param effort null 이면 고른 것이 없다 — 모델의 것이다
     */
    void chooseModel(String sessionId, String person, String model, String effort) {
        requireOwnerBetweenTurns(sessionId, person);
        Long universe = store.universe(sessionId).orElse(null);
        String orchestrator = orchestrator(sessionId);
        Chosen chosen;
        if ("claude".equals(orchestrator) || "codex".equals(orchestrator)) {
            chosen = ownChoice(person, universe, orchestrator, model, effort, model(sessionId));
        } else {
            chosen = chosen(model, effort);
            refuseClosedModel(person, universe, chosen.model(), model(sessionId));
            refuseUnopenable(person, universe, chosen.model());
        }
        if (!store.choose(sessionId, chosen)) {
            throw new Rejected("workflow.running", "the workflow is still running; change the model when it ends");
        }
        closeUnlessWorking(sessionId);
    }

    private void requireOwnerBetweenTurns(String sessionId, String person) {
        requireOwner(sessionId, person);
        if (turnRunning(sessionId)) {
            throw new Rejected("workflow.running", "the workflow is still running; change the model when it ends");
        }
    }

    private void requireOwner(String sessionId, String person) {
        SessionInfo session = requireConversation(sessionId, person);
        if (!person.equals(session.ownerId())) {
            throw new Rejected("auth.forbidden", "only the person who made the session changes its model");
        }
    }

    /**
     * 도구가 대화의 모델·effort 를 바꾼다. 비운 칸(null)은 지금 값을 두고, {@code default} 는 고른 것을 지운다.
     *
     * @param own 도구를 부른 그 대화 — 턴이 도는 중이라 지금 세션은 두고 다음 턴부터 쓴다
     * @return 바뀐 뒤의 고름
     */
    Named setChoice(String sessionId, String person, String model, String effort, boolean own) {
        if (own) {
            requireOwner(sessionId, person);
        } else {
            requireOwnerBetweenTurns(sessionId, person);
        }
        Long universe = store.universe(sessionId).orElse(null);
        String orchestrator = orchestrator(sessionId);
        if (orchestrator == null) {
            orchestrator = "native";
        }
        Chosen now = store.chosen(sessionId);
        String nextModel = model == null ? now.model() : isDefault(model) ? null
                : namedModel(person, universe, orchestrator, model);
        String nextEffort = effort == null ? now.effort() : isDefault(effort) ? null : namedEffort(orchestrator, effort);
        if (model != null && "native".equals(orchestrator)) {
            refuseUnopenable(person, universe, nextModel);
        }
        Chosen next = new Chosen(nextModel, nextEffort);
        if (!(own ? store.chooseForNextTurn(sessionId, next) : store.choose(sessionId, next))) {
            throw new Rejected("workflow.running", "the workflow is still running; change the model when it ends");
        }
        if (!own) {
            closeUnlessWorking(sessionId);
        }
        return new Named(orchestrator, nextModel, nextEffort);
    }

    private static boolean isDefault(String value) {
        return "default".equalsIgnoreCase(value.strip());
    }

    /**
     * 열린 대화를 돌리는 것을 바꾼다 — 턴 사이에만, 대화를 만든 사람만. 다음 턴부터 고른 것이 지금까지의 대화를 이어 받아 답한다.
     *
     * @param orchestrator 계약의 이름(native|claude|codex). 지금 설 수 없는 것이면 거절한다
     */
    void chooseOrchestrator(String sessionId, String person, String orchestrator) {
        SessionInfo session = requireConversation(sessionId, person);
        if (!person.equals(session.ownerId())) {
            throw new Rejected("auth.forbidden", "only the person who made the session changes what runs it");
        }
        if (orchestrator == null || orchestrator.isBlank()) {
            throw new Rejected("request.invalid", "orchestrator is required");
        }
        OrchestratorAdapter picked = pick(null, orchestrator);
        if (store.orchestratorOf(sessionId).filter(picked.id()::equals).isPresent()) {
            return;
        }
        if (turnRunning(sessionId) || !store.moveOrchestrator(sessionId, picked.id())) {
            throw new Rejected("workflow.running", "the workflow is still running; change what runs it when it ends");
        }
        closeLive(sessionId);
    }

    private synchronized Object retried(String key) {
        return retries.get(key);
    }

    private synchronized void remember(String key, Object value) {
        retries.put(key, value);
    }

    List<SessionInfo> list(String person, String search, String cursor, int limit) {
        return store.list(person, search, cursor, limit).stream().map(this::withLiveState).toList();
    }

    /** 끝낸 대화까지 최근 것부터. */
    List<SessionInfo> listWithFinished(String person, String cursor, int limit) {
        return store.listWithFinished(person, cursor, limit).stream().map(this::withLiveState).toList();
    }

    /** 쪽 밖이라도 첫 쪽에 함께 실을 대화 — 그 사람이 고정했거나 상태가 idle 이 아닌 것. */
    List<SessionInfo> standing(String person) {
        List<String> working = live.keySet().stream().filter(this::ownBackgroundWork).toList();
        // background 는 저장소의 상태가 아니다 — 보이는 상태로 바꾼 뒤에 거른다.
        return shown(store.standing(person, working).stream().map(this::withLiveState).toList()).stream()
                .filter(s -> s.pinned() || !"idle".equals(s.state())).toList();
    }

    /** @param defaultChat 켜 둔 기본 채팅 — 거기에 선 카드는 거기의 까닭이다. 없으면 null */
    List<SessionStore.ToCheck> toCheck(String person, String defaultChat) {
        List<SessionStore.ToCheck> rows = store.toCheck(person, defaultChat);
        List<AskCards.Standing> asked = askedOf(person);
        if (asked.isEmpty()) {
            return rows;
        }
        Map<String, SessionStore.ToCheck> byId = new LinkedHashMap<>();
        rows.forEach(r -> byId.put(r.session().id(), r));
        for (AskCards.Standing one : asked) {
            HandedCard card = one.card();
            String standsIn = defaultChat == null ? card.sessionId() : defaultChat;
            SessionStore.ToCheck known = byId.get(standsIn);
            SessionInfo session = known != null ? known.session() : store.find(standsIn, person).orElse(null);
            if (session == null) {
                continue;
            }
            boolean later = known == null || known.why() != SessionStore.ToCheck.Why.WAITING || card.at() > known.at();
            byId.put(standsIn, new SessionStore.ToCheck(session, SessionStore.ToCheck.Why.WAITING,
                    known == null ? card.at() : Math.max(known.at(), card.at()),
                    defaultChat == null ? null : later ? card.sessionId() : known.from(), known != null && known.tagged()));
        }
        return byId.values().stream().sorted(Comparator.comparingLong(SessionStore.ToCheck::at).reversed()
                .thenComparing(r -> r.session().id())).toList();
    }

    /** @return 저장된 읽음 표시(epoch ms) */
    long markRead(String sessionId, String person, Long at) {
        requireConversation(sessionId, person);
        return store.markRead(sessionId, person, at)
                .orElseThrow(() -> new Rejected("session.notFound", "no such session"));
    }

    /** @return 지금 고정됐는가 */
    boolean pin(String sessionId, String person, boolean pinned) {
        requireConversation(sessionId, person);
        return store.pin(sessionId, person, pinned)
                .orElseThrow(() -> new Rejected("session.notFound", "no such session"));
    }
}
