package com.daquv.quviagent.relay;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.AttachedServers;

/**
 * 릴레이 — agent 프로세스 하나가 가지는 게이트의 부품들(쓰기 확인 대기소·턴 토큰 장부·감사)을 묶는다. 오케스트레이터는 도구를 이
 * 릴레이로만 만난다: 자체 루프는 {@link #gate} 의 게이트를 직접 쓰고, 다른 오케스트레이터는 {@link #openWorkflow} 의 턴 토큰으로
 * {@link RelayFace} 에 붙으며 둘 다 같은 {@link ToolGate} 클래스를 지난다.
 */
public final class Relay {

    private final RelaySettings settings;
    private final Clock clock;
    private final ConsentNotices consentNotices;
    private final AuditLog audit;
    private final ConfirmationBroker broker;
    private final WorkflowTokens tokens;
    private volatile PurposeCarrier purposes = PurposeCarrier.NONE;
    private volatile TurnTokens turnTokens;
    private volatile Supplier<Duration> callLimit = () -> Duration.ZERO;
    private volatile CardScreens cardScreens;
    private volatile PcFileReads pcFileReads = PcFileReads.NONE;
    private volatile OpenableAddresses openableAddresses = OpenableAddresses.NONE;

    public Relay(RelaySettings settings, Clock clock, AuditLog audit) {
        this(settings, clock, audit, new InMemoryWorkflowTokenStore());
    }

    /** @param tokenStore 턴 토큰 해시의 저장소. 이중화 배포는 모든 인스턴스가 보는 구현을 준다 */
    public Relay(RelaySettings settings, Clock clock, AuditLog audit, WorkflowTokenStore tokenStore) {
        this(settings, clock, audit, tokenStore, null);
    }

    /** @param broker 확인 대기소. null 이면 이 프로세스의 메모리에 둔다 — 이중화 배포는 DB 의 것을 준다 */
    Relay(RelaySettings settings, Clock clock, AuditLog audit, WorkflowTokenStore tokenStore, ConfirmationBroker broker) {
        this.settings = settings == null ? RelaySettings.DEFAULT : settings;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.consentNotices = new ConsentNotices(this.clock);
        this.audit = audit == null ? new LoggingAuditLog() : audit;
        this.broker = broker != null ? broker : new InMemoryConfirmationBroker(this.clock, this.settings, this.audit);
        this.tokens = new WorkflowTokens(tokenStore, this.clock, this.settings);
    }

    public Relay() {
        this(RelaySettings.DEFAULT, Clock.systemUTC(), new LoggingAuditLog());
    }

    /**
     * 한 사람의 한 대화가 도구를 부르는 문. {@code upstream} 이 그 사람의 quvi 토큰을 들고 있다.
     *
     * @param owner 대화 소유자 — 쓰기 확인은 이 사람의 결정만 받는다. null 이면 어떤 결정도 받지 않는다
     */
    public ToolGate gate(String owner, String sessionId, McpClient upstream) {
        ToolGate gate = new ToolGate(upstream, owner, sessionId, broker, audit, settings, clock);
        gate.purposes(purposes);
        gate.consentNotices(consentNotices);
        gate.cardScreens(cardScreens);
        gate.pcFileReads(pcFileReads);
        gate.openableAddresses(openableAddresses);
        return gate;
    }

    /** 모델의 턴이 부르는 도구의 호출에 그 턴을 알리는 값을 싣는 곳 — 정하지 않으면 싣지 않는다. */
    public void turnTokens(TurnTokens turnTokens) {
        this.turnTokens = turnTokens;
    }

    /**
     * 모델의 턴이 붙은 서버를 부를 때 요청 하나의 답을 기다리는 한도 — 턴의 문을 지을 때 읽는다. 0 이거나 정하지 않으면 한도가 없다.
     * 자체 루프는 도구 호출 전체를 따로 재지만, 다른 오케스트레이터의 호출을 재는 것은 이것뿐이다.
     */
    public void callLimit(Supplier<Duration> callLimit) {
        this.callLimit = callLimit;
    }

    /** 대화가 PC 파일을 읽었는지 묻는 곳 — 정하지 않으면 어느 대화도 읽지 않은 것이다. */
    public void pcFileReads(PcFileReads pcFileReads) {
        this.pcFileReads = pcFileReads == null ? PcFileReads.NONE : pcFileReads;
    }

    /** PC 파일을 읽은 대화가 묻지 않고 여는 주소를 아는 곳 — 정하지 않으면 주소마다 묻는다. */
    public void openableAddresses(OpenableAddresses openableAddresses) {
        this.openableAddresses = openableAddresses == null ? OpenableAddresses.NONE : openableAddresses;
    }

