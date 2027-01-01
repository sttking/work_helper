package com.daquv.quviagent.relay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpContext;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpKeyRequired;
import com.daquv.quviagent.mcp.SecretCardLink;
import com.daquv.quviagent.mcp.McpListFailure;
import com.daquv.quviagent.mcp.McpPcUnreached;
import com.daquv.quviagent.mcp.McpPrompt;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.support.PersonWait;
import com.daquv.quviagent.support.ThreadContextSnapshot;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;

/**
 * quvi-data 로 가는 모든 도구 호출이 지나는 문 — 자체 루프의 호출도, 릴레이 면으로 들어온 오케스트레이터의 호출도 이 클래스 하나를 지난다.
 * 여기서 쓰기 확인으로 멈추고, 감사를 남기고, 결과 크기를 자른다.
 *
 * <p>서버에 닿는 일 하나(도구 호출, Semantic Context 읽기)는 {@link McpCall} 하나다 — 그 일의 감사 줄이 호출 id 를, 결과 줄이 보낸
 * token 의 jti 를 들어 서버의 Audit Log 와 이어진다.
 *
 * <p>계약: 인스턴스는 한 사람의 한 대화다 — {@code upstream} 이 그 사람의 토큰을 들고 있다. {@link #call} 은 던지지 않고
 * 모델·오케스트레이터에게 줄 결과 글을 돌려준다. 이 클래스 밖에서 {@link McpClient#call} 을 부르지 않는다.
 *
 * <p>함정: 확인의 {@code summary} 는 서버의 선언({@link Elicitation#message()})에서만 만든다 — 내장 쓰기는 이 agent 의 선언
 * ({@link #confirmThenWrite}). 모델이 쓴 글을 거기 섞으면 승인자가 모델이 지어낸 설명에 속는다.
 */
@Slf4j
public final class ToolGate {

    // 이보다 긴 서버의 물음은 자르지 않고 묻지 않는다 — 다 본 줄 알고 누르게 된다.
    private static final int MAX_ASKED_CHARS = 100_000;
    private static final int MAX_SCREEN_BYTES = 1_000_000;
    private static final int MAX_NOTE_CHARS = 500;
    private static final int MAX_DECLINE_CHARS = 1000;
    private static final String NOT_DECIDED = "The time shown on the card passed and nobody had answered. The person did not reject it: "
            + "say that it closed because its time passed, and ask again only when they still want it. ";
    private static final String STOPPED = "This was stopped while the card waited for the person, and the card closed with it. "
            + "The person neither approved nor rejected it. ";
    private static final String APPROVE_CHOICE = "approve";
    private static final String CHOICE_FIELD = "choice";
    private static final String CONTEXT_TOOL = "context";
    private static final String SKILL_TOOL = "skill";
    private static final String DECODING_RULES_TOOL = "decoding-rules";
    private static final String SUBSCRIPTION_TOOL = "subscription";
    // 조회 목적을 받는 Universe 에서만 서버가 이 인자를 밝힌다 — 밝히지 않은 도구에는 아무것도 싣지 않는다.
    private static final String PURPOSE_ARGUMENT = "inquiryPurpose";

    private final McpClient upstream;
    private final String owner;
    private final String sessionId;
    private final ConfirmationBroker broker;
    private final AuditLog audit;
    // 도구 하나가 도는 동안의 근거 — 도구는 부른 스레드에서 돌고, 그 안에서 다른 도구를 부를 수 있다.
    private final ThreadLocal<Ground> ground = new ThreadLocal<>();
    private volatile boolean decidedByPerson;
    private final RelaySettings settings;
    private final Clock clock;
    private final String app;
    private volatile Set<String> offeredNames;
    private volatile Set<String> purposeTools = Set.of();
    private volatile PurposeCarrier purposes = PurposeCarrier.NONE;
    private volatile ToolRules rules = ToolRules.NONE;
    private volatile ToolFiles files;
    private volatile TurnTokens turnTokens;
    private volatile Duration callLimit = Duration.ZERO;
    private volatile ConsentNotices consentNotices;
    private volatile CardScreens cardScreens;
    private volatile PcFileReads pcFileReads = PcFileReads.NONE;
    private volatile OpenableAddresses openableAddresses = OpenableAddresses.NONE;
    private volatile Map<String, McpToolSpec> offeredSpecs = Map.of();

    ToolGate(McpClient upstream, String owner, String sessionId, ConfirmationBroker broker, AuditLog audit,
             RelaySettings settings, Clock clock) {
        this(upstream, owner, sessionId, broker, audit, settings, clock, null);
    }

    /** @param app 이 문을 지나는 호출을 낸 앱 — 감사 줄마다 남는다. 대화의 문이면 null */
    ToolGate(McpClient upstream, String owner, String sessionId, ConfirmationBroker broker, AuditLog audit,
             RelaySettings settings, Clock clock, String app) {
        this.upstream = upstream;
        this.owner = owner;
        this.sessionId = sessionId;
        this.broker = broker;
        this.audit = audit;
        this.settings = settings;
        this.clock = clock;
        this.app = app;
    }

    /** 서버가 조회 목적을 인자로 받겠다고 밝힌 도구의 호출에, 이 문의 사람이 화면에서 고른 목적을 싣게 한다. */
    void purposes(PurposeCarrier purposes) {
        this.purposes = purposes == null ? PurposeCarrier.NONE : purposes;
    }

    /** 이 문의 도구 호출에 그 턴을 알리는 값을 싣게 한다 — 주지 않으면 싣지 않는다. */
    void turnTokens(TurnTokens turnTokens) {
        this.turnTokens = turnTokens;
    }

    /** 이 문이 서버에 보낸 요청 하나의 답을 기다리는 한도 — 0 이면 없다. 사람이 이 문의 카드에 답하는 동안은 요청이 없어 세지 않는다. */
    void callLimit(Duration callLimit) {
        this.callLimit = callLimit;
    }

    void consentNotices(ConsentNotices consentNotices) {
        this.consentNotices = consentNotices;
    }

    /** 서버가 물음과 함께 낸 화면을 카드에 세운다 — 주지 않으면 글만 선다. */
    void cardScreens(CardScreens cardScreens) {
        this.cardScreens = cardScreens;
    }

    /** PC 파일을 읽은 대화에서는 바깥으로 보낼 수 있는 도구를 사람에게 먼저 묻게 한다 — 주지 않으면 아무 대화도 읽지 않은 것으로 본다. */
    void pcFileReads(PcFileReads pcFileReads) {
        this.pcFileReads = pcFileReads == null ? PcFileReads.NONE : pcFileReads;
    }

    /** PC 파일을 읽은 대화가 묻지 않고 여는 주소 — 주지 않으면 그런 주소는 없다. */
    void openableAddresses(OpenableAddresses openableAddresses) {
        this.openableAddresses = openableAddresses == null ? OpenableAddresses.NONE : openableAddresses;
    }

    // 서버에 닿는 일 하나 — 그 서버가 이 턴으로 PC call 을 만들 수 있으면 턴 값이 같이 간다.
    private McpCall openCall() {
        return openCall(null);
    }

    // 사람의 확인을 기다린 호출의 답은 다른 요청에서 온다 — 처음 보낸 호출의 id 로 다시 열어야 두 기록이 한 호출로 이어진다.
    private McpCall openCall(String id) {
        TurnTokens tokens = turnTokens;
        Duration limit = callLimit;
        return tokens == null ? McpCall.open(id, null, new McpCall.Limits(limit, Duration.ZERO))
                : McpCall.open(id, audience -> tokens.mint(owner, sessionId, audience, limit),
                        new McpCall.Limits(limit, tokens.waits()));
    }

    /** 이 문을 지나는 모델의 호출에 Group 이 건 것 — 끈 도구는 내놓지 않고, 묻는 도구는 부를 때마다 사람에게 먼저 묻는다. */
    void rules(ToolRules rules) {
        this.rules = rules == null ? ToolRules.NONE : rules;
        this.offeredNames = null;
    }

    /**
     * 이 턴의 작업 공간 — 도구가 내준 파일이 들어오고, 도구 인자의 {@value FileArguments#PREFIX}참조가 가리키는 자리다. 작업 공간 주인의
     * 턴에만 준다. 주지 않으면 파일은 들이지 않고 참조는 거절한다.
     */
    void files(ToolFiles files) {
        this.files = files;
        this.offeredNames = null;
    }

    /**
     * 모델과 오케스트레이터가 쓸 수 있게 서버가 지금 내놓는 도구. 화면만 쓰는 도구({@link McpToolSpec#visibleToModel})와 Group 이 끈
     * 도구는 여기서 빠진다 — 화면은 {@link #read} 로 이름을 불러 쓴다.
     */
    public List<McpToolSpec> listTools() {
        ToolFiles held = files;
        List<McpToolSpec> offered = upstream.listTools().stream().filter(McpToolSpec::visibleToModel)
                .filter(t -> !rules.turnsOff(t.name())).map(t -> held == null ? t : withFileHint(t)).toList();
        offeredNames = offered.stream().map(McpToolSpec::name).collect(Collectors.toUnmodifiableSet());
        offeredSpecs = offered.stream().collect(Collectors.toUnmodifiableMap(McpToolSpec::name, t -> t, (a, b) -> a));
        purposeTools = offered.stream().filter(t -> t.takes(PURPOSE_ARGUMENT)).map(McpToolSpec::name)
                .collect(Collectors.toUnmodifiableSet());
        return offered;
    }

    private static McpToolSpec withFileHint(McpToolSpec t) {
        Map<String, Object> described = FileArguments.describe(t.inputSchema());
        return described == t.inputSchema() ? t : new McpToolSpec(t.name(), t.description(), described, t.visibility(),
                t.readOnly(), t.outputSchema(), t.uiResourceUri(), t.role(), t.openWorld(), t.underServerName(), t.asksPerson(),
                t.preview());
    }

    /** 마지막 {@link #listTools} 의 도구 이름 → 그 도구를 낸 서버의 이름({@link McpClient#toolServers}). */
    public Map<String, String> toolServers() {
        return upstream.toolServers();
    }

    /** 붙은 서버들의 이름({@link McpClient#attachedServers}). */
    public List<String> attachedServers() {
        return upstream.attachedServers();
    }

    /** 이 문의 사람이 그 이름으로 등록된 서버를 만나는가({@link ToolRules#meets}). */
    public boolean meets(String server) {
        return rules.meets(server);
    }

    /** 이 문의 사람에게 적용되는 Group 이 그 도구를 껐는가 — 서버를 지나지 않는 내장 도구도 이것으로 잰다({@link ToolRules#turnsOff}). */
    public boolean turnsOff(String tool) {
        return rules.turnsOff(tool);
    }

    /** 이 문의 사람에게 적용되는 Group 이 그 도구를 부를 때마다 먼저 묻게 했는가({@link ToolRules#asksFirst}). */
    public boolean asksFirst(String tool) {
        return rules.asksFirst(tool);
    }

