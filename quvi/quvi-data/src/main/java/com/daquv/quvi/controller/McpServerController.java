package com.daquv.quvi.controller;

import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.PersonUiLanguage;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.mcp.server.McpStarterQuestionPrompts;
import com.daquv.quvi.service.mcp.server.McpEvalToolService;
import com.daquv.quvi.service.mcp.server.McpBotToolResults;
import com.daquv.quvi.service.mcp.server.McpBranchRead;
import com.daquv.quvi.service.mcp.server.McpCustomContext;
import com.daquv.quvi.service.mcp.server.McpDecodingRules;
import com.daquv.quvi.service.mcp.server.McpEventMethods;
import com.daquv.quvi.service.mcp.server.McpComponentResources;
import com.daquv.quvi.service.mcp.server.McpExportFiles;
import com.daquv.quvi.service.mcp.server.McpDataToolRouter;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSkillsResponder;
import com.daquv.quvi.service.mcp.server.McpOneDoorTools;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.McpServerPromptService;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog;
import com.daquv.quvi.service.mcp.server.McpPersonDecision;
import com.daquv.quvi.service.mcp.server.McpPersonReach;
import com.daquv.quvi.service.mcp.server.McpVocCatalog;
import com.daquv.quvi.service.mcp.server.McpServerToolService;
import com.daquv.quvi.service.mcp.server.McpStatelessHandles;
import com.daquv.quvi.service.mcp.server.McpStatelessProtocol;
import com.daquv.quvi.service.mcp.server.McpToolCalls;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.mcpevent.McpEventException;
import com.daquv.quvi.service.sl.manifest.SemanticLayerAddress;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthTokens;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * MCP 정방향 서버 — control-plane 의 JSON-RPC 2.0 엔드포인트.
 *
 * <p>외부 frontier agent(claude code 등)가 quvi-data 의 관리 tool 을 표준 MCP 로 소비한다
 * ("판단은 밖, 조작은 안"). transport = streamable HTTP — 요청은 JSON-RPC over POST, 서버→클라이언트
 * 채널은 GET SSE({@link #openStream}). SDK 미채택 — client 미러({@code HttpMcpToolClient})의 envelope 을
 * 방향만 반전.
 *
 * <p><b>한 endpoint 가 두 revision 을 함께 받는다</b> — 어느 쪽인지는 요청마다 정한다({@link McpStatelessProtocol#isStateless}).
 * {@code initialize} 로 여는 revision 은 {@code Mcp-Session-Id} 가 상태를 찾고, session 없는 revision 은 매 요청이 access
 * token 을 싣고 이어 갈 것은 tool 인자의 handle 이 싣는다({@link #stateless}). 둘은 카탈로그·Branch 규칙을 같은 코드로 지난다.
 *
 * <p><b>{@code tools.listChanged} 를 광고하지 않는다</b> — 목록은 바뀐다(배선·외부 MCP Server 의 tool·Tool Policy)
 * 그러나 받는 stream 은 keepalive 만 싣는 빈 채널이라 그 알림을 실어 보낼 길이 없다. client 는 연결할 때 목록을 다시 읽는다.
 * 없는 능력을 광고하면 client 가 오지 않을 알림을 기다린다.
 *
 * <p>session 종료 {@code DELETE} 는 두지 않는다(스펙상 405 허용) — 전 seam GET/POST only 규약. session 은
 * {@link McpSessionStore} 의 TTL 로 회수된다.
 *
 * <p><b>두 경로가 문 하나다</b>({@link McpSurface#ONE}) — {@code /mcp/data}·{@code /mcp}. 표면은
 * {@code initialize} 때 session 에 각인되고, 다른 표면의 session id 는 404 다. chat 의 Orchestrator 와 URL 로 Branch 를 읽는
 * 연결만 데이터 표면({@link McpSurface#DATA})에 선다.
 *
 * <p>인증: 사람이 직접 동의해 client 에 내준 OAuth access token({@code Authorization: Bearer qvo.…})이 신원이다 — 위임 헤더로 사람을
 * 대신 세우는 길은 없다. {@code initialize} 가 그 사람을 session 에 pin 하고, 이후 호출도 매번 token 을 싣는다. 문 전체를 막는 역할
 * 바닥은 없다 — operator tools 는 도구마다 그 사람의 역할로 걸러진다. 정방향 경로는 SecurityConfig 에서 permitAll — 컨트롤러가 self-guard 하여
 * 인증 실패는 401({@code WWW-Authenticate} 가 authorization server 를 가리킨다), 미상/만료 session 은
 * 404(재-initialize 유도)로 구분한다.
 *
 * <p>branch: {@code initialize} 가 신원 pin 에 이어 <b>branch 도 1회 pin</b> 한다
 * ({@link #pinInitialBranch}) — 출처는 <b>MCP 채널 자신의 포인터</b>이지 운영자의 TUI session 이 아니다.
 * 이후 {@code tools/call} 도 운영자 session 을 보지 않으므로, 운영자가 TUI 에서 branch 를 바꿔도 이 session 의
 * target 은 움직이지 않는다. 반대로 MCP session 이 죽고 재접속해도(유휴 TTL·client 재시작·서버 재기동)
 * 같은 포인터를 다시 읽어 <b>직전 작업 branch 를 이어받는다</b> — MCP session 은 프로토콜상 언제든 죽을 수
 * 있으므로 연속성을 session 에 기대면 안 된다.
 *
 * <p>branch 의 <b>사람 쪽 창구는 prompt</b>({@code prompts/list}·{@code prompts/get},
 * {@link McpServerPromptService})다 — client 가 슬래시 커맨드로 노출하므로 TUI 의 {@code /branch} 가
 * 그대로 건너온다. agent 의 tool 카탈로그에는 branch 관리 tool 을 두지 않는다.
 */
@Slf4j
@RestController
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpServerController {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String METHOD_INITIALIZE = "initialize";
    static final String SKILLS_EXTENSION = "io.modelcontextprotocol/skills";

    private final McpOAuthServer oauthServer;
    private final McpCustomContext customContext;
    private final McpDataToolRouter dataTools;
    private final McpSessionStore sessionStore;
    private final McpStatelessHandles handles;
    private final McpEventMethods eventMethods;
    private final McpServerStreamStore streamStore;
    private final SettingService settingService;
    private final McpServerToolService toolService;
    private final McpPersonDecision personDecision;
    private final McpServerPromptService promptService;
    private final BranchContextService branchContextService;
    private final AuditLogService auditLogService;
    private final GuardrailService guardrailService;
    private final ObjectProvider<BuildProperties> buildProperties;
    // 아래 셋은 MCP 서버를 켠 배포에 늘 있다 — 손으로 조립한 test 처럼 없으면 Eval 도구가 목록에도 호출에도 없고, 운영자 표면의 응답에
    // 구조가 실리지 않으며, resources/read 는 skill 만 읽는다.
    private McpEvalToolService evalTools;
    private McpBotToolResults botToolResults;
    private McpExportFiles exportFiles;
    private McpComponentResources componentResources;
    private McpDecodingRules decodingRules;
    // 이 controller 와 같은 조건으로 서서 늘 있다 — 손으로 조립한 test 만 비울 수 있고, 그 test 는 Branch 를 단 URL 을 보내지 않는다.
    private McpBranchRead branchRead;

    // MCP 서버를 켠 배포에 늘 있다 — 손으로 조립한 test 처럼 없으면 카드의 말은 영어다.
    private PersonUiLanguage personUiLanguage;

    @Autowired(required = false)
    void setPersonUiLanguage(PersonUiLanguage personUiLanguage) {
        this.personUiLanguage = personUiLanguage;
    }

    private UiLanguage accountLanguage(String userId) {
        return personUiLanguage == null ? null : personUiLanguage.of(userId);
    }

    @Autowired
    void setBranchRead(McpBranchRead branchRead) {
        this.branchRead = branchRead;
    }

    @Autowired(required = false)
    void setExportFiles(McpExportFiles exportFiles) {
        this.exportFiles = exportFiles;
    }

    @Autowired(required = false)
    void setDecodingRules(McpDecodingRules decodingRules) {
        this.decodingRules = decodingRules;
    }

    // Semantic Layer 구성요소 주소를 켠 배포에만 있다 — 없으면 resources/* 의 답은 이 자리가 없던 때와 같다.
    @Autowired(required = false)
    void setComponentResources(McpComponentResources componentResources) {
        this.componentResources = componentResources;
    }

    @Autowired(required = false)
    void setEvalTools(McpEvalToolService evalTools) {
        this.evalTools = evalTools;
    }

    @Autowired(required = false)
    void setBotToolResults(McpBotToolResults botToolResults) {
        this.botToolResults = botToolResults;
    }

    // MCP 서버를 켠 배포에 늘 있다 — 손으로 조립한 test 처럼 없으면 데이터 표면의 prompts 는 빈 목록이다.
    private McpStarterQuestionPrompts starterPrompts;

    @Autowired(required = false)
    void setStarterPrompts(McpStarterQuestionPrompts starterPrompts) {
        this.starterPrompts = starterPrompts;
    }

    /**
     * 문 하나. {@code /mcp} 는 표면이 둘이던 시절의 <b>별칭</b>이다 — redirect 가 아니라
     * 같은 핸들러 매핑인 것이 요점이며, 이유는 {@link McpServer#ENDPOINT_LEGACY} 참조.
     */
    @PostMapping({McpServer.ENDPOINT_DATA, McpServer.ENDPOINT_LEGACY})
    public ResponseEntity<?> door(@RequestBody(required = false) JsonNode request,
                                  HttpServletRequest servletRequest) {
        return handle(doorOf(servletRequest), request, servletRequest);
    }

    /**
     * 서버→클라이언트 수신 스트림. session 스코프이며(미상/만료 session 은 404), 여는 것 자체가 표면 검증을
     * 거친다.
     *
     * <p>답마다 client 에게 지시하는 행동이 다르다 — 채널이 꺼진 배포는 <b>405</b>(POST 만으로
     * 계속 쓴다), 신원 없음은 <b>401</b>(token 을 다시 받는다), session 미상은 <b>404</b>(재-{@code initialize}), 그 외 <b>200</b>.
     * 지금 이 스트림으로 보내는 건 keepalive 뿐이다.
     */
    @GetMapping({McpServer.ENDPOINT_DATA, McpServer.ENDPOINT_LEGACY})
    public ResponseEntity<?> doorStream(HttpServletRequest servletRequest) {
        return openStream(doorOf(servletRequest), servletRequest);
    }

    // chat 의 Orchestrator(첫 당사자)는 데이터 표면에 선다 — 그 자리의 도구는 Orchestrator node 의 배선이 정하고,
    // 대화 화면은 확인 카드를 그리지 않는다. URL 로 Branch 를 읽는 연결도 데이터 표면이다 — 그 연결은 답하는 agent 의 것이라
    // agent 의 도구(Eval 도구 포함)와 사람이 옮기는 Branch pin 을 싣지 않는다.
    private static McpSurface doorOf(HttpServletRequest req) {
        return isFirstParty(req) || McpBranchRead.namesBranch(req) ? McpSurface.DATA : McpSurface.ONE;
    }

    /**
     * <b>실패는 body 없이 status 로만 답한다.</b> client 는 이 요청에 {@code Accept: text/event-stream}
     * 만 싣는데(스트림을 여는 요청이므로) 여기서 JSON 에러 envelope 를 돌려주면 content negotiation 이
     * 실패해 <b>406 이 나간다</b> — client 가 session 만료를 알아채고 재-{@code initialize} 하는 신호인 404 가
     * 406 에 가려져 자가 치유가 통째로 깨진다. 스트림 개시 실패에 설명 body 는 어차피 쓸모가 없다.
     */
    private ResponseEntity<?> openStream(McpSurface surface, HttpServletRequest req) {
        if (!streamStore.isEnabled() || McpServer.declaresStatelessVersion(req)) {
            // 스펙이 규정한 "이 엔드포인트는 SSE 를 제공하지 않는다" 의 표현이다 — client 는 POST 만으로
            // 계속 쓴다. 404 로 답하면 client 가 session 만료로 읽고 재-initialize 를 무한히 돈다.
            // session 없는 revision 에는 GET 스트림 자체가 없다 — 그 revision 이 정한 답도 405 다.
            return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
        }
        // GET 도 이 요청의 token 이 신원이다 — session id 만 쥔 요청이 스트림을 열거나 session 시계를 돌리지
        // 못하게 session 조회보다 먼저 막는다. token 의 사람과 session 의 사람이 다르면 필터가 신원을 세우지 않아 여기서 걸린다.
        if (AuthContext.getCurrentUserIdOrNull() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.WWW_AUTHENTICATE, challengeOf(surface, req))
                    .build();
        }
        String sessionId = req.getHeader(McpServer.SESSION_HEADER);
        String versionHeader = req.getHeader(McpServer.HEADER_PROTOCOL_VERSION);
        if (!McpServer.acceptsSessionVersionHeader(versionHeader)) {
            McpSession known = sessionStore.peek(sessionId).orElse(null);
            log.warn("MCP forward: 지원하지 않는 프로토콜 version 요청 (method=GET stream, 헤더={}, session 협상값={})",
                    versionHeader, known == null ? "(session 미상)" : known.getNegotiatedProtocolVersion());
            return ResponseEntity.badRequest().build();
        }
        McpSession session = sessionOf(surface, req);
        if (session == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        return sse().body(streamStore.open(session));
    }

    // 완결되지 않는 스트림을 앞단이 모으면 멈춘 것처럼 보인다 — quvi-data 에 바로 닿는 MCP 클라이언트(quvi 단독 배포)도 같으므로
    // 앱이 직접 버퍼링을 끄라고 신호한다. 콘솔 SSE(QuviBotSseTransportController)와 같은 두 header 다.
    private static ResponseEntity.BodyBuilder sse() {
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header("X-Accel-Buffering", "no")
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform");
    }

    private ResponseEntity<?> handle(McpSurface surface, JsonNode request,
                                     HttpServletRequest servletRequest) {
        if (request == null || !request.hasNonNull("method")) {
            return ResponseEntity.badRequest()
                    .body(errorEnvelope(null, McpServer.ERR_INVALID_REQUEST, "invalid JSON-RPC request"));
        }
        String method = request.path("method").asText();
        JsonNode id = request.get("id"); // notification 이면 없음
        if (McpStatelessProtocol.isStateless(method, request,
                servletRequest.getHeader(McpServer.HEADER_PROTOCOL_VERSION))) {
            return stateless(surface, method, id, request, servletRequest);
        }
        // 매 요청의 token 이 신원이다(MCP 인가: 모든 HTTP 요청에 token). ping·notifications 도 예외가 아니다 —
        // client 는 401 의 WWW-Authenticate 로 authorization server 를 찾는다.
        if (!METHOD_INITIALIZE.equals(method) && AuthContext.getCurrentUserIdOrNull() == null) {
            return unauthorized(surface, id, servletRequest);
        }
        // version 헤더는 initialize 를 뺀 호출마다 보되, session 행(미상 404·Channel key 401)보다 뒤에 잰다 —
        // 그 거절이 client 를 재-initialize 로 보내므로 version 400 이 먼저 나가면 가려진다. initialize 는 version 을
        // "정하는" 자리라 게이트 밖이다 — 협상 전에 헤더로 문을 잠그면 자기 version 을 실어 보내는 client 가 아래
        // 협상 코드에 닿지도 못하고 400 을 받는다. 헤더 규약은 "initialize 이후 모든 요청"의 것이지 initialize 자신의 것이 아니다.
        switch (method) {
            case METHOD_INITIALIZE:
                return initialize(surface, id, request, servletRequest);
            case "notifications/initialized": {
                // 알림(응답 불요) — 202 no body.
                ResponseEntity<?> rejected = touchSession(surface, servletRequest, id, method);
                return rejected != null ? rejected : ResponseEntity.accepted().build();
            }
            case "ping": {
                ResponseEntity<?> rejected = touchSession(surface, servletRequest, id, method);
                return rejected != null ? rejected
                        : ResponseEntity.ok(resultEnvelope(id, MAPPER.createObjectNode()));
            }
            default:
                return sessionScoped(surface, method, id, request, servletRequest);
        }
    }

    /**
     * {@code MCP-Protocol-Version} 헤더 검증 — <b>{@code initialize} 이후 요청 전용</b>. session 거절(404·401) 뒤에 부른다.
     * <b>헤더가 없으면 통과</b>한다 — 헤더 자체가 2025-06-18 에 도입돼서, 안 보내는 client 는 그 이전
     * version 으로 간주하는 것이 스펙의 규정이다. 없다고 거절하면 옛 version client 가 전부 끊긴다.
     *
     * <p>거절 로그에 session 의 협상값을 함께 싣는다 — 이 400 의 실제 원인은 대개 "client 가 협상 결과
     * 대신 자기 version 을 계속 싣는다"이고, 그 판별에 필요한 두 값이 로그 한 줄에 없으면 재현에
     * curl 사파리가 필요해진다.
     *
     * @return 거절 응답, 통과면 null
     */
    private ResponseEntity<?> validateProtocolVersion(HttpServletRequest req, JsonNode id, String method) {
        String header = req.getHeader(McpServer.HEADER_PROTOCOL_VERSION);
        if (McpServer.acceptsSessionVersionHeader(header)) {
            return null;
        }
        McpSession session = sessionStore.peek(req.getHeader(McpServer.SESSION_HEADER)).orElse(null);
        log.warn("MCP forward: 지원하지 않는 프로토콜 version 요청 (method={}, 헤더={}, session 협상값={}, userId={})",
                method, header,
                session == null ? "(session 미상)" : session.getNegotiatedProtocolVersion(),
                session == null ? "(session 미상)" : session.getUserId());
        return ResponseEntity.badRequest().body(errorEnvelope(id, McpStatelessProtocol.unsupportedVersion(header)));
    }

    // ── initialize: 인증 → session 발급 ──────────────────────────────────────────
    private ResponseEntity<?> initialize(McpSurface surface, JsonNode id, JsonNode request,
                                         HttpServletRequest req) {
        String bearer = McpServer.bearerOf(req);
        if (!(McpOAuthTokens.looksLikeOurs(bearer)
                || req.getAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY) != null
                || req.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN) != null)) {
            // access token 하나만 받는다 — 위임 헤더(api key + X-Quvi-User-Id)는 받지 않는다. 401 의 WWW-Authenticate 가
            // client 를 authorization server 로 보낸다.
            return unauthorized(surface, id, req);
        }
        // access token(QUVI 발급이거나 신뢰하는 외부 발급자의 JWT) — 신원은 필터(McpOAuthAuthenticationStrategy)가 이미 세웠다.
        // 접두만 보면 외부 JWT 가 이 경로를 못 타고 위 401 로 떨어진다.
        String userId = AuthContext.getCurrentUserIdOrNull();
        if (userId == null) {
            log.warn("MCP forward initialize: access token 이 맞지 않는다 (surface={})", surface);
            // 공통 입구는 MCP 경로를 빼므로 막힌 login 도 여기서 남긴다. token 이 댄 사람이 있으면 그 이름으로, 읽히지도
            // 않은 token 이면 누구인지 모른 채로.
            Object refused = req.getAttribute(McpOAuthAuthenticationStrategy.ATTR_REFUSED_USER);
            auditLogService.recordAs(refused instanceof String refusedUserId ? refusedUserId : null,
                    AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_MCP, false,
                    refused != null ? "account unavailable" : "invalid token", null);
            return unauthorized(surface, id, req);
        }
        McpBranchRead.Resolution read = readBranchOf(userId, req);
        if (read.refusal() != null) {
            return connectionRefused(id, METHOD_INITIALIZE, userId, read.refusal());
        }
        McpSession session = openSession(surface, userId);
        if (session == null) {
            return branchPinFailed(id);
        }
        session.readBranch(read.pin(), McpBranchRead.requested(req));

        ObjectNode result = MAPPER.createObjectNode();
        String requested = request == null ? null
                : request.path("params").path("protocolVersion").asText(null);
        String negotiated = McpServer.negotiateSessionVersion(requested);
        if (requested != null && !requested.equals(negotiated)) {
            log.info("MCP forward 프로토콜 version 협상: 요청={} → 제시={}", requested, negotiated);
        }
        session.setNegotiatedProtocolVersion(negotiated);
        session.setClientInfo(McpSession.ClientInfo.of(request == null ? null : request.path("params").get("clientInfo")));
        result.put("protocolVersion", negotiated);
        result.set("capabilities", capabilitiesOf(surface));
        result.put("instructions", instructionsOf(surface, session.getUserId(), session));
        result.set("serverInfo", serverInfoOf(surface));
        pointToDecodingRules(surface, result);

        return ResponseEntity.ok()
                .header(McpServer.SESSION_HEADER, sessionStore.nameFor(session))
                .body(resultEnvelope(id, result));
    }

    private ObjectNode capabilitiesOf(McpSurface surface) {
        ObjectNode capabilities = MAPPER.createObjectNode();
        capabilities.set("tools", MAPPER.createObjectNode());
        // Branch 표면은 /branch 를, 데이터를 내는 표면은 그 사람의 Starter Question 을 prompt 로 낸다 — 모든 표면이 prompt 를 갖는다.
        capabilities.set("prompts", MAPPER.createObjectNode());
        // Skills 확장(SEP-2640) — custom skill 을 skill:// 자원으로 낸다. 확장을 선언하면 resources 도 선언해야 한다.
        capabilities.set("resources", MAPPER.createObjectNode());
        ObjectNode extensions = MAPPER.createObjectNode();
        extensions.set(SKILLS_EXTENSION, MAPPER.createObjectNode());
        capabilities.set("extensions", extensions);
        return capabilities;
    }

    // 그 사람의 신원과 그 자리의 custom memory 를 instructions 끝에 — host 가 이것을 system prompt 에 넣는다.
    private String instructionsOf(McpSurface surface, String userId, McpSession session) {
        return customContext.instructionsOf(surface, userId, session);
    }

    private ObjectNode serverInfoOf(McpSurface surface) {
        ObjectNode serverInfo = MAPPER.createObjectNode();
        serverInfo.put("name", surface.getServerName());
        BuildProperties bp = buildProperties.getIfAvailable();
        serverInfo.put("version", bp != null ? bp.getVersion() : "dev");
        return serverInfo;
    }

    // ── session 없는 revision ────────────────────────────────────────────────────

    /**
     * session 없는 revision 의 요청 하나 — 검증, 신원, 상태, dispatch 가 이 요청 안에서 끝난다.
     *
     * <p>{@code Mcp-Session-Id} 는 보지도 내주지도 않는다. 신원은 이 요청이 실은 access token 하나로 선다. 호출을 넘어 이어 갈 것은
     * 서버가 만든 handle 이 tool 의 결과와 인자로 오가고({@link McpStatelessHandles}), 이 요청의 상태 자리는 요청이 끝나면 버린다.
     * Branch pin 은 매 요청 채널 포인터에서 다시 읽는다 — 정본이 거기 있어 잃을 사본이 없다.
     */
    private ResponseEntity<?> stateless(McpSurface surface, String method, JsonNode id, JsonNode request,
                                        HttpServletRequest req) {
        if (id == null) {
            // 이 revision 은 HTTP 위의 client 알림을 정의하지 않는다 — 받되 할 일이 없다.
            return ResponseEntity.accepted().build();
        }
        McpStatelessProtocol.Rejection rejection = McpStatelessProtocol.validate(method, request, req);
        if (rejection != null) {
            log.warn("MCP forward: session 없는 요청 거절 (surface={}, method={}, code={}): {}",
                    surface, method, rejection.code(), rejection.message());
            return ResponseEntity.badRequest().body(errorEnvelope(id, rejection));
        }
        // 신원은 이 요청의 token 하나다. 401 의 WWW-Authenticate 가 client 를 authorization server 로 보낸다.
        String userId = req.getAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY) != null
                ? AuthContext.getCurrentUserIdOrNull() : null;
        if (userId == null) {
            return unauthorized(surface, id, req);
        }
        // 이 revision 은 요청마다 연결이다 — Branch 도 요청마다 다시 푼다. 그새 머지·닫힌 Branch 는 여기서 거절된다.
        McpBranchRead.Resolution read = readBranchOf(userId, req);
        if (read.refusal() != null) {
            recordIfToolCall(method, request, userId, read.refusal());
            return connectionRefused(id, method, userId, read.refusal());
        }
        ResponseEntity<?> answer;
        if ("server/discover".equals(method)) {
            Long universeId = settingService.universeIdOf(userId);
            McpSession channel = new McpSession(method, surface, userId, universeId, true, System.currentTimeMillis());
            channel.readBranch(read.pin());
            // instructions 의 memory 도 pin 한 Branch 의 것이라, 이 요청도 채널 포인터를 읽는다.
            answer = surface.isBranchScoped() && !pinInitialBranch(channel, userId, universeId) ? branchPinFailed(id)
                    : ResponseEntity.ok(resultEnvelope(id, discover(surface, userId, channel)));
        } else if (McpEventMethods.isEventMethod(method)) {
            answer = events(surface, method, id, request, userId);
            if (answer.getBody() instanceof SseEmitter) {
                return answer;
            }
        } else {
            // 카드의 말은 카드를 보는 화면의 언어다 — 밝히지 않은 client 에서는 그 사람 계정의 언어다.
            UiLanguage viewer = McpStatelessProtocol.metaUiLanguageOf(request).orElse(null);
            try (CardWords.Scope spoken = CardWords.speak(() -> viewer != null ? viewer : accountLanguage(userId))) {
                answer = statelessCall(surface, method, id, request, userId, isFirstParty(req), read.pin());
            }
        }
        if (!(answer.getBody() instanceof JsonNode body)) {
            return answer;
        }
        if (McpStatelessProtocol.isMethodNotFound(body)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
        }
        return ResponseEntity.status(answer.getStatusCode())
                .body(McpStatelessProtocol.complete(body, method, serverInfoOf(surface)));
    }

    /** Events 확장 — 내지 않는 표면·배포에서는 이 revision 에 없는 method 와 같다(404). */
    private ResponseEntity<?> events(McpSurface surface, String method, JsonNode id, JsonNode request, String userId) {
        if (!eventMethods.serves(surface)) {
            return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_METHOD_NOT_FOUND, "Method not found: " + method));
        }
        McpEventMethods.Answer answer = eventMethods.handle(method, id, request.path("params"), userId);
        if (answer.unknownMethod()) {
            return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_METHOD_NOT_FOUND, "Method not found: " + method));
        }
        if (answer.stream() != null) {
            return sse().body(answer.stream());
        }
        if (answer.error() != null) {
            McpEventException e = answer.error();
            return ResponseEntity.ok(errorEnvelope(id, new McpStatelessProtocol.Rejection(e.getCode(), e.getMessage(),
                    e.getData())));
        }
        return ResponseEntity.ok(resultEnvelope(id, answer.result()));
    }

    private ResponseEntity<?> statelessCall(McpSurface surface, String method, JsonNode id, JsonNode request,
                                            String userId, boolean firstParty, McpBranchRead.Pin read) {
        Long universeId = settingService.universeIdOf(userId);
        boolean toolCall = "tools/call".equals(method);
        String called = toolCall ? request.path("params").path("name").asText(null) : null;
        String tool = surface != McpSurface.DATA ? McpServerToolService.currentName(called) : called;
        McpStatelessHandles.Call call = handles.prepare(surface, userId, tool,
                toolCall ? argumentsOf(request.path("params")) : Map.of(), read);
        if (call.error() != null) {
            return ResponseEntity.ok(resultEnvelope(id, handles.errorResult(call)));
        }
        JsonNode effective = request;
        if (toolCall) {
            ObjectNode copy = request.deepCopy();
            ((ObjectNode) copy.get("params")).set("arguments", MAPPER.valueToTree(call.arguments()));
            effective = copy;
        }
        McpSession channel = handles.sessionFor(call, surface, userId, universeId);
        channel.readBranch(read);
        channel.setNegotiatedProtocolVersion(McpStatelessProtocol.metaVersionOf(request));
        channel.setClientInfo(McpStatelessProtocol.metaClientInfoOf(request));
        if (surface.isBranchScoped() && !pinInitialBranch(channel, userId, universeId)) {
            return branchPinFailed(id);
        }
        boolean dataCall = toolCall && tool != null && dataHalf(surface, channel, userId, tool, call.arguments());
        boolean operatorCall = toolCall && tool != null && surface.servesOperations() && !dataCall;
        // 데이터 표면은 쓰기만 묻는다 — 그 답은 그 표면의 길로, 그 표면의 Tool Policy 를 다시 지나 돈다.
        if (dataCall && ToolName.EXECUTE_SQL.matches(tool)
                && McpPersonDecision.isRetry(request.path("params"))) {
            JsonNode params = request.path("params");
            return ResponseEntity.ok(resultEnvelope(id, McpToolCalls.contained(MAPPER, tool, userId,
                    () -> guardrailService.guard(McpSurface.DATA, userId, tool, call.arguments(),
                            guarded -> personDecision.resume(params, userId, tool, guarded, () -> null,
                                    approved -> dataTools.runApprovedWrite(channel, userId, approved))))));
        }
        // 쓰기 저장의 답 — 승인은 저장만 하고 아무것도 돌리지 않는다. 승인한 쓰기의 호출은 묻지 않으므로 여기에 오지 않는다.
        // 정책은 답을 쓰는 자리가 다시 잰다.
        if (dataCall && McpDataEndpointCatalog.mayAskForWrite(tool)
                && McpPersonDecision.isRetry(request.path("params"))) {
            JsonNode params = request.path("params");
            return ResponseEntity.ok(resultEnvelope(id, McpToolCalls.contained(MAPPER, tool, userId,
                    () -> guardrailService.guard(McpSurface.DATA, userId, tool, call.arguments(),
                            guarded -> personDecision.resume(params, userId, tool, guarded, () -> null)))));
        }
        // 신고 등록의 답 — 그 표면의 Tool Policy 를 다시 지나, 사람이 승인창에서 확인한 사유와 내용으로 등록한다.
        if (dataCall && McpVocCatalog.TOOL_REGISTER_VOC.equals(tool)
                && McpPersonDecision.isRetry(request.path("params"))) {
            JsonNode params = request.path("params");
            return ResponseEntity.ok(resultEnvelope(id, McpToolCalls.contained(MAPPER, tool, userId,
                    () -> guardrailService.guard(McpSurface.DATA, userId, tool, call.arguments(),
                            guarded -> {
                                JsonNode refused = dataTools.refusalByToolPolicy(userId, guarded);
                                return refused != null ? refused
                                        : personDecision.resume(params, userId, tool, guarded, () -> null);
                            }))));
        }
        // 화면 도구의 쓰기의 답 — 그 표면의 Tool Policy 를 다시 지나, 승인이면 그 도구를 그 사람으로 한 번 돌린다(MSF-SC6).
        if (dataCall && dataTools.isScreenWrite(tool)
                && McpPersonDecision.isRetry(request.path("params"))) {
            JsonNode params = request.path("params");
            return ResponseEntity.ok(resultEnvelope(id, McpToolCalls.contained(MAPPER, tool, userId,
                    () -> guardrailService.guard(McpSurface.DATA, userId, tool, call.arguments(),
                            guarded -> {
                                JsonNode refused = dataTools.screenWriteRefusal(userId, tool, guarded);
                                return refused != null ? refused
                                        : personDecision.resume(params, userId, tool, guarded, () -> null);
                            }))));
        }
        // 앞서 사람에게 물은 호출의 답 — 도구를 다시 부르지 않고 카드의 [적용]과 같은 길로 실행한다(MSF-C8). 쓰기는 이때 일어나니
        // 다른 tools/call 처럼 Guardrail 을 지난다: 그새 생긴 Block·호출 빈도 규칙이 걸리고, Mask 된 첫 호출을 가려지지 않은 인자로
        // 끝내지 못한다(requestState 는 Guardrail 을 지난 인자에 묶였다).
        if (operatorCall && McpPersonDecision.isRetry(request.path("params"))) {
            JsonNode params = request.path("params");
            // 이 길은 toolsCall 을 지나지 않으니 그 울타리를 여기서 친다 — 업무 거절 밖의 실패(Version 없음·정책 읽기·저장소)가 새면 HTTP 500 이다.
            return ResponseEntity.ok(resultEnvelope(id, withStructuredContent(tool, McpToolCalls.contained(MAPPER, tool,
                    userId, () -> guardrailService.guard(McpSurface.BOT, userId, tool, call.arguments(),
                            guarded -> {
                                // 쓰기는 이때 일어나니 그새 숨기거나 막은 도구는 첫 호출처럼 거절한다.
                                JsonNode refused = toolService.refusalByToolPolicy(channel, tool, guarded);
                                return refused != null ? refused : toolService.decide(channel,
                                        branch -> personDecision.resume(params, userId, tool, guarded, branch));
                            })))));
        }
        AtomicReference<Map<String, Object>> received = new AtomicReference<>();
        ResponseEntity<?> answer;
        if (McpSkillsResponder.isSkillMethod(method)) {
            answer = skills(surface, channel, method, id, effective);
        } else if (surface == McpSurface.ONE) {
            answer = doorMethod(method, id, effective, channel, firstParty, received, false);
        } else if (surface == McpSurface.DATA) {
            answer = dataPlane(method, id, effective, channel, firstParty, received, false);
        } else {
            throw new IllegalStateException("연결이 서는 표면이 아니다: " + surface);
        }
        if (!(answer.getBody() instanceof JsonNode body) || !body.path("result").isObject()) {
            return answer;
        }
        JsonNode result = body.get("result");
        if ("tools/list".equals(method)) {
            result = handles.rewriteToolList(result);
        } else if (toolCall && tool != null) {
            result = handles.finish(surface, userId, tool, call, channel, result);
            if (operatorCall) {
                result = withStructuredContent(tool, personDecision.afterCall(request, true, userId, tool,
                        received.get(), channel.getPinnedVersionId(), result));
            } else if (dataCall && !firstParty && (ToolName.EXECUTE_SQL.matches(tool)
                    || McpDataEndpointCatalog.mayAskForWrite(tool) || McpVocCatalog.TOOL_REGISTER_VOC.equals(tool)
                    || dataTools.isScreenWrite(tool))) {
                result = personDecision.afterCall(request, true, userId, tool, received.get(), null, result);
            }
        } else {
            return answer;
        }
        return ResponseEntity.status(answer.getStatusCode()).body(resultEnvelope(id, result));
    }

    /**
     * {@code initialize} 결과의 이 revision 판 — 협상 대신 받는 version 전부를 싣는다. Events 확장은 여기서만 알린다: 그 확장이 이
     * revision 에만 정의돼 있다.
     */
    private ObjectNode discover(McpSurface surface, String userId, McpSession channel) {
        ObjectNode result = MAPPER.createObjectNode();
        ArrayNode versions = result.putArray("supportedVersions");
        McpServer.allProtocolVersions().forEach(versions::add);
        ObjectNode capabilities = capabilitiesOf(surface);
        if (eventMethods.serves(surface)) {
            eventMethods.advertise((ObjectNode) capabilities.get("extensions"));
        }
        result.set("capabilities", capabilities);
        result.put("instructions", instructionsOf(surface, userId, channel));
        pointToDecodingRules(surface, result);
        return result;
    }

    // 규칙이 있든 없든, 어느 client 에게나 같은 주소다 — 규칙은 그 주소를 읽을 때 그 사람·그 연결의 Version 으로 고른다.
    private void pointToDecodingRules(McpSurface surface, ObjectNode result) {
        if (decodingRules != null && surface.servesData()) {
            ObjectNode meta = result.get("_meta") instanceof ObjectNode there ? there : result.putObject("_meta");
            meta.putObject(McpDecodingRules.META_DECODING_RULES).put("uri", McpDecodingRules.URI);
        }
    }

    /**
     * session 시계({@code lastAccessMs})를 돌린다.
     *
     * <p>계약: {@code Mcp-Session-Id} 를 안 실었으면 그냥 지나간다 — {@code ping} 은 연결 확인용이라 session
     * 없이도 200 이어야 한다. 실었는데 미상이거나 만료면(다른 표면의 session 도) 다른 session 스코프 호출처럼 404 다 — 유휴 중
     * {@code ping} 만 보내는 client 가 죽은 session 을 산 것으로 믿고 다음 실제 호출에서야 재-{@code initialize} 하게 두지
     * 않는다. {@link #handle} 이 먼저 token 의 신원을 요구한다. 관문을 지난 뒤 version 헤더를 잰다 — 거절은 그 뒤다.
     *
     * <p>why: {@link McpServerStreamStore} 의 유휴 스트림 회수가 이 시계를 본다. 여기서 안 돌리면
     * <b>{@code ping} 만 보내며 대기하는 정상 client 가 좀비로 오판</b>돼 끊기고, 끊긴 client 는 다시
     * 열므로 2026-09-16 의 재연결 루프가 이름만 바꿔 돌아온다. 진단 경로가 쓰는 {@code peek} 은 반대로
     * 시계를 돌리면 안 된다 — 로그를 찍는 행위가 session 수명을 바꾸면 그 로그가 원인을 가린다.
     *
     * @return 거절 응답(404·400 version), 그 외 null
     */
    private ResponseEntity<?> touchSession(McpSurface surface, HttpServletRequest req, JsonNode id, String method) {
        String sessionId = req.getHeader(McpServer.SESSION_HEADER);
        McpSession session = sessionOf(surface, req);
        if (session == null && sessionId != null && !sessionId.isBlank()) {
            return unknownSession(id);
        }
        return validateProtocolVersion(req, id, method);
    }

    /**
     * session 스코프 메서드(initialize/ping 외) — 유효 session 필수, 미상/만료면 404.
     *
     * <p>session 은 <b>열린 표면에서만</b> 유효하다 — 다른 표면 경로로 온 session id 는 미상으로 취급해 404 를
     * 낸다(client 는 그 경로에서 재-{@code initialize} 하므로 자가 치유). 비교는 경로 문자열이 아니라
     * {@link McpSurface} 라, 별칭 {@code /mcp} 로 연 session 이 {@code /mcp/data} 호출에서도
     * 그대로 산다.
     */
    private ResponseEntity<?> sessionScoped(McpSurface surface, String method, JsonNode id,
                                            JsonNode request, HttpServletRequest req) {
        McpSession session = sessionOf(surface, req);
        if (session == null) {
            return unknownSession(id);
        }
        if (AuthContext.getCurrentUserIdOrNull() == null) {
            return unauthorized(surface, id, req);
        }
        ResponseEntity<?> versionError = validateProtocolVersion(req, id, method);
        if (versionError != null) {
            return versionError;
        }
        String unreadable = branchRead == null ? null
                : branchRead.unreadableReason(session, AuthContext.getCurrentRoles());
        if (unreadable != null) {
            recordIfToolCall(method, request, session.getUserId(), unreadable);
            return branchUnreadable(id, method, session.getUserId(), unreadable);
        }
        if (McpSkillsResponder.isSkillMethod(method)) {
            return skills(surface, session, method, id, request);
        }
        // enum switch 는 익명 SwitchMap 클래스를 만들어 controller 패키지 ArchUnit 규칙에 걸린다 — 명시 비교로 쓴다.
        if (surface == McpSurface.DATA) {
            return dataPlane(method, id, request, session, isFirstParty(req), new AtomicReference<>(), true);
        }
        if (surface == McpSurface.ONE) {
            return doorMethod(method, id, request, session, isFirstParty(req), new AtomicReference<>(), true);
        }
        throw new IllegalStateException("연결이 서는 표면이 아니다: " + surface);
    }

    /**
     * 이 요청이 댄 session — 이 instance 에 없으면 다른 instance 가 연 것을 이어받는다. 어느 쪽도 아니면 null.
     *
     * <p>다른 Branch(또는 Branch 없는) URL 로 온 session id 는 다른 연결의 것이다 — 다른 표면의 경로로 온 것과 같이 다룬다.
     */
    private McpSession sessionOf(McpSurface surface, HttpServletRequest req) {
        String sessionId = req.getHeader(McpServer.SESSION_HEADER);
        McpSession here = sessionStore.get(sessionId, surface).orElse(null);
        if (here != null) {
            return McpBranchRead.sameConnection(here, req) ? here : null;
        }
        String userId = AuthContext.getCurrentUserIdOrNull();
        // 이 instance 가 아는데 받지 않은 session(다른 표면)은 이어받을 것도 아니다.
        if (userId == null || sessionId == null || sessionId.isBlank() || sessionStore.peek(sessionId).isPresent()) {
            return null;
        }
        McpBranchRead.Resolution read = readBranchOf(userId, req);
        if (read.refusal() != null) {
            return null;
        }
        Long universeId = settingService.universeIdOf(userId);
        return sessionStore.adopt(sessionId, surface, userId, universeId, read.pin(), McpBranchRead.requested(req),
                s -> !surface.isBranchScoped() || pinInitialBranch(s, userId, universeId)).orElse(null);
    }

    private ResponseEntity<?> unknownSession(JsonNode id) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(errorEnvelope(id, McpServer.ERR_INVALID_REQUEST, "unknown or expired Mcp-Session-Id"));
    }

    /**
     * operator tools 목록 — 앱 도구와 Eval 도구가 더해진다. 도구마다 MCP 표준 {@code annotations}·{@code outputSchema} 가 붙는다(MSF-C10).
     * 데이터 도구와 합치기 전에 붙이므로 이름이 양쪽에 있는 도구는 데이터 도구의 정의가 그대로 선다.
     */
    private JsonNode operatorTools(McpSession session) {
        JsonNode listed = toolService.listTools(session);
        if (evalTools != null && listed.get("tools") instanceof ArrayNode tools) {
            tools.addAll(evalTools.listTools(session.getUserId(), AuthContext.getCurrentRoles()));
        }
        return botToolResults == null ? listed : botToolResults.describe(listed);
    }

    /**
     * 문 하나의 method — 데이터 도구와 operator tools 를 한 목록에 세우고, 부르는 도구가 선 반쪽으로 보낸다. 신원은 access token 이고
     * 호출자가 이미 401 로 걸렀다. 문 전체를 막는 바닥은 없다 — operator tools 는 도구마다 그 사람의 역할로 걸러지고, 운영 역할이 하나도
     * 없는 사람({@link ToolAccess#mayConverse} 밖)은 operator tools 를 받지 않는다.
     *
     * @param sessionRevision session revision 의 요청인가 — 아니면 사람에게 묻는 일은 호출자({@link #statelessCall})가 한다
     */
    private ResponseEntity<?> doorMethod(String method, JsonNode id, JsonNode request, McpSession session,
                                            boolean firstParty, AtomicReference<Map<String, Object>> received,
                                            boolean sessionRevision) {
        String userId = AuthContext.getCurrentUserIdOrNull();
        boolean operates = ToolAccess.mayConverse(AuthContext.getCurrentRoles());
        switch (method) {
            case "tools/list": {
                JsonNode data = dataTools.listTools(session, userId);
                if (!operates) {
                    return ResponseEntity.ok(resultEnvelope(id, McpOneDoorTools.merge(data, null)));
                }
                try {
                    return ResponseEntity.ok(resultEnvelope(id, McpOneDoorTools.merge(data, operatorTools(session))));
                } catch (McpServerToolService.ToolListUnavailable e) {
                    return ResponseEntity.ok(errorEnvelope(id, e.getCode(), e.getMessage()));
                }
            }
            case "tools/call": {
                JsonNode params = request.path("params");
                String name = params.path("name").asText(null);
                if (name != null && dataHalf(McpSurface.ONE, session, userId, name, argumentsOf(params))) {
                    return dataPlane(method, id, request, session, firstParty, received, sessionRevision);
                }
                // Eval 도구는 역할을 스스로 재고, 질문·SQL 을 뺀 자기 줄로 거절을 남긴다.
                if (name != null && !name.isBlank() && !operates && (evalTools == null || !evalTools.offers(name))) {
                    return notForThisRole(id, params, session, name);
                }
                return toolsCall(id, request, session, received, sessionRevision);
            }
            case "prompts/list": {
                // Branch 는 큐레이션 몫이다 — 그 기록을 읽지 않는 사람에게 /branch 는 다룰 대상이 없다. Starter Question 은 누구에게나다.
                if (!ToolAccess.readsCuration(AuthContext.getCurrentRoles())) {
                    return dataPlane(method, id, request, session, firstParty, received, sessionRevision);
                }
                ObjectNode listed = promptService.listPrompts().deepCopy();
                if (starterPrompts != null) {
                    JsonNode starters = starterPrompts.list();
                    listed.withArray("prompts").addAll((ArrayNode) starters.get("prompts"));
                    listed.set("_meta", starters.get("_meta"));
                }
                return ResponseEntity.ok(resultEnvelope(id, listed));
            }
            case "prompts/get":
                if (!ToolAccess.readsCuration(AuthContext.getCurrentRoles())
                        || McpStarterQuestionPrompts.owns(request.path("params").path("name").asText(null))) {
                    return dataPlane(method, id, request, session, firstParty, received, sessionRevision);
                }
                return promptsGet(id, request, session);
            default:
                return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_METHOD_NOT_FOUND,
                        "Method not found: " + method));
        }
    }

    /**
     * 그 호출이 데이터 도구의 것인가. 문 하나에서는 이름이 양쪽에 있으면 데이터 도구다 — 다만 operator tools 에만 있는 인자를 실은
     * 호출은 operator tools 로 간다({@link McpOneDoorTools}). 데이터 도구 목록은 그런 호출에서만 다시 읽는다.
     */
    private boolean dataHalf(McpSurface surface, McpSession session, String userId, String tool,
                             Map<String, Object> arguments) {
        if (surface != McpSurface.ONE) {
            return surface == McpSurface.DATA;
        }
        if (!dataTools.offers(tool, userId)) {
            return false;
        }
        if (arguments.isEmpty() || !ToolAccess.mayConverse(AuthContext.getCurrentRoles())
                || !toolService.offers(McpSurface.ONE, tool)) {
            return true;
        }
        return McpOneDoorTools.takesOnlyDataArguments(dataTools.listTools(session, userId), tool,
                arguments.keySet());
    }

    private ResponseEntity<?> notForThisRole(JsonNode id, JsonNode params, McpSession session, String called) {
        String name = McpServerToolService.currentName(called);
        // 어느 표면에도 없는 이름은 도구 호출이 아니다 — 운영 역할이 있는 사람의 그런 호출처럼 줄이 없다.
        if (!toolService.offers(session.getSurface(), name)) {
            return ResponseEntity.ok(resultEnvelope(id, McpOneDoorTools.notForThisRole(called)));
        }
        // 줄에 인자가 실리므로 역할이 있는 사람의 호출처럼 Guardrail 을 먼저 지난다 — Mask 규칙이 가릴 값이 그대로 남지 않는다.
        JsonNode result = McpToolCalls.contained(MAPPER, name, session.getUserId(),
                () -> guardrailService.guard(session.getSurface().halfOf(true), session.getUserId(), name,
                        argumentsOf(params),
                        arguments -> {
                            toolService.recordNotForThisRole(session, name, arguments);
                            return McpOneDoorTools.notForThisRole(called);
                        }));
        return ResponseEntity.ok(resultEnvelope(id, result));
    }

    private ResponseEntity<?> toolsCall(JsonNode id, JsonNode request, McpSession session,
                                        AtomicReference<Map<String, Object>> received, boolean sessionRevision) {
        JsonNode params = request.path("params");
        String name = McpServerToolService.currentName(params.path("name").asText(null));
        if (name == null || name.isBlank()) {
            return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS, "missing tool name"));
        }
        boolean evalTool = evalTools != null && evalTools.offers(name);
        if (!evalTool && !toolService.offers(session.getSurface(), name)) {
            return unknownTool(id, name);
        }
        // 물을 길은 도구가 돌기 전에 정한다 — 사람에게 물을 수 없는 카드는 main pin 에서 Branch 를 fork 하지 않는다.
        McpPersonReach reach = !sessionRevision && McpPersonDecision.canElicit(request) ? McpPersonReach.FORM
                : McpPersonReach.NONE;
        JsonNode result;
        try (McpPersonReach.Scope ignored = McpPersonReach.open(reach)) {
            result = McpToolCalls.contained(MAPPER, name, session.getUserId(),
                    () -> guardrailService.guard(session.getSurface().halfOf(true), session.getUserId(), name,
                            argumentsOf(params),
                            arguments -> {
                                received.set(arguments);
                                if (evalTool) {
                                    return evalTools.callTool(session, AuthContext.getCurrentRoles(), name, arguments);
                                }
                                return toolService.callTool(session, name, arguments);
                            }));
        }
        // session revision 에는 input_required 가 없다 — 사람에게 물을 길이 없으니 쓰지 않았다고 말한다. _meta 의 version 으로
        // 가르지 않는다: session revision 의 version 을 _meta 에 실은 요청도 이 갈래에 남는다.
        if (sessionRevision) {
            result = withStructuredContent(name, personDecision.afterCall(request, false, session.getUserId(), name,
                    received.get(), session.getPinnedVersionId(), result));
        }
        return ResponseEntity.ok(resultEnvelope(id, result));
    }

    /**
     * 데이터 평면 메서드 — 신원은 access token 이고 호출자({@link #sessionScoped}·{@link #stateless})가 이미
     * 401 로 걸렀다. 여기서는 요청 스레드의 {@link AuthContext} 에서 읽기만 한다.
     *
     * @param received        tools/call 이면 Guardrail 을 지나 도구가 받은 인자가 담긴다
     * @param sessionRevision session revision 의 요청인가 — 아니면 사람에게 묻는 일은 호출자({@link #statelessCall})가 한다
     */
    private ResponseEntity<?> dataPlane(String method, JsonNode id, JsonNode request, McpSession session,
                                        boolean firstParty, AtomicReference<Map<String, Object>> received,
                                        boolean sessionRevision) {
        switch (method) {
            case "tools/list": {
                String userId = AuthContext.getCurrentUserIdOrNull();
                return ResponseEntity.ok(resultEnvelope(id, dataTools.listTools(session, userId)));
            }
            case "tools/call": {
                JsonNode params = request.path("params");
                String name = params.path("name").asText(null);
                if (name == null || name.isBlank()) {
                    return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS, "missing tool name"));
                }
                if (!dataTools.offers(name, AuthContext.getCurrentUserIdOrNull())) {
                    return unknownTool(id, name);
                }
                String userId = AuthContext.getCurrentUserIdOrNull();
                Map<String, Object> arguments = argumentsOf(params);
                // 쓰기를 물을 길은 도구가 돌기 전에 정한다 — 물을 길이 없으면 도구가 묻지 않고 거절한다(물었다고 남기지 않는다).
                // chat 의 Orchestrator(첫 당사자)는 승인창 대신 chat 화면의 확인 카드로 묻는다.
                McpPersonReach reach = firstParty ? McpPersonReach.ofChat(arguments)
                        : !sessionRevision && McpPersonDecision.canElicit(request) ? McpPersonReach.FORM
                        : McpPersonReach.NONE;
                JsonNode result;
                try (McpPersonReach.Scope ignored = McpPersonReach.open(reach)) {
                    result = dataTools.call(session, userId, MaskingViewer.currentIsOperator(), firstParty, name,
                            arguments, received::set);
                }
                // session revision 에는 input_required 가 없다 — 쓰기를 물을 길이 없으니 쓰지 않았다고 말한다.
                // chat 의 Orchestrator(첫 당사자)는 승인창을 받지 못한다 — 쓰기와 RegisterVoc 는 결과로 가고 chat 화면이 카드로 세운다.
                if (sessionRevision && !firstParty && (ToolName.EXECUTE_SQL.matches(name)
                        || McpDataEndpointCatalog.mayAskForWrite(name) || McpVocCatalog.TOOL_REGISTER_VOC.equals(name))) {
                    result = personDecision.afterCall(request, false, userId, name, received.get(), null, result);
                }
                return ResponseEntity.ok(resultEnvelope(id, result));
            }
            case "prompts/list":
                return ResponseEntity.ok(resultEnvelope(id, starterPrompts == null ? promptService.emptyPromptList()
                        : starterPrompts.list()));
            case "prompts/get":
                return starterPromptGet(id, request);
            default:
                return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_METHOD_NOT_FOUND,
                        "Method not found: " + method));
        }
    }

    /**
     * 표면에 없는 tool 이름 — MCP 는 이것을 실행 실패({@code result.isError})가 아니라 프로토콜 오류로 둔다. 이 사람이 부를 수
     * 없는 tool 은 여기 오지 않는다: 그 거절은 tool 결과다.
     */
    private ResponseEntity<?> unknownTool(JsonNode id, String name) {
        return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS, "Unknown tool: " + name));
    }

    // 응답이 나가는 마지막 자리에서 덧붙인다 — session 없는 revision 의 handle 바꾸기와 사람의 답을 받은 결과까지 지난 뒤라 글과 구조가 같다.
    // operator tools 가 낸 결과에만 부른다 — 데이터 도구의 결과는 그 도구의 모양 그대로다(MSF-OD7).
    private JsonNode withStructuredContent(String tool, JsonNode result) {
        return botToolResults == null ? result : botToolResults.attach(McpServerToolService.currentName(tool), result);
    }

    private static boolean isFirstParty(HttpServletRequest req) {
        return req.getAttribute(McpOAuthAuthenticationStrategy.ATTR_FIRST_PARTY) != null;
    }

    /** skill 은 이 사람·이 자리의 것을 매 호출 다시 읽는다 — 운영자가 고친 skill 이 다음 목록에 바로 선다. */
    private ResponseEntity<?> skills(McpSurface surface, McpSession session, String method, JsonNode id,
                                     JsonNode request) {
        String uri = request.path("params").path("uri").asText(null);
        // 파일 도구가 내준 파일 — 그 주소를 받은 사람이 같은 표면의 token 으로 읽는다(MSF-SC9, AU-C15).
        String userId = AuthContext.getCurrentUserIdOrNull();
        McpSkillsResponder.Answer answer;
        if (exportFiles != null && surface.servesData() && "resources/read".equals(method) && McpExportFiles.serves(uri)) {
            answer = exportFiles.read(userId, uri);
        } else if (decodingRules != null && surface.servesData() && "resources/read".equals(method)
                && McpDecodingRules.URI.equals(uri)) {
            answer = decodingRules.read(session, userId);
        } else if (componentResources != null && surface.servesData() && "resources/read".equals(method)
                && SemanticLayerAddress.serves(uri)) {
            // Semantic Layer 구성요소의 주소 — 그 연결의 Branch 에서 그 사람의 권한으로 읽는다.
            answer = componentResources.read(session, userId, uri);
        } else {
            answer = McpSkillsResponder.respond(surface, method, request.path("params"),
                    customContext.resolve(userId, surface, session).skills());
            if (componentResources != null && surface.servesData() && answer.result() instanceof ObjectNode result) {
                if ("resources/list".equals(method)) {
                    componentResources.addTo((ArrayNode) result.get("resources"), session, userId);
                } else if ("resources/templates/list".equals(method)) {
                    componentResources.templatesTo((ArrayNode) result.get("resourceTemplates"));
                }
            }
        }
        return ResponseEntity.ok(answer.result() != null
                ? resultEnvelope(id, answer.result())
                : errorEnvelope(id, answer.errorCode(), answer.errorMessage()));
    }

    private McpBranchRead.Resolution readBranchOf(String userId, HttpServletRequest req) {
        String requested = McpBranchRead.requested(req);
        if (requested == null) {
            return new McpBranchRead.Resolution(null, null);
        }
        McpBranchRead.Resolution r = branchRead.resolve(requested, settingService.universeIdOf(userId),
                AuthContext.getCurrentRoles());
        return r.refusal() == null ? r
                : new McpBranchRead.Resolution(null, r.refusal() + McpBranchRead.TO_READ_MAIN);
    }

    /**
     * URL 의 Branch 를 받지 않아 연결을 열지 않는다 — {@code initialize} 와 session 없는 revision 의 요청은 400 이고 아무것도
     * 돌지 않는다.
     */
    private ResponseEntity<?> connectionRefused(JsonNode id, String method, String userId, String reason) {
        log.warn("MCP forward: URL 의 Branch 거절 (userId={}, method={}): {}", userId, method, reason);
        return ResponseEntity.badRequest().body(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS, reason));
    }

    /** Branch 를 읽을 수 없어 도구에 닿지 못한 호출의 막힌 줄 — 이 길은 도구를 지나지 않아 여기서 남기지 않으면 어디에도 없다. */
    private void recordIfToolCall(String method, JsonNode request, String userId, String reason) {
        if ("tools/call".equals(method)) {
            JsonNode params = request.path("params");
            dataTools.recordBranchUnreadable(userId, params.path("name").asText(null), argumentsOf(params), reason);
        }
    }

    /** 열린 연결이 읽던 Branch 를 이제 읽을 수 없다 — 도구 호출은 그 호출의 실패, 목록·그 밖의 method 는 JSON-RPC 오류다. */
    private ResponseEntity<?> branchUnreadable(JsonNode id, String method, String userId, String reason) {
        log.warn("MCP forward: 연결의 Branch 를 읽을 수 없다 (userId={}, method={}): {}", userId, method, reason);
        if ("tools/call".equals(method)) {
            ObjectNode failed = MAPPER.createObjectNode();
            failed.putArray("content").addObject().put("type", "text").put("text", reason);
            failed.put("isError", true);
            return ResponseEntity.ok(resultEnvelope(id, failed));
        }
        return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS, reason));
    }

    /**
     * 401 — {@code WWW-Authenticate} 가 이 표면의 protected resource metadata 를 가리켜 client 가 authorization server 를
     * 찾아가게 한다. 틀린 token 이 왔으면 {@code invalid_token} 을 붙인다(client 는 refresh 하거나 다시 동의를 받는다).
     */
    private ResponseEntity<?> unauthorized(McpSurface surface, JsonNode id, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE, challengeOf(surface, req))
                .body(errorEnvelope(id, McpServer.ERR_INVALID_REQUEST, "authentication required"));
    }

    private String challengeOf(McpSurface surface, HttpServletRequest req) {
        String challenge = oauthServer.challengeOf(surface);
        if (req.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN) != null) {
            challenge += ", error=\"invalid_token\"";
        }
        return challenge;
    }

    /**
     * Map.class 로 변환 — 익명 TypeReference 는 controller 패키지 ArchUnit 규칙(@RestController 필수)에
     * 걸리는 익명 내부 클래스를 만들므로 피한다.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> argumentsOf(JsonNode params) {
        return (params.has("arguments") && params.get("arguments").isObject())
                ? MAPPER.convertValue(params.get("arguments"), Map.class)
                : Map.of();
    }

    /** prompts/get — 사람이 친 슬래시 커맨드. 알 수 없는 이름은 JSON-RPC invalid params. */
    private ResponseEntity<?> starterPromptGet(JsonNode id, JsonNode request) {
        String name = request.path("params").path("name").asText(null);
        if (name == null || name.isBlank()) {
            return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS, "missing prompt name"));
        }
        JsonNode result = starterPrompts == null ? null : starterPrompts.get(name);
        if (result == null) {
            // 뽑힌 문장은 다시 뽑으면 빠진다 — 목록을 다시 읽으라고 말한다.
            return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS,
                    "unknown prompt: " + name + " — read prompts/list again"));
        }
        return ResponseEntity.ok(resultEnvelope(id, result));
    }

    private ResponseEntity<?> promptsGet(JsonNode id, JsonNode request, McpSession session) {
        JsonNode params = request.path("params");
        String name = params.path("name").asText(null);
        if (name == null || name.isBlank()) {
            return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS, "missing prompt name"));
        }
        JsonNode result = promptService.getPrompt(session, name, argumentsOf(params));
        if (result == null) {
            return ResponseEntity.ok(errorEnvelope(id, McpServer.ERR_INVALID_PARAMS,
                    "unknown prompt: " + name));
        }
        return ResponseEntity.ok(resultEnvelope(id, result));
    }

    // ── helpers ──────────────────────────────────────────────────────────────
    /**
     * 인증이 끝난 호출자의 session 을 연다 — 성공 audit·Universe 조회·session 개설·branch pin 이 한 순서다.
     *
     * @return branch pin 을 읽지 못하면 연 session 을 되돌리고 null — 호출자가 {@link #branchPinFailed} 로 답한다
     */
    private McpSession openSession(McpSurface surface, String userId) {
        auditLogService.recordAs(userId, AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_MCP, true, null, null);
        Long universeId = settingService.universeIdOf(userId); // 미설정 operator 는 null
        McpSession session = sessionStore.create(surface, userId, universeId, true);
        if (surface.isBranchScoped() && !pinInitialBranch(session, userId, universeId)) {
            sessionStore.remove(session.getSessionId());
            return null;
        }
        return session;
    }

    /**
     * session 개시 시 branch 를 1회 pin 한다. 출처는 <b>MCP 채널 자신의 포인터</b>
     * ({@code mcpChannelPin}) — 이 채널이 마지막으로 쓰던 branch 다. 있으면 낡았어도 그걸 이어받고(사라진 Branch 면 첫 tools/call 이 main 으로 옮기며 알린다), 없으면
     * main 으로 pin 하되 <b>fork 하지 않는다</b> — 읽기만 하는 session 이 쓰레기 branch 를 만들지 않도록.
     * main pin session 의 첫 write 가 그때 fork 로 승격한다({@code McpServerToolService#resolveVersionId}).
     *
     * @return 포인터를 읽지 못해 pin 을 알 수 없으면 false — 호출자가 session·요청을 거절해야 한다. pin 이 비었다는 뜻과 다르다
     */
    private boolean pinInitialBranch(McpSession session, String userId, Long universeId) {
        if (universeId == null) {
            return true; // Universe 미설정 operator — branch 없음. tool 호출이 NOT_CONFIGURED 로 안내.
        }
        try {
            BranchContextService.BranchSnapshot snapshot =
                    branchContextService.mcpChannelPin(userId, universeId);
            if (snapshot != null && snapshot.versionId() != null) {
                session.pinBranch(snapshot.versionId(), snapshot.branchName(), snapshot.isMain());
                log.info("MCP forward session branch pin (userId={}, branch={}, isMain={})",
                        userId, snapshot.branchName(), snapshot.isMain());
            }
            return true;
        } catch (Exception e) {
            // 그대로 진행하면 pin 없음이 main pin 으로 처리돼, 낡은 포인터가 지워지고 read 가 main 을 본다.
            log.error("MCP forward: 초기 branch pin 실패 [오류 ID: {}] (userId={})",
                    AgentExceptions.currentReferenceId(), userId, e);
            return false;
        }
    }

    private ResponseEntity<?> branchPinFailed(JsonNode id) {
        String errorId = AgentExceptions.currentReferenceId();
        String message = "could not resolve this channel's branch; retry shortly";
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorEnvelope(id, McpServer.ERR_INTERNAL,
                errorId != null ? message + " (error ID: " + errorId + ")" : message));
    }

    private JsonNode resultEnvelope(JsonNode id, JsonNode result) {
        ObjectNode env = MAPPER.createObjectNode();
        env.put("jsonrpc", "2.0");
        env.set("id", id == null ? NullNode.getInstance() : id);
        env.set("result", result);
        return env;
    }

    private JsonNode errorEnvelope(JsonNode id, McpStatelessProtocol.Rejection rejection) {
        return errorEnvelope(id, rejection.code(), rejection.message(), rejection.data());
    }

    private JsonNode errorEnvelope(JsonNode id, int code, String message) {
        return errorEnvelope(id, code, message, null);
    }

    // 오류 ID 는 error.data 에 싣는다 — JSON-RPC 응답 object 의 최상위 member 는 정해져 있어, 엄격한 MCP client 가 모르는 member 를
    // 거절할 수 있다. 거절이 data 를 가지고 오면(지원 version 목록 등) 그 사본에 더한다.
    private JsonNode errorEnvelope(JsonNode id, int code, String message, JsonNode data) {
        ObjectNode env = MAPPER.createObjectNode();
        env.put("jsonrpc", "2.0");
        env.set("id", id == null ? NullNode.getInstance() : id);
        ObjectNode err = MAPPER.createObjectNode();
        err.put("code", code);
        err.put("message", message);
        String errorId = AgentExceptions.currentReferenceId();
        if (errorId != null && (data == null || data.isObject())) {
            ObjectNode withId = data == null ? MAPPER.createObjectNode() : ((ObjectNode) data).deepCopy();
            withId.put("errorId", errorId);
            err.set("data", withId);
        } else if (data != null) {
            err.set("data", data);
        }
        env.set("error", err);
        return env;
    }
}