    /** 서버가 물음과 함께 낸 화면을 두는 곳 — 정하지 않으면 카드에 서버의 글만 선다. */
    public void cardScreens(CardScreens cardScreens) {
        this.cardScreens = cardScreens;
    }

    /** 모델의 호출과 사람이 화면에서 낸 조회에, 그 사람이 고른 조회 목적을 싣는 곳 — 정하지 않으면 싣지 않는다. */
    public void purposes(PurposeCarrier purposes) {
        this.purposes = purposes == null ? PurposeCarrier.NONE : purposes;
    }

    /** {@link #gate} 에 그 턴의 사람에게 적용되는 Group 이 도구에 건 것을 얹는다. */
    public ToolGate gate(String owner, String sessionId, McpClient upstream, ToolRules rules) {
        return gate(owner, sessionId, upstream, rules, null);
    }

    /**
     * {@link #gate(String, String, McpClient, ToolRules)} 에 그 턴의 작업 공간을 얹는다.
     *
     * @param files 작업 공간 주인의 턴에만 준다. null 이면 도구가 내준 파일을 들이지 않고 작업 공간 참조를 거절한다
     */
    public ToolGate gate(String owner, String sessionId, McpClient upstream, ToolRules rules, ToolFiles files) {
        ToolGate gate = new ToolGate(upstream, owner, sessionId, broker, audit, settings, clock);
        gate.purposes(purposes);
        gate.consentNotices(consentNotices);
        gate.cardScreens(cardScreens);
        gate.pcFileReads(pcFileReads);
        gate.openableAddresses(openableAddresses);
        gate.rules(rules);
        gate.files(files);
        gate.turnTokens(turnTokens);
        gate.callLimit(callLimit.get());
        return gate;
    }

    /**
     * 한 사람이 화면에서 여는 읽기의 문 — 모델의 턴 밖에서 그 사람의 토큰으로 quvi-data 를 부른다. 쓰기 확인은 받지 않는다.
     *
     * @param listed 그 서버의 주소 칸에 적은 서버 모두({@link McpServer#listed})
     * @param token  그 사람의 quvi 토큰. 부를 때마다 읽는다
     */
    public ToolGate reader(String person, String sessionId, List<URI> listed, Supplier<String> token) {
        return new ToolGate(HttpMcpClient.stateless(null, listed, token, null), person, sessionId, broker, audit, settings, clock);
    }

    /**
     * {@link #reader(String, String, List, Supplier)} 를 등록한 서버 모두에 — 도구는 그것을 낸 서버로 간다.
     *
     * @param token 서버 → 그 서버에만 닿는 그 사람의 토큰. 요청마다 읽는다
     * @param route PC 를 거쳐야 닿는 서버로 가는 이 대화의 길. null 이면 그 서버는 뺀다
     */
    public ToolGate reader(String person, String sessionId, AttachedServers servers,
                           Function<McpServer, Supplier<String>> token, PcRoute route) {
        ToolGate gate = new ToolGate(servers.client(token, route), person, sessionId, broker, audit, settings, clock);
        gate.purposes(purposes);
        gate.cardScreens(cardScreens);
        return gate;
    }

    /**
     * 앱이 사람의 권한으로 MCP 서버 하나를 부르는 문 — 대화 밖에서 그 사람의 토큰으로 부르고, 감사 줄마다 앱을 남긴다. 쓰기 확인은
     * 이 문이 기다리지 않는다({@link ToolGate#callForApp}).
     *
     * @param token 그 서버에만 닿는 그 사람의 토큰. 요청마다 읽는다
     */
    public ToolGate forApp(String person, String app, List<URI> listed, Supplier<String> token) {
        return new ToolGate(HttpMcpClient.stateless(null, listed, token, null), person, null, broker, audit, settings, clock, app);
    }

    /** 다른 MCP 클라이언트에서 온 호출 하나의 문 — 붙은 서버가 없고, 쓰기는 {@code confirmation} 이 그쪽 사람에게 묻게 한다. */
    public ToolGate forClient(String person, ClientConfirmation confirmation, ToolRules rules) {
        ToolGate gate = new ToolGate(McpClient.none(), person, null, confirmation, audit, settings, clock);
        gate.rules(rules);
        return gate;
    }

    /** 쓰기 확인에 대한 사람의 결정을 전한다. {@code decider} 가 대화 소유자와 같아야 받는다. */
    public DecisionResult decide(String confirmationId, Decision decision, String decider) {
        return broker.decide(confirmationId, decision, decider, CardSecrets.NONE);
    }