    /**
     * 이 문의 사람이 자기 것으로 등록한 서버의 도구인가. 내장 도구가 {@link #read} 로 대신 부를 도구를 모양으로 고를 때는 이것을 뺀다 —
     * 그 길에는 쓰기 전에 사람에게 물을 자리가 없다.
     */
    public boolean ofOwnServer(String tool) {
        return rules.asksWrites(tool);
    }

    /** 모델이 보는 도구 이름 → 서버가 스스로 붙인 이름({@link McpClient#ownToolName}). */
    public String ownToolName(String tool) {
        return upstream.ownToolName(tool);
    }

    /** 마지막 {@link #listTools} 에서 목록을 내지 못하고 빠진 서버({@link McpClient#listFailures}). */
    public List<McpListFailure> listFailures() {
        return upstream.listFailures();
    }

    /** 마지막 {@link #listTools} 에서 그 사람의 동의가 없어 빠진 서버 — 동의한 서버가 하나라도 있을 때만 생긴다({@link McpClient#consentPending}). */
    public List<McpConsentRequired> consentPending() {
        return upstream.consentPending();
    }

    /** {@link #consentPending} 가운데 지금 사람에게 알릴 것 — 부르면 알린 것이 된다({@link ConsentNotices}). */
    public List<McpConsentRequired> consentToTell() {
        ConsentNotices held = consentNotices;
        return held == null ? consentPending() : held.due(owner, consentPending());
    }

    /** 마지막 {@link #listTools} 에서 PC 를 거쳐 닿지 못해 빠진 서버({@link McpClient#pcUnreached}). */
    public List<McpPcUnreached> pcUnreached() {
        return upstream.pcUnreached();
    }

    /** 이 문이 도는 대화. 대화 밖이면 null. */
    public String sessionId() {
        return sessionId;
    }

    /**
     * 모델이 부를 수 있는 이름인가 — 마지막으로 낸 {@link #listTools} 의 이름이다(낸 적이 없으면 지금 한 번 읽는다). 모델이 지어낸
     * 이름과 화면만 쓰는 도구는 서버에 닿지 않는다.
     */
    public boolean offers(String tool) {
        Set<String> names = offeredNames;
        if (names == null) {
            try {
                listTools();
            } catch (McpConsentRequired e) {
                throw e;
            } catch (McpClientException e) {
                throw new ListUnavailable(e);
            }
            names = offeredNames;
        }
        return names.contains(tool);
    }

    /** 서버의 도구 목록을 읽지 못해 이름을 판정할 수 없다 — 부르는 쪽은 그 호출을 믿고 보내지 않는다. */
    public static final class ListUnavailable extends RuntimeException {

        private final String rejection;

        ListUnavailable(McpClientException cause) {
            super(cause.getMessage(), cause);
            this.rejection = cause.rejection();
        }

        /** 서버가 목록 요청을 거절했을 때 낸 글(없으면 빈 글). 그런 답이 아니면 null. */
        public String rejection() {
            return rejection;
        }
    }

    /** 서버가 내놓은 prompt — 던지지 않는다. 읽지 못하면 빈 목록이다. */
    public List<McpPrompt> listPrompts() {
        try {
            return upstream.listPrompts();
        } catch (RuntimeException e) {
            log.warn("prompts/list 를 읽지 못했다: {}", e.toString());
            return List.of();
        }
    }

    /**
     * 서버가 표준 자리로 내놓은 Semantic Context({@code instructions}·Skill 목록). 도구 호출과 같은 신원·같은 감사를 지난다.
     * 읽지 못하거나 광고가 없으면 빈 것이다 — 던지는 것은 그 사람의 동의가 없을 때({@link McpConsentRequired})뿐이다.
     */
    public McpContext readContext(GateWorkflow workflow) {
        try (McpCall call = openCall()) {
            audit(call, workflow.workflowId(), AuditEntry.Action.CONTEXT_READ, CONTEXT_TOOL, null, null, null, null);
            McpContext context = upstream.readContext();
            audit(call, workflow.workflowId(), AuditEntry.Action.CONTEXT_READ, CONTEXT_TOOL, null,
                    context.isEmpty() ? "EMPTY" : "OK", null, context.instructions().length());
            return context;
        }
    }

    /**
     * Skill 하나의 본문. 서버가 등록 쪽에서 크기를 한정하므로({@code instructions} 와 같은 이유) 여기서 자르지 않는다.
     *
     * @return 본문. 실패는 {@link ToolResponse#error} 봉투
     */
    public String readSkill(GateWorkflow workflow, String uri) {
        try (McpCall call = openCall()) {
            audit(call, workflow.workflowId(), AuditEntry.Action.CONTEXT_READ, SKILL_TOOL, null, null, null, null);
            try {
                String body = upstream.readSkill(uri);
                audit(call, workflow.workflowId(), AuditEntry.Action.CONTEXT_READ, SKILL_TOOL, null, "OK", null,
                        body.length());
                return body;
            } catch (McpClientException e) {
                String code = e instanceof McpConsentRequired ? ToolResponse.USER_ACTION_REQUIRED
                        : ToolResponse.MCP_UNAVAILABLE;
                audit(call, workflow.workflowId(), AuditEntry.Action.CONTEXT_READ, SKILL_TOOL, null, code, null, null);
                return ToolResponse.error(code, e.getMessage());
            }
        }
    }

    /**
     * 데이터 서버가 건넨 Decoding Rule — Semantic Context 읽기와 같은 신원·같은 감사를 지난다.
     *
     * @throws McpClientException 읽지 못했을 때
     */
    public byte[] readDecodingRules(McpContext.DecodingRulesLink link) {
        try (McpCall call = openCall()) {
            return audited(call, DECODING_RULES_TOOL, () -> upstream.readResource(link.server(), link.uri()),
                    r -> r.bytes().length).bytes();
        }
    }

    /**
     * 서버가 붙인 도구 이름 → 이 턴의 도구 가운데 그 서버의 그 도구. 없으면 null.
     *
     * @param offered 이 턴에 모델이 보는 도구 이름
     */
    public String offeredNameOf(String server, String own, Collection<String> offered) {
        Map<String, String> servers = upstream.toolServers();
        return offered.stream().filter(name -> server == null || server.equals(servers.get(name)))
                .filter(name -> own.equals(upstream.ownToolName(name))).findFirst().orElse(null);
    }

    /** 세션이 끝났다 — upstream 이 연 session 을 놓는다. */
    public void close() {
        upstream.close();
    }

    /**
     * 도구 하나를 부른다. 서버가 사람의 확인을 요구하면 확인을 대화 스트림에 올리고 결정이 올 때까지 멈춘다.
     *
     * @return 모델에게 줄 결과 글. 실패는 {@link ToolResponse#error} 봉투
     */
    public String call(GateWorkflow workflow, String toolCallId, String tool, Map<String, Object> arguments) {
        return callStructured(workflow, toolCallId, tool, arguments).text();
    }

    /**
     * {@link #call} 과 같은 길 — 결과 글과 함께 서버가 낸 {@code structuredContent} 를 준다. 글만 모델에게 가고 상한에서 잘린다.
     *
     * @param structured 서버가 낸 {@code structuredContent}. 실패했거나 서버가 내지 않았으면 null
     * @param images     결과의 그림 중 모델이 받을 수 있는 것({@link ResultImages}). 이 사람·이 모델에게 보여도 되는지는 부르는 쪽이 정한다
     * @param served     서버가 낸 끝 그대로 — 자르지 않았고, 사람의 확인을 거친 호출에도 있다. 실패했으면 null
     */
    public record Called(String text, JsonNode structured, List<McpCallResult.Image> images,
                         McpCallResult.Done served) {

        public Called(String text, JsonNode structured, List<McpCallResult.Image> images) {
            this(text, structured, images, null);
        }

        public Called(String text, JsonNode structured) {
            this(text, structured, List.of());
        }
    }

    public Called callStructured(GateWorkflow workflow, String toolCallId, String tool, Map<String, Object> arguments) {
        Map<String, Object> args = withPurpose(tool, arguments == null ? Map.of() : arguments);
        // 감사의 크기는 모델이 쓴 인자의 것이다 — 참조를 내용으로 바꾸기 전에 잰다.
        int argBytes = jsonBytes(args);
        List<McpCallResult.Done> served = new ArrayList<>();
        // 확인 뒤 다시 보낸 호출과 거절 알림도 이 호출이다 — 서버의 줄이 같은 요청 ID 로 모인다.
        try (McpCall call = openCall()) {
            call.ofTurn(workflow.workflowId());
            audit(call, workflow.workflowId(), AuditEntry.Action.TOOL_CALL, tool, null, null, argBytes, null);
            Ground outer = ground.get();
            Ground mine = new Ground();
            ground.set(mine);
            Called result;
            try {
                result = ranWith(workflow, toolCallId, tool, args, served);
            } finally {
                restore(outer);
            }
            String code = ToolResponse.isError(result.text()) ? ToolResponse.codeOf(result.text()) : "OK";
            String capped = cap(result.text());
            audit.record(mine.on(line(call, workflow.workflowId(), AuditEntry.Action.TOOL_RESULT, tool, null, code, null, capped.length())));
            String landed = land(workflow, served.stream().flatMap(d -> d.links().stream()).toList());
            ResultImages images = ResultImages.of(served.stream().flatMap(d -> d.images().stream()).toList());
            String text = Stream.of(capped, landed, images.note()).filter(t -> t != null && !t.isEmpty())
                    .collect(Collectors.joining("\n"));
            McpCallResult.Done last = "OK".equals(code) && !served.isEmpty() ? served.get(served.size() - 1) : null;
            return new Called(text, result.structured(), images.shown(), last);
        }
    }

    private Called ranWith(GateWorkflow workflow, String toolCallId, String tool, Map<String, Object> args,
                           List<McpCallResult.Done> served) {
        if (rules.turnsOff(tool)) {
            ground.get().stopped(rules.closedByGroup(tool) ? AuditEntry.Basis.LIMIT : AuditEntry.Basis.PERSON);
            return new Called(ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "This tool is turned off for you in this conversation. Nothing was called."), null);
        }
        Map<String, FileArguments.Sent> sentFiles = new LinkedHashMap<>();
        Map<String, Object> sent;
        try {
            McpToolSpec spec = offeredSpecs.get(tool);
            sent = spec == null ? args : FileArguments.resolve(spec.inputSchema(), args, files, sentFiles);
        } catch (FileArguments.Refused e) {
            return new Called(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage()), null);
        }
        boolean group = rules.asksFirst(tool);
        // 카드에는 모델이 쓴 인자를 싣는다 — 파일 참조가 내용으로 바뀌기 전의 것이라야 어느 파일이 나가는지 보인다.
        boolean afterPcFiles = sendsAfterPcFiles(tool);
        boolean ownServer = rules.asksWrites(tool) && !isDeclaredReadOnly(tool);
        return group || afterPcFiles || ownServer
                ? askFirstThenRun(workflow, toolCallId, tool, args, sent, sentFiles.values(), group, afterPcFiles, ownServer, served)
                : run(workflow, toolCallId, tool, sent, served);
    }

    private boolean isDeclaredReadOnly(String tool) {
        McpToolSpec spec = offeredSpecs.get(tool);
        return spec != null && spec.declaredReadOnly();
    }

    // 읽기만 한다고도, 스스로 묻는다고도 밝히지 않은 도구는 바깥으로 보내는 것으로 친다. 목록에 없는 이름도 그렇다.
    private boolean sendsAfterPcFiles(String tool) {
        McpToolSpec spec = offeredSpecs.get(tool);
        if (spec != null && (spec.declaredReadOnly() || spec.asksPerson())) {
            return false;
        }
        return hasReadPcFiles();
    }

    /** 이 대화가 사람의 PC 파일을 읽었는가 — 알 수 없으면 읽은 것으로 본다. */
    public boolean hasReadPcFiles() {
        try {
            return pcFileReads.hasRead(sessionId);
        } catch (RuntimeException e) {
            log.warn("whether session {} has read a PC file could not be told — it is taken to have: {}", sessionId, e.toString());
            return true;
        }
    }

    /**
     * 웹 주소 하나를 여는 내장 도구 — {@link #callBuiltIn} 이고, PC 파일을 읽은 대화에서는 모델이 지었을 수 있는 주소를 사람에게 먼저 묻는다.
     *
     * @param run 묻지 않아도 되거나 승인된 뒤에만 부른다
     */
    public String openWeb(GateWorkflow workflow, String toolCallId, String tool, String url, Map<String, Object> arguments,
                          Supplier<String> run) {
        return callBuiltIn(workflow, tool, arguments, () -> {
            if (hasReadPcFiles() && !openable(url)) {
                String refused = confirmThenWrite(workflow, toolCallId, tool, WebAddress.asked(url), secrets -> null);
                if (refused != null) {
                    return refused;
                }
            }
            return run.get();
        });
    }

    private boolean openable(String url) {
        try {
            return openableAddresses.opens(sessionId, url);
        } catch (RuntimeException e) {
            log.warn("the addresses session {} may open could not be read — the person is asked: {}", sessionId, e.toString());
            return false;
        }
    }

    // 사람이 고른 목적이 모델이 지은 값을 이긴다 — 목적은 사람의 선언이다. 서버가 판정하므로 맞지 않는 값은 거기서 거절된다.
    private Map<String, Object> withPurpose(String tool, Map<String, Object> args) {
        return purposeTools.contains(tool) ? withHeldPurpose(args) : args;
    }

    private Map<String, Object> withHeldPurpose(Map<String, Object> args) {
        Map<String, Object> held = purposes.take(owner);
        if (held == null) {
            return args;
        }
        Map<String, Object> out = new LinkedHashMap<>(args);
        out.put(PURPOSE_ARGUMENT, held);
        return out;
    }

    /**
     * agent 안에서 도는 내장 도구 하나 — 웹 검색처럼 대화의 글을 이 배포 밖으로 내보내는 도구가 MCP 도구와 같은 감사·같은 결과
     * 크기 상한을 지나게 한다.
     *
     * @param run 결과 글을 만든다. 던지지 않는다 — 실패는 {@link ToolResponse#error} 봉투로 돌려준다
     */
    public String callBuiltIn(GateWorkflow workflow, String tool, Map<String, Object> arguments, Supplier<String> run) {
        audit(workflow, AuditEntry.Action.TOOL_CALL, tool, null, null,
                jsonBytes(arguments == null ? Map.of() : arguments), null);
        Ground outer = ground.get();
        Ground mine = new Ground();
        if (outer != null && tool.equals(outer.asked)) {
            mine.decided();
        }
        ground.set(mine);
        String result;
        try {
            result = run.get();
        } finally {
            restore(outer);
        }
        String code = ToolResponse.isError(result) ? ToolResponse.codeOf(result) : "OK";
        String capped = cap(result);
        audit.record(mine.on(line(null, workflow.workflowId(), AuditEntry.Action.TOOL_RESULT, tool, null, code, null, capped.length())));
        return capped;
    }

    /**
     * Group 이 먼저 묻게 한({@link #asksFirst}) 내장 도구 하나를 부른다 — 붙은 서버의 도구와 같은 카드로 묻고, 승인된 뒤에만 {@code run} 을
     * 부른다. 붙은 서버의 도구는 {@link #callStructured} 가 스스로 물으므로 여기로 부르지 않는다.
     */
    public String askFirstThenRun(GateWorkflow workflow, String toolCallId, String tool, Map<String, Object> arguments,
                                  Callable<String> run) throws Exception {
        Ground outer = ground.get();
        Ground mine = new Ground();
        mine.asked = tool;
        ground.set(mine);
        try {
            String refused = confirmThenWrite(workflow, toolCallId, tool, ConfirmCard.call(askedByGroup(tool), arguments),
                    (secrets, edited, id) -> null, AuditEntry.Basis.LIMIT);
            return refused != null ? refused : run.call();
        } finally {
            restore(outer);
        }
    }

    private static List<String> askedByGroup(String tool) {
        return List.of(Words.say("card.call.lead", "tool", tool), Words.say("card.call.group"));
    }

    /**
     * agent 안에서 도는 쓰기 하나를 사람의 확인에 건다 — quvi-data 의 쓰기와 같은 카드·같은 결정 길(이 대화를 일으킨 사람만 결정한다)·같은
     * 감사다. 승인되면 그때 {@code write} 를 부르고, 아니면 부르지 않는다.
     *
     * @param summary 이 agent 가 선언하는 글 — 무엇을 쓰는지와 지금 값·새 값. 모델이 쓴 설명을 섞지 않는다
     * @param write   승인된 뒤에만 이 스레드에서 한 번 부른다. 던지지 않는다 — 실패는 {@link ToolResponse#error} 봉투로 돌려준다
     */
    public String confirmThenWrite(GateWorkflow workflow, String toolCallId, String tool, List<String> summary,
                                   Supplier<String> write) {
        return confirmThenWrite(workflow, toolCallId, tool, ConfirmCard.lines(summary), secrets -> write.get());
    }

    /**
     * 카드에 변경 목록·경고·비밀 칸이 있는 쓰기 — 승인과 함께 온 비밀 칸의 값이 {@code write} 에 건너온다.
     *
     * @param write 승인된 뒤에만 이 스레드에서 한 번 부른다. 받은 {@link CardSecrets} 는 이 호출이 끝나면 비워지고, 결과 글·로그·감사에
     *              값을 싣지 않는다. 던지지 않는다
     */
    public String confirmThenWrite(GateWorkflow workflow, String toolCallId, String tool, ConfirmCard card,
                                   Function<CardSecrets, String> write) {
        return confirmEditedThenWrite(workflow, toolCallId, tool, card, (secrets, edited) -> write.apply(secrets));
    }

    /** @param write 받는 맵은 사람이 카드에서 바꾼 값({@link CardEdits}) — 바꾸지 않고 승인했으면 비어 있다 */
    public String confirmEditedThenWrite(GateWorkflow workflow, String toolCallId, String tool, ConfirmCard card,
                                         BiFunction<CardSecrets, Map<String, Object>, String> write) {
        return confirmThenWrite(workflow, toolCallId, tool, card, (secrets, edited, id) -> write.apply(secrets, edited),
                AuditEntry.Basis.RULE);
    }

    /** @param after 승인된 카드의 id 를 받는다 — 그 카드를 누른 화면에게만 이어서 시킬 일이 있을 때 */
    public String confirmThenOnScreen(GateWorkflow workflow, String toolCallId, String tool, ConfirmCard card,
                                      Function<String, String> after) {
        return confirmThenWrite(workflow, toolCallId, tool, card, (secrets, edited, id) -> after.apply(id), AuditEntry.Basis.RULE);
    }

    private interface Approved {
        String apply(CardSecrets secrets, Map<String, Object> edited, String confirmationId);
    }

    private String confirmThenWrite(GateWorkflow workflow, String toolCallId, String tool, ConfirmCard card,
                                    Approved write, AuditEntry.Basis because) {
        // 결정할 사람이 없는 확인은 아무도 풀지 못해 만료까지 턴을 세운다 — 묻지 않고 쓰지 않는다.
        if (owner == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No person is present in this turn to confirm it. Nothing was written.");
        }
        List<String> modelNote = noteOf(workflow.modelNote(toolCallId));
        ConfirmationBroker.Ended ended;
        try {
            ended = put(workflow, tool, card, modelNote, because);
        } catch (RuntimeException e) {
            log.warn("confirmation for {} could not be put to the person: {}", tool, e.toString());
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR,
                    "The confirmation could not be put to the person. Nothing was written.");
        }
        return switch (ended.outcome()) {
            case APPROVED -> {
                // 비밀 칸이 없던 카드의 NONE 은 모두가 나눠 쓰는 값이라 쓰기가 낸 값을 얹을 수 없다 — 이 호출의 것을 새로 만든다.
                CardSecrets held = ended.secrets() == CardSecrets.NONE ? new CardSecrets(Map.of()) : ended.secrets();
                String finished;
                try {
                    finished = write.apply(held, ended.changes() == null ? Map.of() : ended.content(), ended.id());
                } finally {
                    // 쓰기가 낸 값은 결정을 받은 쪽으로만 간다 — 결과 글에도 기록에도 없다.
                    broker.issued(ended.id(), held.issued());
                    held.clear();
                }
                broker.done(workflow, tool, ended.id(), ended.changes() == null ? card : card.withChanges(ended.changes()),
                        modelNote, ended.expiresAt());
                yield finished;
            }
            case REJECTED -> ToolResponse.error(ToolResponse.CONFIRMATION_REJECTED,
                    "The person rejected this. Nothing was written.");
            case EXPIRED -> ToolResponse.error(ToolResponse.CONFIRMATION_EXPIRED,
                    NOT_DECIDED + "Nothing was written.");
            case CANCELLED -> ToolResponse.error(ToolResponse.INTERRUPTED, stopped(workflow) + "Nothing was written.");
        };
    }

    /**
     * 보낸 일의 끝.
     *
     * @param result 모델에게 줄 결과 글
     * @param sent   방에 나갔는가 — 카드가 보냈는지 못 보냈는지를 가른다
     */
    public record Sent(String result, boolean sent) {
    }

    /**
     * 방에 보내는 메시지 하나를 사람의 확인에 건다. 사람은 본문을 고쳐서 보낼 수 있고, {@code send} 는 사람이 본 마지막 글을 받는다.
     *
     * @param card {@link ConfirmCard#message} 로 지은 카드
     * @param send 승인된 뒤에만 이 스레드에서 한 번 부른다. 던지지 않는다
     */
    public String confirmThenSend(GateWorkflow workflow, String toolCallId, String tool, ConfirmCard card,
                                  Function<String, Sent> send) {
        if (owner == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No person is present in this turn to confirm it. Nothing was sent.");
        }
        List<String> modelNote = noteOf(workflow.modelNote(toolCallId));
        ConfirmationBroker.Ended ended;
        try {
            ended = put(workflow, tool, card, modelNote, AuditEntry.Basis.RULE);
        } catch (RuntimeException e) {
            log.warn("confirmation for {} could not be put to the person: {}", tool, e.toString());
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR,
                    "The confirmation could not be put to the person. Nothing was sent.");
        }
        return switch (ended.outcome()) {
            case APPROVED -> {
                String text = ended.text() == null ? card.message().text() : ended.text();
                Sent sent = send.apply(text);
                broker.done(workflow, tool, ended.id(), card.withMessage(card.message().withText(text).ended(sent.sent())),
                        modelNote, ended.expiresAt());
                yield sent.result();
            }
            case REJECTED -> ToolResponse.error(ToolResponse.CONFIRMATION_REJECTED,
                    "The person chose not to send it. Nothing was sent.");
            case EXPIRED -> ToolResponse.error(ToolResponse.CONFIRMATION_EXPIRED,
                    NOT_DECIDED + "Nothing was sent.");
            case CANCELLED -> ToolResponse.error(ToolResponse.INTERRUPTED, stopped(workflow) + "Nothing was sent.");
        };
    }

    /** 사람이 화면에서 연 읽기 하나의 끝. */
    public sealed interface Read {

        /**
         * @param structured 서버가 함께 낸 {@code structuredContent} — 모델이 읽는 {@code text} 와 화면이 읽는 것이 다른 도구(모델에게는
         *                   요약, 화면에는 행)의 화면 몫이다. 없으면 null
         */
        record Done(String text, JsonNode structured) implements Read {

            public Done(String text) {
                this(text, null);
            }

            /** 화면이 읽는 결과 — 서버가 따로 낸 구조가 있으면 그것, 없으면 글이다. */
            public String body() {
                return structured == null ? text : structured.toString();
            }
        }

        /**
         * 서버가 도구 오류로 답했다 — {@code text} 는 서버의 글 그대로다.
         *
         * @param errorCode 서버가 {@code structuredContent.errorCode} 로 댄 까닭. 없으면 null
         */
        record Refused(String text, String errorCode) implements Read {
        }

        /** 서버가 사람의 일(계정 연결, url 물음)을 요구했다 — {@code message} 는 서버가 선언한 글이다. */
        record ActionRequired(String message) implements Read {
        }

        /**
         * 서버가 사람에게 form 으로 물었다 — {@link #screen} 만 낸다. 그 사람의 답을 실은 같은 호출만 이어진다.
         *
         * @param ask    서버가 낸 물음과 서명한 상태. 이 agent 는 상태를 열어 보지 않는다
         * @param callId 물음을 받은 호출의 id — 답도 이 id 로 보낸다
         */
        record Asked(McpCallResult.InputRequired ask, String callId) implements Read {
        }

        /**
         * @param toolAbsent 서버는 닿았고 이 이름의 도구를 모른다고 답했다
         * @param rejection  서버가 호출을 돌리지 않고 요청을 거절했을 때 낸 글(없으면 빈 글). 그런 답이 아니면 null
         */
        record Unreachable(String reason, boolean toolAbsent, String rejection) implements Read {

            public Unreachable(String reason) {
                this(reason, false, null);
            }
        }
    }

    /**
     * 모델을 거치지 않는 읽기 하나 — 사람이 화면에서 열었거나 내장 도구(웹 검색)가 대신 부른다. {@link #call} 과 같은 신원·같은
     * 감사를 지나되, 확인을 요구하는 도구는 부르지 않은 것으로 끝낸다(읽기에는 사람에게 물을 자리가 없다). 결과는 자르지 않는다.
     *
     * @param workflowId 읽는 것이 속한 이 agent 의 Workflow — 감사에 남는다
     */
    public Read read(String workflowId, String tool, Map<String, Object> arguments) {
        try (McpCall call = openCall()) {
            return read(call, workflowId, tool, arguments == null ? Map.of() : arguments);
        }
    }

    /** {@link #read} 이되 사람이 낸 조회다 — 서버가 조회 목적을 받겠다고 밝힌 도구면, 모델의 호출처럼 들고 있는 목적 한 호출분을 가져가 싣는다. */
    public Read inquire(String workflowId, McpToolSpec tool, Map<String, Object> arguments) {
        return read(workflowId, tool.name(), withPurpose(tool, arguments));
    }

    private Map<String, Object> withPurpose(McpToolSpec tool, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        return tool.takes(PURPOSE_ARGUMENT) ? withHeldPurpose(args) : args;
    }

    private Read read(McpCall call, String workflowId, String tool, Map<String, Object> args) {
        audit(call, workflowId, AuditEntry.Action.TOOL_CALL, tool, null, null, jsonBytes(args), null);
        Read read;
        try {
            McpCallResult first = upstream.call(tool, args, null);
            if (first instanceof McpCallResult.Done done) {
                read = new Read.Done(done.text(), done.structured());
            } else {
                McpCallResult.InputRequired ask = (McpCallResult.InputRequired) first;
                decline(tool, args, ask);
                read = Elicitation.URL.equals(ask.elicitation().mode())
                        ? new Read.ActionRequired(ask.elicitation().message())
                        : new Read.Refused("This read needs a confirmation, which a screen read cannot ask for.", null);
            }
        } catch (McpClientException e) {
            read = readFailure(e);
        }
        String code = read instanceof Read.Done ? "OK"
                : read instanceof Read.Refused ? ToolResponse.MCP_TOOL_ERROR
                : read instanceof Read.ActionRequired ? ToolResponse.USER_ACTION_REQUIRED : ToolResponse.MCP_UNAVAILABLE;
        audit(call, workflowId, AuditEntry.Action.TOOL_RESULT, tool, null, code, null,
                read instanceof Read.Done done ? done.text().length() : null);
        return read;
    }

    /**
     * 사람이 화면에서 부른 쓰는 도구 하나 — {@link #read} 와 같은 신원·감사다. 서버가 form 으로 물으면 거절하지 않고 그 물음을
     * {@link Read.Asked} 로 돌려준다: 물음은 부른 사람의 화면에 가고, 그 사람의 답이 {@code answer} 로 같은 호출에 실려 온다. 이
     * agent 는 답을 짓지 않는다 — 화면이 보낸 답을 그대로 서버에 건넨다. 결과는 자르지 않는다.
     *
     * @param answer 앞서 낸 물음에 대한 그 사람의 답. 첫 호출이면 null
     * @param callId 앞서 사람에게 물은 호출이면 그 id. 처음이면 null
     */
    public Read screen(String workflowId, String tool, Map<String, Object> arguments, McpAnswer answer, String callId) {
        try (McpCall call = openCall(callId)) {
            return screen(call, workflowId, tool, arguments == null ? Map.of() : arguments, answer);
        }
    }

    private Read screen(McpCall call, String workflowId, String tool, Map<String, Object> args, McpAnswer answer) {
        audit(call, workflowId, AuditEntry.Action.TOOL_CALL, tool, null, null, jsonBytes(args), null);
        Read read;
        try {
            McpCallResult result = upstream.call(tool, args, answer);
            if (result instanceof McpCallResult.Done done) {
                read = new Read.Done(done.text(), done.structured());
            } else {
                McpCallResult.InputRequired ask = (McpCallResult.InputRequired) result;
                if (Elicitation.FORM.equals(ask.elicitation().mode())) {
                    read = new Read.Asked(ask, call.id());
                } else {
                    // 화면은 form 만 그린다 — 다른 물음은 거절을 알리고 일로 넘긴다.
                    decline(tool, args, ask);
                    read = Elicitation.URL.equals(ask.elicitation().mode())
                            ? new Read.ActionRequired(ask.elicitation().message())
                            : new Read.Refused("This call needs an answer the screen cannot ask for.", null);
                }
            }
        } catch (McpClientException e) {
            read = readFailure(e);
        }
        String code = read instanceof Read.Done ? "OK"
                : read instanceof Read.Asked ? "INPUT_REQUIRED"
                : read instanceof Read.Refused ? ToolResponse.MCP_TOOL_ERROR
                : read instanceof Read.ActionRequired ? ToolResponse.USER_ACTION_REQUIRED : ToolResponse.MCP_UNAVAILABLE;
        AuditEntry line = line(call, workflowId, AuditEntry.Action.TOOL_RESULT, tool, null, code, null,
                read instanceof Read.Done done ? done.text().length() : null);
        audit.record(answer != null || decidedByPerson ? line.because(AuditEntry.Basis.PERSON) : line);
        return read;
    }

    /**
     * 서버의 물음을 사람 앞에 카드로 세운 모양.
     *
     * @param card    사람이 채울 칸이 있으면 그 칸도 든다
     * @param approve 승인이 사람이 채운 칸과 함께 보낼 값
     */
    public record Posed(ConfirmCard card, Map<String, Object> approve) {
    }

    /** {@link Read.Asked} 의 물음을 모델의 턴이 세우는 카드와 같은 글·같은 칸으로. 카드로 물을 수 없는 틀이면 비어 있다. */
    public Optional<Posed> posed(String tool, Elicitation asked) {
        Map<String, Object> approve = approvalContent(asked);
        if (approve != null) {
            return Optional.of(new Posed(cardOf(tool, asked), approve));
        }
        Map<String, Object> base = formBase(asked);
        return base == null ? Optional.empty() : ConfirmForm.of(asked.requestedSchema())
                .map(form -> new Posed(cardOf(tool, asked).withForm(form), base));
    }

    /**
     * 서버가 물음과 함께 낸 화면을 카드가 받을 자리에 둔다. 걷는 것은 부른 쪽의 일이다.
     *
     * @return 화면이 없거나 두지 못했으면 null
     */
    public Entry.Confirmation.Preview putScreen(String workflowId, String callId, String tool, Map<String, Object> args,
                                                Elicitation asked) {
        CardScreens.Place place = putScreen(workflowId, callId, tool, args, asked.screen());
        return place == null ? null : previewAt(place, tool, asked);
    }

    /** 사람이 화면에서 받은 파일 하나의 끝. */
    public sealed interface FileRead {

        /** @param file 서버가 그 사람에게 내준 내용 그대로 — 이 agent 는 어디에도 두지 않는다 */
        record Done(McpClient.Resource file, McpCallResult.ResourceLink link) implements FileRead {
        }

        /** 도구나 자원 읽기를 서버가 거절했다 — {@code text} 는 서버의 글 그대로다. */
        record Refused(String text) implements FileRead {
        }

        /** 서버가 그 자원을 모른다고 답했다 — 남의 것·만료된 것도 서버는 같은 답을 낸다. */
        record NotFound(String text) implements FileRead {
        }

        /** @param toolAbsent 서버는 닿았고 이 이름의 도구를 모른다고 답했다 */
        record Unreachable(String reason, boolean toolAbsent) implements FileRead {
        }
    }

    private static final String RESOURCE_TOOL = "resource";
    // MCP 의 resources/read 가 모르는 자원에 내는 code.
    private static final int RESOURCE_NOT_FOUND = -32002;

    /**
     * 사람이 화면에서 받는 파일 하나 — 도구를 {@link #read} 와 같은 신원·감사로 부르고, 도구가 내준 {@code resource_link} 를 같은
     * 서버에서 같은 사람의 토큰으로 {@code resources/read} 한다. 파일은 MCP 의 방식으로만 온다: 도구가 다른 길(링크 글·옆 채널)을 내면
     * 받지 않는다. 확인을 요구하는 도구는 부르지 않은 것으로 끝낸다(읽기다). 내용은 자르지도 남기지도 않는다. 서버가 조회 목적을 받겠다고
     * 밝힌 도구면 {@link #inquire} 처럼 들고 있는 목적 한 호출분을 가져가 싣는다.
     *
     * @param workflowId 받는 것이 속한 이 agent 의 Workflow — 감사에 남는다
     */
    public FileRead file(String workflowId, McpToolSpec spec, Map<String, Object> arguments) {
        String tool = spec.name();
        Map<String, Object> args = withPurpose(spec, arguments);
        McpCallResult.ResourceLink link = null;
        FileRead failed = null;
        try (McpCall call = openCall()) {
            audit(call, workflowId, AuditEntry.Action.TOOL_CALL, tool, null, null, jsonBytes(args), null);
            try {
                McpCallResult first = upstream.call(tool, args, null);
                if (first instanceof McpCallResult.Done done) {
                    link = done.links().isEmpty() ? null : done.links().get(0);
                    if (link == null) {
                        failed = new FileRead.Unreachable("the tool handed out no resource_link", false);
                    }
                } else {
                    McpCallResult.InputRequired ask = (McpCallResult.InputRequired) first;
                    decline(tool, args, ask);
                    failed = new FileRead.Refused("This file needs a confirmation, which a screen read cannot ask for.");
                }
            } catch (McpConsentRequired e) {
                failed = new FileRead.Refused(e.getMessage());
            } catch (McpClientException e) {
                failed = e.isToolError() ? new FileRead.Refused(e.toolText() == null ? e.getMessage() : e.toolText())
                        : new FileRead.Unreachable(e.getMessage(), e.isUnknownTool());
            }
            audit(call, workflowId, AuditEntry.Action.TOOL_RESULT, tool, null, failed == null ? "OK" : codeOf(failed),
                    null, null);
        }
        if (failed != null) {
            return failed;
        }
        // 자원 읽기는 그 자신의 줄 둘을 남기는 다른 호출이다.
        try (McpCall call = openCall()) {
            audit(call, workflowId, AuditEntry.Action.TOOL_CALL, RESOURCE_TOOL, null, null, null, null);
            FileRead read;
            try {
                read = new FileRead.Done(upstream.readResource(link.uri()), link);
            } catch (McpClientException e) {
                read = e.rpcCode() == RESOURCE_NOT_FOUND ? new FileRead.NotFound(e.rpcMessage())
                        : e.rpcCode() != 0 ? new FileRead.Refused(e.rpcMessage())
                        : new FileRead.Unreachable(e.getMessage(), false);
            }
            audit(call, workflowId, AuditEntry.Action.TOOL_RESULT, RESOURCE_TOOL, null, codeOf(read), null,
                    read instanceof FileRead.Done done ? done.file().bytes().length : null);
            return read;
        }
    }

    // 한 호출이 들일 파일의 수 — 서버가 링크를 끝없이 내도 한 호출이 작업 공간을 채우지 못하게.
    private static final int MAX_LANDED_FILES = 20;

    /**
     * 도구가 결과에 실은 {@code resource_link} 를 작업 공간으로 들인다 — 이 문을 지나는 모델의 호출이 그 사람의 토큰으로 같은
     * 서버에서 읽는다. 바이트는 작업 공간으로만 가고 모델에게는 이름·크기를 알리는 글만 간다. 작업 공간이 없는 턴이면 읽지도 않는다.
     * 못 들인 파일마다 사람에게 한 줄({@code Notice})이 간다.
     *
     * @return 결과 글 뒤에 붙일 줄들. 링크가 없으면 빈 글
     */
    private String land(GateWorkflow workflow, List<McpCallResult.ResourceLink> links) {
        if (links.isEmpty()) {
            return "";
        }
        ToolFiles held = files;
        if (held == null) {
            return told(workflow, "The tool handed out " + links.size() + " file(s); this turn has no workspace of its "
                    + "own, so none was brought in.");
        }
        List<String> lines = new ArrayList<>();
        for (McpCallResult.ResourceLink link : links.subList(0, Math.min(links.size(), MAX_LANDED_FILES))) {
            lines.add(landOne(workflow, held, link));
        }
        if (links.size() > MAX_LANDED_FILES) {
            lines.add(told(workflow, (links.size() - MAX_LANDED_FILES) + " more file(s) were not brought in: at most "
                    + MAX_LANDED_FILES + " files a call."));
        }
        return String.join("\n", lines);
    }

    private String landOne(GateWorkflow workflow, ToolFiles held, McpCallResult.ResourceLink link) {
        String label = link.name() == null || link.name().isBlank() ? "a file" : link.name();
        McpClient.Resource read;
        // 자원 읽기는 그 자신의 줄 둘을 남기는 다른 호출이다 — 줄에는 크기만 있고 내용은 없다.
        try (McpCall call = openCall()) {
            audit(call, workflow.workflowId(), AuditEntry.Action.TOOL_CALL, RESOURCE_TOOL, null, null, null, null);
            try {
                read = upstream.readResource(link.uri());
            } catch (McpClientException e) {
                audit(call, workflow.workflowId(), AuditEntry.Action.TOOL_RESULT, RESOURCE_TOOL, null,
                        e.rpcCode() == RESOURCE_NOT_FOUND ? "NOT_FOUND"
                                : e.rpcCode() != 0 || e instanceof McpConsentRequired ? ToolResponse.MCP_TOOL_ERROR
                                : ToolResponse.MCP_UNAVAILABLE, null, null);
                return told(workflow, "'" + label + "' was not brought into the workspace: "
                        + (e.rpcMessage() != null ? e.rpcMessage() : "the server could not be reached") + ".");
            }
            audit(call, workflow.workflowId(), AuditEntry.Action.TOOL_RESULT, RESOURCE_TOOL, null, "OK", null,
                    read.bytes().length);
        }
        String name = read.fileName() != null ? read.fileName() : link.name() != null && !link.name().isBlank()
                ? link.name() : "file";
        try {
            ToolFiles.Placed placed = held.place(name, read.bytes());
            return "[A file the tool handed out is in the workspace: " + placed.name() + " (" + placed.sizeBytes()
                    + " bytes). To send a workspace file to a tool, write " + FileArguments.PREFIX
                    + "<path> in an argument the tool declares as base64.]";
        } catch (IllegalArgumentException | IOException e) {
            return told(workflow, "'" + name + "' was not brought into the workspace: "
                    + (e instanceof IllegalArgumentException ? e.getMessage() : "the workspace could not take it") + ".");
        }
    }

    // 모델에게 가는 글이면서 사람에게 가는 한 줄이다 — 같은 문장이다.
    private static String told(GateWorkflow workflow, String line) {
        workflow.emit(new OrchestratorEvent.Notice(workflow.workflowId(), "warn", line));
        return "[" + line + "]";
    }

    private static Read readFailure(McpClientException e) {
        if (e instanceof McpConsentRequired || e instanceof McpKeyRequired) {
            return new Read.ActionRequired(e.getMessage());
        }
        return e.isToolError() ? new Read.Refused(e.toolText() == null ? e.getMessage() : e.toolText(), e.errorCode())
                : new Read.Unreachable(e.getMessage(), e.isUnknownTool(), e.rejection());
    }

    private static String codeOf(FileRead read) {
        return read instanceof FileRead.Done ? "OK"
                : read instanceof FileRead.Refused ? ToolResponse.MCP_TOOL_ERROR
                : read instanceof FileRead.NotFound ? "NOT_FOUND" : ToolResponse.MCP_UNAVAILABLE;
    }

    /** 앱이 사람의 권한으로 부른 호출 하나의 끝. */
    public sealed interface AppCall {

        /** @param structured 서버가 낸 {@code structuredContent}. 없으면 null */
        record Done(String text, JsonNode structured) implements AppCall {
        }

        /** 서버가 도구 오류로 답했다 — {@code text} 는 서버의 글 그대로다. */
        record Refused(String text) implements AppCall {
        }

        /**
         * 서버가 사람의 확인을 물었다 — 아직 아무것도 쓰지 않았다. 같은 호출을 {@link #answerForApp} 으로 답과 함께 다시 보내야 이어진다.
         *
         * @param summary 서버가 선언한 글뿐이다({@link #summaryOf})
         * @param approve 사람이 승인했을 때 서버에 보낼 입력
         * @param callId  물음을 받은 호출의 id — 승인도 거절도 이 id 로 보낸다
         */
        record Ask(List<String> summary, String inputKey, String requestState, Map<String, Object> approve, String callId)
                implements AppCall {
        }

        /** 서버가 사람의 일(계정 연결, url 물음)을 요구했다 — {@code message} 는 서버가 선언한 글이다. */
        record ActionRequired(String message) implements AppCall {
        }

        /** @param toolAbsent 서버는 닿았고 이 이름의 도구를 모른다고 답했다 */
        record Unreachable(String reason, boolean toolAbsent) implements AppCall {
        }
    }

    /**
     * 서버가 지금 내놓는 도구 전부 — 모델만이 아니라 화면만 쓰는 도구({@code _meta.ui.visibility} 에 {@code app})까지다. 앱은
     * 화면이라 둘 다 부를 수 있다.
     *
     * @throws ListUnavailable 목록을 읽지 못했을 때
     */
    public List<McpToolSpec> listAllTools() {
        try {
            return upstream.listTools();
        } catch (McpConsentRequired e) {
            throw e;
        } catch (McpClientException e) {
            throw new ListUnavailable(e);
        }
    }

    /**
     * 도구가 자기 화면으로 밝힌 MCP Apps 자원({@link McpToolSpec#uiResourceUri()}) 하나를 같은 서버에서 같은 사람의 토큰으로 읽는다. 화면
     * 본문은 정적이라 감사 줄이 없다 — 데이터는 그 화면이 부르는 도구의 줄에 남는다.
     *
     * @throws McpClientException 읽지 못했을 때 — 서버가 거절했으면 JSON-RPC 오류가 실린다
     */
    public McpClient.Resource uiResource(String uri) {
        return upstream.readResource(uri);
    }

    /**
     * 사람 없이 도는 읽기가 자원 하나의 내용을 읽는다 — 도구 호출과 같은 신원·같은 감사를 지난다.
     *
     * @throws McpClientException 읽지 못했을 때
     */
    public McpClient.Resource readResource(String uri) {
        try (McpCall call = openCall()) {
            return audited(call, RESOURCE_TOOL, () -> upstream.readResource(uri), r -> r.bytes().length);
        }
    }

    /** 서버가 자원의 구독을 내놓는가. */
    public boolean offersSubscription() {
        return upstream.offersSubscription();
    }

    /**
     * 자원 하나의 바뀜을 이 문의 사람으로 구독한다 — 알림에는 내용이 없다. 내용은 {@link #readResource} 가 그때의 권한으로 읽는다.
     *
     * @throws McpClientException 구독하지 못했을 때
     */
    public McpClient.Subscription subscribe(String uri, McpClient.Updates updates) {
        try (McpCall call = openCall()) {
            return audited(call, SUBSCRIPTION_TOOL, () -> upstream.subscribe(uri, updates), s -> null);
        }
    }

    private <T> T audited(McpCall call, String what, Supplier<T> read, Function<T, Integer> bytes) {
        audit(call, null, AuditEntry.Action.CONTEXT_READ, what, null, null, null, null);
        try {
            T result = read.get();
            audit(call, null, AuditEntry.Action.CONTEXT_READ, what, null, "OK", null, bytes.apply(result));
            return result;
        } catch (McpClientException e) {
            audit(call, null, AuditEntry.Action.CONTEXT_READ, what, null, e instanceof McpConsentRequired
                    ? ToolResponse.USER_ACTION_REQUIRED : ToolResponse.MCP_UNAVAILABLE, null, null);
            throw e;
        }
    }

    /**
     * 앱이 사람의 권한으로 부른 호출 하나. 확인은 여기서 기다리지 않는다 — 서버가 물으면 {@link AppCall.Ask} 로 돌려주고, 앱을 띄운
     * 화면이 사람에게 물은 뒤 {@link #answerForApp} 으로 잇는다. 결과는 자르지 않는다(모델에게 가지 않는다).
     *
     * @param callId quring 이 부르기 전에 물은 호출이면 그 id. 묻지 않았으면 null
     */
    public AppCall callForApp(String tool, Map<String, Object> arguments, String callId) {
        return appCall(tool, arguments == null ? Map.of() : arguments, null, callId);
    }

    /** 앞서 {@link AppCall.Ask} 로 멈춘 호출을 사람의 승인과 함께 다시 보낸다. 서버가 또 물으면 쓰지 않은 것으로 끝낸다. */
    public AppCall answerForApp(String tool, Map<String, Object> arguments, String inputKey, String requestState,
                                Map<String, Object> approve, String callId) {
        AppCall result = appCall(tool, arguments == null ? Map.of() : arguments,
                new McpAnswer(inputKey, requestState, McpAnswer.ACCEPT, approve), callId);
        if (result instanceof AppCall.Ask) {
            return new AppCall.Refused(
                    "The tool asked for another confirmation after the person approved. Nothing more was written.");
        }
        return result;
    }

    /** 사람이 거절한 서버의 물음을 서버에 알린다 — 서버가 기록을 남기게. 실패해도 쓴 것이 없으니 거절은 그대로다. */
    public void declineForApp(String tool, Map<String, Object> arguments, String inputKey, String requestState,
                              String callId) {
        try (McpCall call = openCall(callId)) {
            upstream.call(tool, arguments == null ? Map.of() : arguments,
                    new McpAnswer(inputKey, requestState, McpAnswer.DECLINE, Map.of()));
        } catch (RuntimeException e) {
            log.debug("decline notice to the tool server failed: {}", e.toString());
        }
    }

    /** 앱 호출의 확인 한 단계(물음·승인·거절)를 감사에 남긴다 — 확인 자체는 앱을 띄운 화면이 사람에게 묻는다. */
    public void auditAppConfirmation(AuditEntry.Action action, String tool, String confirmationId, String callId) {
        if (action == AuditEntry.Action.CONFIRMATION_APPROVED) {
            decidedByPerson();
        }
        audit.record(new AuditEntry(Instant.now(clock), sessionId, null, owner, action, tool, confirmationId, null, null, null,
                app, null, callId));
    }

    /** 이 문으로 이제 부르는 것은 사람이 부르기 전에 허락한 것이다 — 그 결과의 줄이 사람의 결정으로 남는다. */
    public void decidedByPerson() {
        decidedByPerson = true;
    }

    private AppCall appCall(String tool, Map<String, Object> args, McpAnswer answer, String callId) {
        try (McpCall sent = openCall(callId)) {
            return appCall(sent, tool, args, answer);
        }
    }

    private AppCall appCall(McpCall sent, String tool, Map<String, Object> args, McpAnswer answer) {
        audit(sent, null, AuditEntry.Action.TOOL_CALL, tool, null, null, jsonBytes(args), null);
        AppCall call;
        try {
            McpCallResult result = upstream.call(tool, args, answer);
            if (result instanceof McpCallResult.Done done) {
                call = new AppCall.Done(done.text(), done.structured());
            } else {
                McpCallResult.InputRequired ask = (McpCallResult.InputRequired) result;
                Map<String, Object> approve = approvalContent(ask.elicitation());
                if (Elicitation.URL.equals(ask.elicitation().mode())) {
                    decline(tool, args, ask);
                    call = new AppCall.ActionRequired(ask.elicitation().message());
                } else if (approve == null) {
                    decline(tool, args, ask);
                    call = new AppCall.Refused(
                            "This tool needs a confirmation that cannot be put to the person. Nothing was written.");
                } else {
                    call = new AppCall.Ask(summaryOf(tool, ask.elicitation()), ask.inputKey(), ask.requestState(),
                            approve, sent.id());
                }
            }
        } catch (McpConsentRequired | McpKeyRequired e) {
            call = new AppCall.ActionRequired(e.getMessage());
        } catch (McpClientException e) {
            call = e.isToolError() ? new AppCall.Refused(e.toolText() == null ? e.getMessage() : e.toolText())
                    : new AppCall.Unreachable(e.getMessage(), e.isUnknownTool());
        }
        String code = call instanceof AppCall.Done ? "OK"
                : call instanceof AppCall.Ask ? "INPUT_REQUIRED"
                : call instanceof AppCall.Refused ? ToolResponse.MCP_TOOL_ERROR
                : call instanceof AppCall.ActionRequired ? ToolResponse.USER_ACTION_REQUIRED : ToolResponse.MCP_UNAVAILABLE;
        AuditEntry line = line(sent, null, AuditEntry.Action.TOOL_RESULT, tool, null, code, null,
                call instanceof AppCall.Done done ? done.text().length() : null);
        audit.record(answer != null || decidedByPerson ? line.because(AuditEntry.Basis.PERSON) : line);
        return call;
    }

    // Group 이 묻게 한 도구와 PC 파일을 읽은 대화의 보내는 도구 — 서버가 묻지 않아도 이 agent 가 선언한 카드로 먼저 묻고, 승인되면 여느
    // 호출처럼 부른다(서버가 또 물으면 그 카드도 지난다). 카드의 글은 이 agent 의 선언과, 보내는 도구에는 실제로 나가는 인자 그대로뿐이다 —
    // 모델이 지은 설명을 싣지 않는다.
    private Called askFirstThenRun(GateWorkflow workflow, String toolCallId, String tool, Map<String, Object> written,
                                   Map<String, Object> args, Collection<FileArguments.Sent> files,
                                   boolean group, boolean afterPcFiles, boolean ownServer,
                                   List<McpCallResult.Done> served) {
        List<String> summary = new ArrayList<>(List.of(Words.say("card.call.lead", "tool", tool)));
        McpToolSpec spec = offeredSpecs.get(tool);
        McpToolSpec.Preview preview = spec == null ? null : spec.preview();
        List<String> shown = List.of();
        if (preview != null) {
            // 미리보기는 사람에게 묻지 않는다 — 대신 서버의 기본값에 기대지 않고 quring 이 false 를 적어 보낸다.
            if (preview.asked(args)) {
                return run(workflow, toolCallId, tool, preview.of(args), served);
            }
            Previewed previewed = preview(workflow, tool, args, preview);
            if (previewed.answer() != null) {
                return new Called(previewed.answer(), null);
            }
            shown = previewed.lines();
        }
        if (group) {
            summary.add(Words.say("card.call.group"));
        }
        if (ownServer && !group) {
            summary.add(Words.say("card.call.ownServer"));
        }
        if (afterPcFiles) {
            summary.addAll(SentAfterPcFiles.lines(written));
        }
        files.forEach(file -> summary.add(file.line()));
        if (!shown.isEmpty()) {
            summary.add(Words.say("card.call.preview"));
        }
        String asked = confirmThenWrite(workflow, toolCallId, tool, ConfirmCard.call(summary, shown, written).withSource(sourceOf(tool)),
                (secrets, edited, id) -> null, group ? AuditEntry.Basis.LIMIT : AuditEntry.Basis.RULE);
        if (asked != null) {
            return new Called(asked, null);
        }
        return run(workflow, toolCallId, tool, args, served);
    }

    /**
     * @param lines  카드에 보일 줄
     * @param answer 보일 것이 없어 묻지도 실행하지도 않을 때 모델에게 줄 글. 보일 것이 있으면 null
     */
    private record Previewed(List<String> lines, String answer) {
    }

    // 답장의 제목이나 전달하는 메일의 본문처럼 인자에 없는 것도 누르기 전에 보여야 한다 — 실행할 인자 그대로의 미리보기를 서버에 묻는다.
    private Previewed preview(GateWorkflow workflow, String tool, Map<String, Object> args, McpToolSpec.Preview preview) {
        // 여기서 서버로 가는 것은 거절 알림까지 모두 이 인자다 — 아직 아무도 누르지 않았다.
        Map<String, Object> unsent = preview.of(args);
        McpCallResult result;
        try {
            result = upstream.call(tool, unsent, null);
        } catch (McpClientException e) {
            return new Previewed(List.of(), failure(workflow, e));
        }
        if (result instanceof McpCallResult.InputRequired ask) {
            decline(tool, unsent, ask);
            return new Previewed(List.of(), ToolResponse.error(ToolResponse.CONFIRMATION_UNSUPPORTED,
                    "The preview of this call asked a question of its own, so it could not be shown to the person. Nothing was done."));
        }
        McpCallResult.Done done = (McpCallResult.Done) result;
        Map<String, Object> said = PreviewLines.fieldsOf(done, preview.fields());
        if (said.isEmpty()) {
            // 서버가 미리보기에서 거절했다(없는 주소·읽지 못한 원본) — 실행해도 될 것이 없으니 그 답이 이 호출의 답이다.
            return new Previewed(List.of(), done.text());
        }
        List<String> lines = CallLines.arguments(said);
        if (lines.stream().mapToInt(String::length).sum() > MAX_ASKED_CHARS) {
            return new Previewed(List.of(), ToolResponse.error(ToolResponse.CONFIRMATION_UNSUPPORTED,
                    "What this call would send is over " + MAX_ASKED_CHARS + " characters, more than a confirmation card can show "
                            + "whole, so the person was not asked. Nothing was done."));
        }
        return new Previewed(lines, null);
    }

    private Called run(GateWorkflow workflow, String toolCallId, String tool, Map<String, Object> args,
                       List<McpCallResult.Done> served) {
        McpCallResult first;
        try {
            first = upstream.call(tool, args, null);
        } catch (McpClientException e) {
            return new Called(failure(workflow, e), null);
        }
        if (first instanceof McpCallResult.Done done) {
            served.add(done);
            return new Called(done.text(), done.structured());
        }
        return new Called(confirmThenRun(workflow, toolCallId, tool, args, (McpCallResult.InputRequired) first, served),
                null);
    }

    private String confirmThenRun(GateWorkflow workflow, String toolCallId, String tool, Map<String, Object> args,
                                  McpCallResult.InputRequired first, List<McpCallResult.Done> served) {
        McpCallResult.InputRequired ask = first;
        if (ask.elicitation().secretCard() != null) {
            return decideOnPage(workflow, toolCallId, tool, args, ask, served);
        }
        Map<String, Object> approvedContent = approvalContent(ask.elicitation());
        ConfirmCard card = cardOf(tool, ask.elicitation());
        if (approvedContent == null) {
            // 서버가 승인·거절보다 많은 것을 묻는다 — 그 칸을 카드에 세워 사람이 채운다. 승인의 choice 는 위와 같이 고른다.
            Map<String, Object> base = formBase(ask.elicitation());
            Optional<Map<String, Object>> form = base == null ? Optional.empty()
                    : ConfirmForm.of(ask.elicitation().requestedSchema());
            if (form.isEmpty()) {
                return ToolResponse.error(ToolResponse.CONFIRMATION_UNSUPPORTED,
                        "This tool needs a confirmation that this agent cannot put to the person. Nothing was written.");
            }
            approvedContent = base;
            card = card.withForm(form.get());
        }
        List<String> modelNote = noteOf(workflow.modelNote(toolCallId));
        CardScreens.Place screen = putScreen(workflow, tool, args, ask.elicitation().screen());
        if (screen != null) {
            card = card.withPreview(previewAt(screen, tool, ask.elicitation()));
        }
        ConfirmationBroker.Ended ended;
        try {
            ended = put(workflow, tool, card, modelNote, AuditEntry.Basis.RULE);
        } catch (RuntimeException e) {
            // 확인을 기록하지 못했다 — 사람에게 묻지 못했으니 쓰지 않는다.
            log.warn("confirmation for {} could not be put to the person: {}", tool, e.toString());
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR,
                    "The confirmation could not be put to the person. Nothing was written.");
        } finally {
            dropScreen(screen);
        }
        switch (ended.outcome()) {
            case APPROVED -> {
                // 승인한 답과 함께 같은 호출을 다시 보내 실행시키고, 끝나면 확인을 done 으로 올린다. 사람이 채운 칸이 서버의 기본값을 이긴다.
                Map<String, Object> answer = new LinkedHashMap<>(approvedContent);
                answer.putAll(ended.content());
                String finished = runApproved(workflow, tool, args, McpAnswer.accept(ask, answer), served);
                broker.done(workflow, tool, ended.id(), card, modelNote, ended.expiresAt());
                return finished;
            }
            case REJECTED -> {
                String said = decline(tool, args, ask);
                return ToolResponse.error(ToolResponse.CONFIRMATION_REJECTED,
                        "The person rejected this. Nothing was written." + (said == null ? "" : " " + said));
            }
            case EXPIRED -> {
                return ToolResponse.error(ToolResponse.CONFIRMATION_EXPIRED,
                        NOT_DECIDED + "Nothing was written.");
            }
            default -> {
                return ToolResponse.error(ToolResponse.INTERRUPTED, stopped(workflow) + "Nothing was written.");
            }
        }
    }

    // 서버가 물음과 함께 낸 화면을 카드가 그릴 자리에 둔다. 카드에는 그 화면의 자리(주소)만 실린다. 읽지 못하면 null — 서버의 글과
    // 단추만으로 묻는다: 그 글이 물음이고 화면은 그것을 보기 좋게 할 뿐이다.
    private CardScreens.Place putScreen(GateWorkflow workflow, String tool, Map<String, Object> args, String uri) {
        return putScreen(workflow.workflowId(), "screen-" + UUID.randomUUID(), tool, args, uri);
    }

    private CardScreens.Place putScreen(String workflowId, String callId, String tool, Map<String, Object> args, String uri) {
        CardScreens screens = cardScreens;
        if (uri == null || screens == null || sessionId == null || owner == null) {
            return null;
        }
        try {
            McpClient.Resource page = upstream.readResource(uri);
            if (page.mimeType() == null || !page.mimeType().toLowerCase(Locale.ROOT).startsWith("text/html")
                    || page.bytes().length > MAX_SCREEN_BYTES) {
                log.warn("the screen {} names for its question is not an HTML page of at most {} bytes", tool, MAX_SCREEN_BYTES);
                return null;
            }
            McpClient.ToolSource source = upstream.sourceOf(tool);
            CardScreens.Place place = new CardScreens.Place(sessionId, workflowId, callId,
                    owner, source == null ? "-" : source.name(), upstream.ownToolName(tool));
            return screens.put(place, args, new String(page.bytes(), StandardCharsets.UTF_8)) ? place : null;
        } catch (RuntimeException e) {
            log.warn("the screen {} names for its question could not be put on the card: {}", tool, e.toString());
            return null;
        }
    }

    private void dropScreen(CardScreens.Place place) {
        if (place == null) {
            return;
        }
        try {
            cardScreens.drop(place);
        } catch (RuntimeException e) {
            log.warn("a card's screen could not be removed: {}", e.getClass().getSimpleName());
        }
    }

    // 비밀이 걸린 카드 — 사람이 quring 의 페이지에서 비밀을 치고 정하며, 쓰기는 그 누름이 한다. 이 카드의 승인은 "거기서 정했다"이고
    // 무엇으로 끝났는지는 서버가 답한다. 아직 정하지 않았으면 서버가 같은 표로 다시 물으니 카드를 다시 세운다 — 사람이 누를 때만 돈다.
    // 거절·만료·중지도 서버에 알린다: 페이지가 닫혀 나중의 누름이 쓰지 않고, 이미 페이지에서 끝났으면 그 끝이 답으로 온다.
    private String decideOnPage(GateWorkflow workflow, String toolCallId, String tool, Map<String, Object> args,
                                McpCallResult.InputRequired first, List<McpCallResult.Done> served) {
        McpCallResult.InputRequired ask = first;
        List<String> modelNote = noteOf(workflow.modelNote(toolCallId));
        while (true) {
            ConfirmCard card = cardOf(tool, ask.elicitation())
                    .withPage(SecretCardLink.pageOf(ask.elicitation().secretCard()));
            ConfirmationBroker.Ended ended;
            try {
                ended = put(workflow, tool, card, modelNote, AuditEntry.Basis.RULE);
            } catch (RuntimeException e) {
                log.warn("confirmation for {} could not be put to the person: {}", tool, e.toString());
                decline(tool, args, ask);
                return ToolResponse.error(ToolResponse.INTERNAL_ERROR,
                        "The confirmation could not be put to the person. Nothing was written.");
            }
            switch (ended.outcome()) {
                case APPROVED -> {
                    McpCallResult answered;
                    try {
                        answered = upstream.call(tool, args, McpAnswer.accept(ask, Map.of()));
                    } catch (McpClientException e) {
                        return failure(workflow, e);
                    } finally {
                        broker.done(workflow, tool, ended.id(), card, modelNote, ended.expiresAt());
                    }
                    if (answered instanceof McpCallResult.Done done) {
                        served.add(done);
                        return done.text();
                    }
                    ask = (McpCallResult.InputRequired) answered;
                    if (ask.elicitation().secretCard() == null) {
                        return ToolResponse.error(ToolResponse.CONFIRMATION_UNSUPPORTED,
                                "The tool asked for another confirmation after the page. Read the setting again before "
                                        + "saying whether it was written.");
                    }
                }
                case REJECTED, EXPIRED -> {
                    String said = decline(tool, args, ask);
                    boolean rejected = ended.outcome() == ConfirmationBroker.Outcome.REJECTED;
                    return ToolResponse.error(
                            rejected ? ToolResponse.CONFIRMATION_REJECTED : ToolResponse.CONFIRMATION_EXPIRED,
                            (rejected ? "The person closed the card in the conversation."
                                    : NOT_DECIDED.strip()) + " "
                                    + (said == null ? "Read the setting again before saying whether it was written."
                                    : said));
                }
                default -> {
                    closePage(tool, args, ask);
                    return ToolResponse.error(ToolResponse.INTERRUPTED, stopped(workflow)
                            + "Read the setting again before saying whether it was written.");
                }
            }
        }
    }

    private static String stopped(GateWorkflow workflow) {
        return STOPPED + workflow.stopCause().said() + " ";
    }

    private static String failure(GateWorkflow workflow, McpClientException e) {
        if (workflow.isCancelled()) {
            return ToolResponse.error(ToolResponse.INTERRUPTED, workflow.stopCause().interrupted());
        }
        // 동의는 다른 도구 호출로 풀리지 않는다 — 사람의 일로 알려 턴이 그 안내를 답으로 끝나게 한다.
        if (e instanceof McpConsentRequired) {
            return ToolResponse.error(ToolResponse.USER_ACTION_REQUIRED, e.getMessage());
        }
        // 조회 목적이 없어 받지 않은 것은 인자를 고쳐 풀리지 않는다 — 그 분류를 도구 호출에 실어 사람의 화면이 목적 창을 열게 한다.
        if (e.isToolError() && ToolResponse.INQUIRY_PURPOSE_REQUIRED.equals(e.errorCode())) {
            return ToolResponse.error(ToolResponse.INQUIRY_PURPOSE_REQUIRED,
                    e.toolText() == null ? e.getMessage() : e.toolText());
        }
        // 서버가 도구 실패로 답한 것과 서버에 닿지 못한 것을 가른다 — 모델은 앞의 것만 인자를 고쳐 다시 불러 볼 만하다.
        return ToolResponse.error(e.isToolError() ? ToolResponse.MCP_TOOL_ERROR : ToolResponse.MCP_UNAVAILABLE,
                e.getMessage());
    }

    // 승인한 답으로 다시 보낸다. 서버가 또 묻는 일(판정이 이어지는 카드)은 지원하지 않고 쓰지 않았다고 알린다.
    private String runApproved(GateWorkflow workflow, String tool, Map<String, Object> args, McpAnswer answer,
                               List<McpCallResult.Done> served) {
        try {
            McpCallResult result = upstream.call(tool, args, answer);
            if (result instanceof McpCallResult.Done done) {
                served.add(done);
                return done.text();
            }
            return ToolResponse.error(ToolResponse.CONFIRMATION_UNSUPPORTED,
                    "The tool asked for another confirmation after the person approved. Nothing more was written.");
        } catch (McpClientException e) {
            return failure(workflow, e);
        }
    }

    // 멈춘 턴의 도구 스레드는 interrupt 되어 있거나 곧 된다 — 거기서 보내면 알림이 닿기 전에 끊기므로 제 스레드에서 보낸다. 답은 기다리지
    // 않는다: 듣는 턴이 없다.
    private void closePage(String tool, Map<String, Object> args, McpCallResult.InputRequired ask) {
        ThreadContextSnapshot context = ThreadContextSnapshot.capture();
        Thread closing = new Thread(McpCall.carry(() -> {
            try (ThreadContextSnapshot.Binding bound = context.bind()) {
                decline(tool, args, ask);
            }
        }), "secret-card-close");
        closing.setDaemon(true);
        closing.start();
    }

    // 거절을 서버에 알린다 — 서버가 기록을 남기게. 실패해도 쓴 것이 없으니 거절은 그대로다. 서버가 거절에 글로 답하면 그 글을 모델에게
    // 함께 준다(다음에 무엇을 할지는 서버가 안다). 서버의 글은 결과 상한 안에서 자른다.
    private String decline(String tool, Map<String, Object> args, McpCallResult.InputRequired ask) {
        try {
            McpCallResult answered = upstream.call(tool, args, McpAnswer.decline(ask));
            if (answered instanceof McpCallResult.Done done && done.text() != null && !done.text().isBlank()) {
                String text = done.text().strip();
                return text.length() <= MAX_DECLINE_CHARS ? text : text.substring(0, MAX_DECLINE_CHARS) + "…";
            }
        } catch (RuntimeException e) {
            log.warn("the tool server could not be told that the person did not approve {}: {}", tool, e.getClass().getSimpleName());
        }
        return null;
    }

    /**
     * 사람이 카드의 칸을 채울 때 승인이 함께 보낼 값 — {@code choice} 가 있으면 {@link #actionOf} 가 고른 값, 없으면 빈 맵. 승인 하나로
     * {@code choice} 를 가를 수 없으면 null.
     */
    private static Map<String, Object> formBase(Elicitation e) {
        if (!Elicitation.FORM.equals(e.mode()) || e.message().length() > MAX_ASKED_CHARS) {
            return null;
        }
        Object props = e.requestedSchema().get("properties");
        Object choice = props instanceof Map<?, ?> m ? m.get(CHOICE_FIELD) : null;
        Map<String, Object> base = new LinkedHashMap<>();
        if (choice != null) {
            String action = actionOf(choice);
            if (action == null) {
                return null;
            }
            base.put(CHOICE_FIELD, action);
        }
        return base;
    }

    /**
     * 사람이 [승인] 했을 때 서버에 보낼 입력. 이 클라이언트가 승인·거절 둘로 물을 수 없는 틀이면 null — 승인 버튼을 세우지 않는다.
     * 물을 수 있는 것: {@code choice} 말고는 required 칸이 없고, {@code choice} 가 없거나 {@link #actionOf} 가 승인의 값을 고를 수
     * 있는 틀. 거절은 이 입력과 상관없이 MCP 의 {@code decline} 이다.
     */
    private static Map<String, Object> approvalContent(Elicitation e) {
        if (!Elicitation.FORM.equals(e.mode()) || e.message().length() > MAX_ASKED_CHARS) {
            return null;
        }
        Map<String, Object> schema = e.requestedSchema();
        Object props = schema.get("properties");
        Map<?, ?> properties = props instanceof Map<?, ?> m ? m : Map.of();
        Object required = schema.get("required");
        List<?> requiredNames = required instanceof List<?> l ? l : List.of();
        for (Object name : requiredNames) {
            if (!CHOICE_FIELD.equals(name)) {
                return null;
            }
        }
        Map<String, Object> content = new LinkedHashMap<>();
        Object choice = properties.get(CHOICE_FIELD);
        if (choice != null) {
            String action = actionOf(choice);
            if (action == null) {
                return null;
            }
            content.put(CHOICE_FIELD, action);
        }
        // 사람이 보는 것은 서버의 글과 승인·거절뿐이다 — 나머지 칸은 서버가 채워 둔 그대로, 틀을 고치지 않고 수락한 사람이 보낼 값을
        // 보낸다. 기본값이 없는 칸은 지어내지 않고 빼서, 그 칸이 꼭 있어야 하는지는 서버가 정한다.
        for (Map.Entry<?, ?> field : properties.entrySet()) {
            if (!CHOICE_FIELD.equals(field.getKey()) && field.getValue() instanceof Map<?, ?> f
                    && f.get("default") != null) {
                content.put(String.valueOf(field.getKey()), f.get("default"));
            }
        }
        return content;
    }

    /**
     * 승인이 {@code choice} 에 보낼 값. {@code approve} 가 보기에 있으면 그것. 아니면 보기가 둘이고 기본값이 그중 하나일 때 다른
     * 하나 — 서버는 아무것도 쓰지 않는 보기를 기본값으로 둔다. 그 밖(보기가 셋 이상, 기본값 없음)은 승인 하나로 가를 수 없어 null.
     */
    private static String actionOf(Object choice) {
        if (!(choice instanceof Map<?, ?> c) || !(c.get("enum") instanceof List<?> values)) {
            return null;
        }
        if (values.contains(APPROVE_CHOICE)) {
            return APPROVE_CHOICE;
        }
        // 서버의 말(merge·apply·create…)을 읽지 않는다 — 어느 서버의 낱말에도 묶이지 않게 기본값만으로 가른다. 기본값이 실은 쓰는
        // 보기였다면 승인은 아무것도 쓰지 않는 보기를 보내게 되니, 잘못 짚어도 사람이 보지 않은 쓰기는 일어나지 않는다.
        Object refusal = c.get("default");
        if (values.size() != 2 || refusal == null || !values.contains(refusal) || values.get(0).equals(values.get(1))) {
            return null;
        }
        Object action = refusal.equals(values.get(0)) ? values.get(1) : values.get(0);
        return action instanceof String s ? s : null;
    }

    // 어느 서버가 묻는지는 서버의 글이 아니라 등록에서 온다 — 서버가 제 글에서 다른 곳인 척해도 카드의 머리는 속지 않는다. 같은 도구를
    // 내는 서버가 여럿이면(운영과 시험) 이름만 보고는 어디에 쓰는지 알 수 없다.
    private String sourceOf(String tool) {
        McpClient.ToolSource source = upstream.sourceOf(tool);
        return source == null ? null : source.name() + " (" + source.host() + ")";
    }

    private ConfirmCard cardOf(String tool, Elicitation e) {
        ConfirmCard said = ConfirmCard.lines(saidBy(tool, e.message()));
        ServerCard card = ServerCard.of(e.card());
        return (card == null ? said : said.withServerCard(card)).withSource(sourceOf(tool));
    }

    /** 확정 문구 — 어느 서버인지와 서버가 선언한 글만. 선언이 비어 있으면 도구 이름(서버가 내놓은 이름)이 선언이다. */
    private List<String> summaryOf(String tool, Elicitation e) {
        return Stream.concat(Stream.ofNullable(sourceOf(tool)), saidBy(tool, e.message()).stream()).toList();
    }

    private Entry.Confirmation.Preview previewAt(CardScreens.Place place, String tool, Elicitation e) {
        return new Entry.Confirmation.Preview(place.sessionId(), place.workflowId(), place.callId(),
                e.besideScreen() == null ? null : saidBy(tool, e.besideScreen()));
    }

    private static List<String> saidBy(String tool, String message) {
        List<String> lines = message.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
        return lines.isEmpty() ? List.of(tool) : lines;
    }

    private static List<String> noteOf(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String trimmed = text.strip();
        return List.of(trimmed.length() <= MAX_NOTE_CHARS ? trimmed : trimmed.substring(0, MAX_NOTE_CHARS) + "…");
    }

    /** {@link #callBuiltIn} 이 돌려주는 결과의 글자 상한 — 넘으면 끝이 잘려 봉투가 깨지므로, 나눠 주는 도구는 이 안에서 나눈다. */
    public int maxResultChars() {
        return settings.maxResultChars();
    }

    private String cap(String result) {
        if (result == null || result.length() <= settings.maxResultChars()) {
            return result;
        }
        int omitted = result.length() - settings.maxResultChars();
        // 전체를 둘 작업 공간이 아직 없다 — 잘렸다는 것만 알린다. 모델이 더 좁게 다시 물을 수 있게 한다.
        return result.substring(0, settings.maxResultChars()) + "\n[truncated: " + omitted + " of " + result.length()
                + " characters omitted. Ask for less data (a narrower query or fewer rows) to see the rest.]";
    }

    private void audit(GateWorkflow workflow, AuditEntry.Action action, String tool, String confirmationId, String code,
                       Integer argBytes, Integer resultBytes) {
        audit(null, workflow.workflowId(), action, tool, confirmationId, code, argBytes, resultBytes);
    }

    // 호출의 첫 줄(TOOL_CALL)은 보내기 전이라 token 의 jti 가 아직 없다 — 결과 줄이 든다.
    private void audit(McpCall call, String workflowId, AuditEntry.Action action, String tool, String confirmationId,
                       String code, Integer argBytes, Integer resultBytes) {
        audit.record(line(call, workflowId, action, tool, confirmationId, code, argBytes, resultBytes));
    }

    private AuditEntry line(McpCall call, String workflowId, AuditEntry.Action action, String tool, String confirmationId,
                            String code, Integer argBytes, Integer resultBytes) {
        return new AuditEntry(Instant.now(clock), sessionId, workflowId, owner, action, tool, confirmationId, code, argBytes,
                resultBytes, app, call == null ? null : call.tokenId(), call == null ? null : call.id());
    }

    private void restore(Ground outer) {
        if (outer == null) {
            ground.remove();
        } else {
            ground.set(outer);
        }
    }

    // 확인을 세우는 자리는 모두 여기를 지난다 — 그 호출의 결과 줄이 사람이 정한 것으로 남는다.
    private ConfirmationBroker.Ended put(GateWorkflow workflow, String tool, ConfirmCard card, List<String> modelNote,
                                         AuditEntry.Basis because) {
        ConfirmationBroker.Ended ended;
        try (ThreadContextSnapshot.Binding person = PersonWait.started()) {
            ended = broker.await(workflow, sessionId, owner, tool, card, modelNote, because);
        }
        Ground mine = ground.get();
        if (mine != null) {
            mine.decided();
        }
        return ended;
    }

    /** 호출 하나가 무엇에 따라 돌았거나 막혔는가 — 그 호출의 결과 줄에 남는다(BND-I5). */
    private static final class Ground {

        private AuditEntry.Basis basis = AuditEntry.Basis.RULE;
        private boolean blocked;
        // Group 이 먼저 묻게 해 사람이 승인한 내장 도구 — 그 도구가 남기는 결과 줄도 사람이 정한 것이다. 없으면 null.
        private String asked;

        void stopped(AuditEntry.Basis by) {
            basis = by;
            blocked = true;
        }

        void decided() {
            basis = AuditEntry.Basis.PERSON;
        }

        AuditEntry on(AuditEntry line) {
            return blocked ? line.blockedBy(basis) : line.because(basis);
        }
    }

    private static int jsonBytes(Map<String, Object> args) {
        try {
            return JsonMappers.DEFAULT.writeValueAsBytes(args).length;
        } catch (Exception e) {
            return -1;
        }
    }
}