    /** 기다리는 카드에서 {@code person} 이 바꿀 수 있는 값 — 그 사람의 카드가 아니거나 이 프로세스의 것이 아니면 비어 있다. */
    public Optional<CardEdits> edits(String confirmationId, String person) {
        return broker.edits(confirmationId, person);
    }

    /** @param secrets 카드의 비밀 칸에 사람이 쳐 넣은 값 — 대기 중인 도구에만 가고 어디에도 쓰이지 않는다 */
    public DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets) {
        return broker.decide(confirmationId, decision, decider, secrets);
    }

    /** @param content 카드의 form 칸에 사람이 채운 값 — 카드의 틀로 따져 대기 중인 도구에만 간다 */
    public DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets,
                                 Map<String, Object> content) {
        return broker.decide(confirmationId, decision, decider, secrets, content);
    }

    /** @param text 메시지 카드의 본문을 사람이 고쳤으면 그 글 */
    public DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets,
                                 Map<String, Object> content, String text) {
        return broker.decide(confirmationId, decision, decider, secrets, content, text);
    }

    /** 이 턴의 일회용 토큰을 낸다 — 오케스트레이터에 줄 설정에는 이 토큰만 들어간다. */
    public WorkflowGrant openWorkflow(String owner, String sessionId, GateWorkflow workflow, ToolGate gate) {
        return tokens.issue(new WorkflowBinding(owner, sessionId, workflow.workflowId(), gate, workflow));
    }

    /** {@link #openWorkflow(String, String, GateWorkflow, ToolGate)} 에 quring 에만 있는 도구를 얹는다 — 릴레이가 붙은 서버의 도구와 함께 낸다. */
    public WorkflowGrant openWorkflow(String owner, String sessionId, GateWorkflow workflow, ToolGate gate,
                                      BuiltinTools builtins) {
        return tokens.issue(new WorkflowBinding(owner, sessionId, workflow.workflowId(), gate, workflow, builtins));
    }

    /**
     * 턴이 끝났고 오케스트레이터는 아직 이 토큰으로 붙어 있다 — 다음 턴에 묶일({@link #resumeWorkflow}) 때까지 이 토큰으로는 아무것도
     * 전달하지 않는다.
     */
    public void restWorkflow(String workflowId) {
        tokens.rest(workflowId);
    }

    /**
     * 쉬는 토큰을 오케스트레이터가 스스로 연 턴에 묶는다 — 값은 그대로이고 게이트는 그 턴의 것이다(AGH-A6).
     *
     * @param workflowId 토큰을 낼 때의 이름
     * @param next 그 턴의 묶임. 그 턴의 첫 요청이 올 때 짓는다
     */
    public void resumeWorkflow(String workflowId, Supplier<WorkflowBinding> next) {
        tokens.rebind(workflowId, next);
    }

    /** 이 토큰에서 손을 뗀다 — 토큰은 살아 있고, 턴을 이어받는 프로세스가 {@link #takeOverWorkflows} 로 쥔다. */
    public void leaveWorkflow(String workflowId) {
        tokens.leave(workflowId);
    }

    /**
     * 다른 프로세스가 돌리던 턴의 토큰들을 이어 쥔다 — 오케스트레이터는 도는 턴에서 토큰을 바꾸지 않으므로 값은 그대로다. 그 프로세스가 먼저
     * {@link #leaveWorkflow} 했거나 죽었어야 한다.
     *
     * @param binding 토큰을 낼 때의 이름 → 이어받은 턴의 묶임. 그 토큰의 첫 요청이 올 때 짓는다
     * @return 이어 쥔 토큰들의 이름
     */
    public List<String> takeOverWorkflows(String sessionId, AgentInstance from, Function<String, WorkflowBinding> binding) {
        return tokens.takeOver(sessionId, from, binding);
    }

    /** 이 토큰을 모르는 것으로 만든다. */
    public void closeWorkflow(String workflowId) {
        tokens.revokeWorkflow(workflowId);
    }

    /** 이 인스턴스가 내지 않은 턴 토큰을 낸 프로세스. 여기서 냈거나 모르면 빈 값. */
    Optional<AgentInstance> holder(String token) {
        return tokens.holder(token);
    }

    void renewHeld() {
        tokens.renewHeld();
    }

    WorkflowTokens.Resolution resolve(String token) {
        return tokens.resolve(token);
    }

    /**
     * 오케스트레이터에 주는 MCP 설정 — 고정 주소와 이 턴의 토큰뿐이다.
     */
    public static Map<String, Object> engineConfig(URI address, WorkflowGrant grant) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("type", "http");
        config.put("url", address.toString());
        config.put("headers", Map.of("Authorization", "Bearer " + grant.token()));
        return config;
    }
}
