package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.agent.common.tool.BranchWriteTools;
import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.FormerEvalToolNames;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.agent.tool.ExecuteSqlState.StartCoordinate;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.util.concurrent.Striped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;
import java.util.Objects;

/**
 * MCP 정방향 서버 <b>operator tools</b> 서비스 — {@code tools/list} 카탈로그 + {@code tools/call} dispatch.
 * 데이터 평면(NL2SQL)은 {@link McpDataPlaneService} 가 따로 맡는다 — 여기로 오면 터진다.
 *
 * <p>"headless operator tools" — {@link ComponentFactory#buildOneDoorToolSurface} 로 조립한 operator tools 의 표면을
 * LLM node 없이 직접 부른다. tool 실패는 JSON-RPC error 가 아니라 {@code result.isError}(MCP 관례).
 *
 * <p>카탈로그는 agent 가 받는 도구 그대로다 — 코드가 이 표면만 좁히지 않는다. 내지 않을 도구는 운영자가 Tool Policy 의
 * 표면 정책(숨김·조건)으로 막는다. branch 관리 tool 은 합성하지 않는다 — branch 는 agent 가 아니라 사람이 다루는 축이라
 * {@link McpServerPromptService} 의 prompt 가 맡는다.
 * versionId 의 출처는 session pin 뿐이다({@link #resolveVersionId}).
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpServerToolService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Striped<Lock> FORK_LOCKS = Striped.lock(64);
    // 이 표면의 결과는 client 가 어디에 남길지 모른다 — 앱 전용 도구도 같은 묶음으로 돈다(persists).
    static final MaskingViewer.Scope CONSOLE_TOOL_SCOPE =
            new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, true);

    private static final String MAIN = LayerVersion.MAIN_BRANCH_NAME;

    // 밖의 client 가 이름을 바꾸기 전의 이름으로 부르는 도구 — 그 이름은 client 의 설정·스크립트에 적혀 있어 서버가 옮기지 못한다.
    // 목록에는 지금 이름만 서고, 안의 agent 는 지금 이름만 받는다(배선은 seed 의 formerNames 가 옮긴다).
    private static final Map<String, String> CALLED_BY_FORMER_NAME = formerNames();

    private static Map<String, String> formerNames() {
        Map<String, String> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        map.putAll(FormerEvalToolNames.all());
        return Collections.unmodifiableMap(map);
    }

    /** 이 표면이 옛 이름으로 받는 도구면 지금 이름, 아니면 받은 그대로. */
    public static String currentName(String called) {
        return called == null ? null : CALLED_BY_FORMER_NAME.getOrDefault(called.strip(), called);
    }
    private static final String NOT_FOR_THIS_ROLE = "not given to this person's role";
    private static final String SWITCH_SUMMARY = "MCP EditVersions switchBranch";

    private final QuviRuntimeConfigurationProvider configProvider;
    private final ComponentFactory componentFactory;
    private final BranchContextService branchContextService;
    private final SlVersionService slVersionService;
    private final ToolPolicyService toolPolicyService;
    private final AuditLogService auditLogService;
    private final SettingService settingService;
    private final McpToolRegistry mcpToolRegistry;
    private final DbSourceService dbConnectionService;


    /**
     * tools/list — 이 표면의 카탈로그를 MCP tool 정의로. 그 사람의 agent 가 받는 도구 전부(외부 MCP 서버의 도구 포함)에서 Tool
     * Policy 가 막은 것만 뺀다.
     *
     * @throws ToolListUnavailable 카탈로그를 조립하지 못했을 때(stale pin 포함). 빈 목록으로 답하지 않는다 — 빈 목록은 성공한
     *         응답이라 client 는 "연결됨·도구 0개" 만 보고, 사람도 agent 도 실패와 "보여 줄 도구가 없음" 을 가를 수 없다.
     */
    public JsonNode listTools(McpSession session) {
        ArrayNode tools = MAPPER.createArrayNode();
        // 이 사람이 부를 수 없는 tool 은 목록에서도 뺀다 — 보여 주고 부를 때 막으면 agent 는 그 tool 로 계획을 세운 뒤에야 안다.
        ToolCallGate gate = gateOf(session);
        try {
            List<ToolDefinition> definitions = switch (session.getSurface()) {
                // Branch 는 fork 때 복사한 wiring 으로 돈다 — 목록도 tools/call 과 같은 pin 으로 조립해야 main 에 나중에 들어온 tool 이 안 보인다.
                // 조회라 fork·pin 이동은 하지 않는다. main pin 은 null 이라 지금 main.
                // Branch pin 은 tools/call 과 같이 검증한다. 머지·닫힌·지운 Branch 면 지금 main 으로 조립한다 — 연결을 옮기는 것은
                // tools/call 이 한다(옮긴 사실을 응답 앞머리로 알릴 수 있는 곳이 거기다).
                case BOT, ONE -> buildBotSurface(session,
                        session.isPinnedMain() || McpGonePin.of(session, slVersionService) != null ? null
                                : resolveVersionId(session, false).versionId()).definitions();
                case DATA -> throw notControlPlane(session.getSurface());
            };
            for (ToolDefinition def : definitions) {
                if (!gate.check(session.getUserId(), def.getName()).allowed()) {
                    continue;
                }
                tools.add(McpToolSupport.toMcpTool(MAPPER, def));
            }
        } catch (StalePinException e) {
            throw new ToolListUnavailable(McpServer.ERR_INVALID_REQUEST, e.getMessage());
        } catch (Exception e) {
            log.warn("MCP tools/list 조립 실패 (userId={})", session.getUserId(), e);
            throw new ToolListUnavailable(McpServer.ERR_INTERNAL,
                    "could not assemble this surface's tool list: " + McpToolSupport.errorText(e));
        }
        ObjectNode result = MAPPER.createObjectNode();
        result.set("tools", tools);
        return result;
    }

    /** tools/list 를 낼 수 없다 — JSON-RPC error 로 답한다. message 는 client 에 그대로 간다. */
    public static final class ToolListUnavailable extends RuntimeException {
        private final int code;

        ToolListUnavailable(int code, String message) {
            super(message);
            this.code = code;
        }

        public int getCode() {
            return code;
        }
    }

    /**
     * tools/call — tool dispatch. session lock 아래 실행(같은 session 의 동시 호출 직렬화 + pin 승격 race 방지).
     * pin 해석 후 BOT dispatch. 실패는 result.isError.
     */
    public JsonNode callTool(McpSession session, String toolName, Map<String, Object> arguments) {
        Routed routed = routeOnOneDoor(toolName, arguments, AuthContext.getCurrentRoles());
        if (routed.refusal() != null) {
            recordRefused(session, toolName, arguments, routed.refusal());
            return toolResult(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, routed.refusal()), true);
        }
        JsonNode result = dispatch(session, routed.name(), routed.arguments());
        return routed.why() == null ? result : withWhySuggested(result, routed.why());
    }

    /**
     * 문 하나에서 편집 도구를 쓸지 제안할지 — 제안이면 짝인 Suggest 도구의 이름으로 같은 인자를 보낸다. 쓰기는 그 도구를 그대로 싣는
     * 역할이 있고 부른 쪽이 제안만 바라지 않을 때뿐이다. 실리지 않는 도구(HIDE)는 그대로 보내 그 거절이 말하게
     * 한다. 옛 Suggest 이름으로 온 호출은 짝이 없으니 그대로 간다.
     */
    static Routed routeOnOneDoor(String toolName, Map<String, Object> arguments, Set<QuviRole> roles) {
        Map<String, Object> args = arguments == null ? new LinkedHashMap<>() : new LinkedHashMap<>(arguments);
        boolean suggestOnly = isTrue(args.remove(ComponentFactory.ARG_SUGGEST_ONLY));
        String suggest = AgentSuggestionService.suggestOf(toolName);
        if (suggest == null) {
            return new Routed(toolName, args, null, null);
        }
        ToolAccess.Access access = ToolAccess.of(toolName, roles);
        String why;
        if (access == ToolAccess.Access.HIDE) {
            return new Routed(toolName, args, null, null);
        } else if (access == ToolAccess.Access.SUGGEST) {
            // 설정 영역을 저장하는 사람의 area 호출은 영역의 길이다 — 정의 쓰기가 아니다.
            if (args.containsKey("area") && ToolAccess.loadsForAreasOnly(toolName, roles)) {
                return new Routed(toolName, args, null, null);
            }
            why = WHY_ROLE;
        } else if (suggestOnly) {
            why = WHY_ASKED;
        } else {
            // 쓰는 호출에 근거 인자는 쓰이지 않는다 — 편집 도구의 인자가 아니다.
            args.remove("reason");
            args.remove("said");
            return new Routed(toolName, args, null, null);
        }
        Object reason = args.get("reason");
        if (reason == null || String.valueOf(reason).isBlank()) {
            return new Routed(toolName, args, null, "This call leaves a Suggestion instead of writing (" + why
                    + "), and a Suggestion needs `reason`: why the change should hold. Call " + toolName
                    + " again with the same arguments and reason.");
        }
        return new Routed(suggest, args, why, null);
    }

    // 결과에 제안이 된 까닭을 싣는다 — 쓰인 것으로 읽어 사람에게 "바꿨다" 고 말하지 않게.
    private static JsonNode withWhySuggested(JsonNode result, String why) {
        if (!(result.get("content") instanceof ArrayNode content)) {
            return result;
        }
        for (JsonNode item : content) {
            if (!(item instanceof ObjectNode text) || !text.path("text").isTextual()) {
                continue;
            }
            try {
                JsonNode envelope = MAPPER.readTree(text.path("text").asText());
                if (envelope.path("data") instanceof ObjectNode data && data.has("applied")) {
                    data.put("suggestedBecause", why);
                    text.put("text", McpToolSupport.withEnvelope(MAPPER, text.path("text").asText(), envelope));
                    return result;
                }
            } catch (Exception e) {
                // 글이 JSON 이 아니면 그대로 둔다.
            }
        }
        return result;
    }

    private static boolean isTrue(Object value) {
        return value instanceof Boolean b ? b : value != null && "true".equalsIgnoreCase(String.valueOf(value).trim());
    }

    static final String WHY_ROLE = "your role cannot write this";
    static final String WHY_ASKED = "suggestOnly was asked";

    // why: 제안으로 보낸 까닭(쓰는 호출이면 null). refusal: 보내지 않고 거절할 까닭(보내면 null).
    record Routed(String name, Map<String, Object> arguments, String why, String refusal) {}

    private JsonNode dispatch(McpSession session, String toolName, Map<String, Object> arguments) {
        if (!offers(session.getSurface(), toolName)) {
            return toolResult("tool '" + toolName + "' is not available on the "
                    + session.getSurface().getServerName() + " surface", true);
        }
        session.getLock().lock();
        // write 응답에 실을 branch — fork 직후 핸들러가 실패해도 branch 는 이미 생겼으므로 오류 응답에도 싣는다.
        boolean write = false;
        boolean forkPending = false;
        // main pin 의 write 라도 채널 포인터에 이미 Branch 가 있으면 fork 없이 그것을 이어받는다 — created 는 fork 했을 때만 참이다.
        AtomicBoolean forked = new AtomicBoolean();
        String notice = null;
        try {
            // pin·fork 는 initialize 때의 Universe 를 보고 도구 표면은 그 사람의 지금 Universe 로 조립된다 — 그 사이 Universe 가
            // 바뀌었으면 한 호출이 두 Universe 를 섞는다.
            String universeChange = McpToolSupport.universeChange(session, settingService);
            if (universeChange != null) {
                recordRefused(session, toolName, arguments, universeChange);
                return toolResult(McpToolSupport.UNIVERSE_CHANGED_TEXT, true);
            }
            Long versionId = null;
            if (session.getSurface().isBranchScoped()) {
                McpGonePin.Gone gone = McpGonePin.repinMain(session, slVersionService, branchContextService);
                if (gone != null) {
                    notice = gone.notice(McpServer.branchCommand());
                    log.info("MCP forward: pin 한 Branch 가 사라져 main 으로 옮김 (userId={}, branch={}, {})",
                            session.getUserId(), gone.branchName(), gone.how());
                }
                write = BranchWriteTools.writes(toolName, arguments);
                // 설정 카드·Eval Case 파일 반입은 이름으로는 write 가 아니지만, Version 의 값을 실은 카드를 세울 때 핸들러가 Branch 를
                // 요구한다. 그때 fork 할 길이 없으면 카드가 main 의 versionId 를 싣고, 사람이 받아들인 결정이 main 에 쓰려다
                // version write guard 에 거절된다. fork 는 핸들러가 Branch 를 요구할 때만 한다. 물을 사람이 없는 client 의 카드는
                // 아무것도 쓰지 못하니 fork 하지 않는다 — 쓰이지 않을 Branch 가 남고 pin 이 옮겨 간다.
                boolean cardForks = BranchWriteTools.handlerGated(toolName) && McpPersonReach.current().canAsk();
                try {
                    // pin 검증 + main pin 이면 write 시 fork 예약
                    Resolved r = resolveVersionId(session, write || cardForks);
                    versionId = r.versionId();
                    forkPending = r.forkPending();
                } catch (StalePinException e) {
                    recordRefused(session, toolName, arguments, e.pin());
                    return toolResult(e.getMessage(), true);
                }
            }

            ToolCall call = ToolCall.builder()
                    .name(toolName)
                    .arguments(arguments == null ? Map.of() : arguments)
                    .build();

            String raw = switch (session.getSurface()) {
                case BOT, ONE -> {
                    AgentState state = session.botState();
                    state.setUserId(session.getUserId()); // runTest 등 userId 기반 핸들러용. read/write 는 versionId 만 쓰나 무해.
                    state.agentContext().setActingUserId(session.getUserId()); // initialize 가 검증한 operator = 이 호출의 행위자
                    state.agentContext().setAuditUniverseId(session.getUniverseId());
                    state.setVersionId(versionId); // 핸들러(read/write 공통)는 state.versionId 만 쓴다 — ThreadLocal 무관
                    // 이 표면의 시작점은 호출이다. Branch 가 매달린 session 의 Universe 로 푼다 — 지금 Universe 와 다르면 위에서 거절했다.
                    state.setStartCoordinate(new StartCoordinate(dbConnectionService
                            .defaultDbSourceForTurn(session.getUserId(), session.getUniverseId()).orElse(null)));
                    // fork 는 ToolDispatcher 가 Tool Policy 를 통과시킨 뒤에 한다 — 막힌 write 가 빈 Branch 를 남기고 pin 을 옮기지 않게.
                    // session 의 state 라 호출마다 다시 건다: 막혀서 안 쓰인 fork 가 다음 호출(read·Suggest 포함)에 남으면 안 된다.
                    state.setBranchForWrite(forkPending ? () -> forkAndPin(session, forked) : null);
                    // CreateBranch 는 main pin 일 때 agent 가 지은 이름으로 열고 이 session 을 그리로 옮긴다 — 열 길이 없으면 "이미 main 에
                    // 있다"고 답해 버린다. 이 호출에만 건다: opener 가 서 있으면 다른 쓰기는 main 보호로 거절된다.
                    state.setBranchOpener(ToolName.CREATE_BRANCH.matches(toolName) && session.isPinnedMain()
                            ? (name, description) -> openNamedAndPin(session, name, description, forked) : null);
                    // 채점(EditEval)·조회가 읽는 권한 속성 — access token 이 실은 값이 이 요청 스레드에 서 있다. 호출마다 다시 옮겨
                    // session 의 state 에 앞 호출의 값이 남지 않게 한다.
                    state.agentContext().setRequestAttributes(RequestAttributeContext.current());
                    state.setViaMcp(true); // 사람에게 카드를 내밀 화면이 없는 channel — Suggest 도구는 큐나 가이드로 답한다
                    // 이 표면의 쓰기는 client 의 elicitation 으로 묻는다 — 묻고 답한 줄이 같은 길을 적는다. 물을 길이 없으면 null 이다.
                    state.setWriteVia(McpPersonReach.current().via());
                    state.setMcpClientCanAsk(McpPersonReach.current().canAsk());
                    // 확인 카드는 물을 수 있고 반영할 수 있는 사람에게만 선다 — 아니면 지금처럼 큐에 남겨 반영할 사람이 판정한다.
                    state.setEvalCaseApplyOnConfirm(McpPersonReach.current().canAsk()
                            && !Collections.disjoint(AuthContext.getCurrentRoles(), SuggestionReviewService.JUDGES));
                    state.setMcpSessionId(session.getSessionId());
                    state.setCallingWorkflowId(McpServer.callingWorkflowId());
                    state.setQueryScope(session.isCallScoped() ? null
                            : AgentSqlService.sessionScope("mcp", session.getSessionId()));
                    // 콘솔 turn 과 같은 operator tools 라 같은 관리 화면 묶음에서 돈다 — 빠지면 "가림" 예외가 MCP 에서만 안 걸린다.
                    // tool 결과는 client 쪽 agent 대화로 남으므로 원본 예외는 받지 않는다(persists).
                    // 이 표면의 호출은 Trace 도 대화 기록도 만들지 않는다 — 조회까지 Audit Log 에 남긴다.
                    QuviRuntimeConfiguration config = botConfig(session, versionId);
                    ToolSurface<AgentState> surface = toolSurface(session, config);
                    if (!surface.handler().handles(toolName)) {
                        yield notOnSurface(session, config, toolName, arguments);
                    }
                    ToolDispatcher<AgentState> handler = surface.handler().recordingReads();
                    yield MaskingViewer.within(CONSOLE_TOOL_SCOPE, () -> handler.executeTool(state, call));
                }
                case DATA -> throw notControlPlane(session.getSurface());
            };
            if (raw == null) {
                return toolResult("No universe is configured for this operator.", true);
            }
            return withNotice(withBranch(toolResult(raw, isErrorResult(raw)), session, write || forked.get(),
                    forked.get()), notice);
        } catch (Exception e) {
            log.warn("MCP tools/call 실패 (tool={}, userId={})", toolName, session.getUserId(), e);
            String error = McpToolSupport.errorText(e);
            // dispatcher 는 UserActionRequiredException 말고는 던지지 않고 그것은 남기지 않는다 — 여기 온 호출은 줄이 없다.
            recordRefused(session, toolName, arguments, error);
            return withNotice(withBranch(toolResult(error, true), session, write || forked.get(), forked.get()),
                    notice);
        } finally {
            session.getLock().unlock();
        }
    }

    /** 연결의 Branch 가 바뀐 것을 결과 맨 앞에 싣는다 — agent 가 결과보다 먼저 읽고 사람에게 전하게. */
    private static JsonNode withNotice(JsonNode result, String notice) {
        if (notice != null && result.get("content") instanceof ArrayNode content) {
            ObjectNode item = content.insertObject(0).put("type", "text").put("text", notice);
            item.putObject("_meta").put(McpGonePin.NOTICE_META, true);
        }
        return result;
    }

    /**
     * @param forkPending main pin 위에서 Branch 에 쓸 수 있는 호출이라 fork 를 dispatch 안으로 미뤘는가 — 미뤘다고 fork 하는 것은
     *                    아니다({@link #forkAndPin}).
     */
    private record Resolved(Long versionId, boolean forkPending) {}

    /**
     * write 응답 끝에 이 write 가 떨어진 branch 를 붙인다. MCP 엔 quvi 화면의 branch 줄이 없어, 이것이 없으면
     * 사람이 {@code branch} prompt 에 넣을 이름을 서버 로그에서 찾아야 한다. fork 때만이 아니라 매 write 에 싣는
     * 이유: 재접속은 채널 포인터로 기존 branch 를 말없이 이어받아 fork 가 일어나지 않는다.
     */
    private JsonNode withBranch(JsonNode result, McpSession session, boolean write, boolean created) {
        // 다시 묻는 input_required 에는 content 가 없다 — branch 는 답을 받아 쓰는 호출의 결과에 실린다
        if (!write || session.isPinnedMain() || session.getPinnedVersionId() == null
                || !(result.get("content") instanceof ArrayNode content)) {
            return result;
        }
        ObjectNode branch = MAPPER.createObjectNode();
        branch.put("name", session.getPinnedBranchName());
        branch.put("versionId", session.getPinnedVersionId());
        branch.put("created", created);
        if (created) {
            branch.put("note", "This write started a new Semantic Layer Branch; the live main is unchanged. "
                    + "To continue on this branch from another session, the user runs the "
                    + McpServer.branchCommand() + " command with this name.");
        }
        ObjectNode wrapper = MAPPER.createObjectNode();
        wrapper.set("branch", branch);
        content.addObject()
                .put("type", "text")
                .put("text", McpToolSupport.serialize(MAPPER, wrapper));
        return result;
    }

    /** 운영 역할이 하나도 없는 사람의 호출은 {@link #callTool} 에 오지 않고 거절된다 — 그 거절의 막힌 줄. */
    public void recordNotForThisRole(McpSession session, String toolName, Map<String, Object> arguments) {
        recordRefused(session, toolName, arguments, NOT_FOR_THIS_ROLE);
    }

    // 이 표면의 호출은 dispatcher 만 남긴다 — 그 앞에서 끊긴 호출(쓰기 포함)은 여기서 남기지 않으면 어디에도 없다.
    private void recordRefused(McpSession session, String toolName, Map<String, Object> arguments, String reason) {
        ToolDispatcher.recordRefusedBeforeDispatch(auditLogService, session.getUserId(), toolName, arguments, reason);
    }

    /** pin 이 더 이상 유효하지 않을 때 — 다른 branch 로 fallback 하지 않고 호출을 끊는다. */
    private static class StalePinException extends RuntimeException {
        private final String pin;

        StalePinException(String message, String pin) {
            super(message);
            this.pin = pin;
        }

        String pin() {
            return pin;
        }
    }

    /**
     * 이 호출이 쓸 versionId 를 정한다 — <b>session pin 이 유일한 출처</b>다. 여기서 {@code mostRecentSessionId}
     * (운영자의 최근 TUI session)를 다시 보지 않는 것이 요점: 그래야 운영자가 TUI 에서 session·branch 를 전환해도
     * 이 session 의 read·write·runTest 가 같은 branch 를 계속 본다.
     *
     * <ul>
     *   <li>non-main pin → 살아 있는(ACTIVE·PR_OPEN)·non-main·같은 Universe 인지 재검증. 머지·닫힘·삭제된 pin 은 호출자가
     *       이미 main 으로 옮겼다({@link McpGonePin}). 여기 남는 깨진 pin 은 다른 Universe 의 것뿐이고
     *       {@link StalePinException} — <b>다른 branch 로 옮기지 않는다:</b> 다른 Universe 의 일을 이 Universe 에서 잇게 된다.
     *       PR 이 열려 얼린 branch 는 stale 이 아니다 — read 는 그대로 통과하고, write 는 write 게이트까지 가서
     *       "PR 을 취소하면 재개" 이유로 거절된다. 채널 포인터도 그 branch 에 머무므로 여기서 끊으면 재접속이
     *       같은 branch 에 다시 pin 한 뒤 또 끊는다.
     *   <li>main pin + write → main 직접 write 금지라 fork 후 pin 승격 + <b>MCP 채널 포인터에 기록</b>
     *       (재접속이 이 branch 를 이어받게). fork 는 여기서 하지 않고 {@link #forkAndPin} 으로 dispatch 에 맡긴다.
     *   <li>main pin + read → main 그대로. read 만 하는 session 이 쓰레기 branch 를 만들지 않는다.
     * </ul>
     */
    private Resolved resolveVersionId(McpSession session, boolean forWrite) {
        Long pinned = session.getPinnedVersionId();

        if (pinned != null && !session.isPinnedMain()) {
            LayerVersion v = slVersionService.findVersionById(pinned).orElse(null);
            boolean valid = v != null
                    && (v.getStatus() == LayerVersionStatus.ACTIVE || v.getStatus() == LayerVersionStatus.PR_OPEN)
                    && !MAIN.equalsIgnoreCase(v.getBranchName())
                    && (session.getUniverseId() == null
                        || Objects.equals(session.getUniverseId(), v.getUniverseId()));
            if (!valid) {
                String pin = "stale pin: branch '" + session.getPinnedBranchName() + "' (versionId=" + pinned + ")";
                throw new StalePinException(
                        "pinned branch '" + session.getPinnedBranchName() + "' (versionId=" + pinned
                                + ") is not an active branch of this connection's universe. Ask the user to run the "
                                + McpServer.branchCommand()
                                + " command to pick a branch of this universe (or 'main'). "
                                + "Refusing to move to another branch so that edits cannot silently land on the "
                                + "wrong target.", pin);
            }
            return new Resolved(pinned, false);
        }

        // main pin 은 "지금 배포된 main" 이다 — initialize 때 잡은 versionId 를 쓰면 merge 뒤에는 은퇴한 Version 을 읽고, 그 뒤의 write
        // 는 지금 main 에서 fork 해 읽은 것과 고치는 Branch 가 다른 Version 에서 온다.
        if (pinned != null && session.getUniverseId() != null) {
            Long current = slVersionService.findMainVersionForUniverse(session.getUniverseId())
                    .map(LayerVersion::getVersionId).orElse(pinned);
            if (!current.equals(pinned)) {
                session.pinBranch(current, session.getPinnedBranchName(), true);
                pinned = current;
            }
        }
        return new Resolved(pinned, forWrite);
    }

    /**
     * main pin(또는 pin 미확립) 상태의 첫 write — non-main 으로 격리 후 승격. 계약: session lock 아래에서 부른다. fork 했을 때만
     * {@code forked} 를 세운다.
     * session 없는 revision 은 요청마다 session(과 lock)이 새로라 그 lock 은 같은 사람의 동시 요청을 못 줄 세운다 — 그래서 fork 는
     * (사람, Universe) 단위로 따로 줄 세우고, lock 을 잡은 뒤 포인터를 다시 읽어 그 사이 다른 요청·session 이 남긴 branch 가 있으면
     * 새로 fork 하지 않고 그것을 이어받는다(session revision 도 같다). instance 가 여럿이면 이 lock 은 그 JVM 안에서만 선다.
     */
    private Long forkAndPin(McpSession session, AtomicBoolean forked) {
        Long universeId = session.getUniverseId();
        Lock fork = FORK_LOCKS.get(session.getUserId() + ":" + universeId);
        fork.lock();
        try {
            BranchContextService.BranchSnapshot recorded =
                    branchContextService.resolveMcpBranch(session.getUserId(), universeId);
            if (recorded != null && recorded.versionId() != null && !recorded.isMain()) {
                session.pinBranch(recorded.versionId(), recorded.branchName(), false);
                log.info("MCP forward: 채널 포인터의 branch 를 fork 없이 이어받음 (userId={}, branch={})",
                        session.getUserId(), recorded.branchName());
                return recorded.versionId();
            }
            BranchContextService.EnsureResult created =
                    branchContextService.forkBranchForUser(session.getUserId(), universeId);
            session.pinBranch(created.versionId(), created.branchName(), false);
            forked.set(true);
            // MCP 채널 포인터에 남긴다 — session 이 죽고 재접속해도 이 branch 를 이어받게.
            branchContextService.rememberMcpBranch(session.getUserId(), universeId, created.versionId());
            log.info("MCP forward: main pin session 의 첫 write — fork 후 pin (userId={}, branch={})",
                    session.getUserId(), created.branchName());
            return created.versionId();
        } finally {
            fork.unlock();
        }
    }

    /**
     * CreateBranch 가 main pin 에서 연 Branch — fork 와 같이 채널 포인터에 남겨 재접속에도 잇는다. 이름이 열린 Branch 의 것이면
     * {@code BusinessException} 으로 거절하고 pin 은 main 에 남는다: 이 표면에는 사람이 있으니 번호를 붙여 여는 사람 없는 run 의
     * 길을 타지 않는다.
     */
    private Long openNamedAndPin(McpSession session, String name, String description, AtomicBoolean forked) {
        Long universeId = session.getUniverseId();
        Lock fork = FORK_LOCKS.get(session.getUserId() + ":" + universeId);
        fork.lock();
        try {
            LayerVersion main = slVersionService.findMainVersionForUniverse(universeId)
                    .orElseThrow(() -> new IllegalStateException("No main version for universeId=" + universeId));
            LayerVersion branch = slVersionService.createBranchForUniverse(universeId, name, description,
                    session.getUserId(), main.getVersionId());
            session.pinBranch(branch.getVersionId(), branch.getBranchName(), false);
            branchContextService.rememberMcpBranch(session.getUserId(), universeId, branch.getVersionId());
            forked.set(true);
            return branch.getVersionId();
        } finally {
            fork.unlock();
        }
    }

    /**
     * 이 표면의 tool 인가 — 아니면 그 이름의 {@code tools/call} 은 실행 실패가 아니라 프로토콜 오류다. agent 가 받을 수 있는 도구
     * (agent 의 Node 에 핸들러가 서는 것)와 등록된 외부 MCP 서버의 도구면 이 표면의 것으로 받는다: 그 사람의 agent 에 실리지
     * 않았거나 Tool Policy 가 막은 도구는 {@link #notOnSurface} 나 dispatcher 가 이유와 함께 거절한다. 명시 switch — "else = 다른
     * 표면" 금지.
     */
    public boolean offers(McpSurface surface, String toolName) {
        return switch (surface) {
            // quvi-data 의 도구 전부로 재면 Orchestrator 의 것(OpenInCanvas 등)처럼 이 표면에 결코 실리지 않는 이름이 실행 실패로 돌아간다.
            case BOT, ONE -> toolName != null
                    && (NodeToolHandlers.handles(NodeType.QUVI_BOT, toolName)
                        || mcpToolRegistry.contains(toolName));
            case DATA -> throw notControlPlane(surface);
        };
    }

    private static IllegalArgumentException notControlPlane(McpSurface surface) {
        return new IllegalArgumentException(surface + " is not served here — see McpDataPlaneService / McpDataEndpointToolService");
    }

    private ToolSurface<AgentState> buildBotSurface(McpSession session, Long versionId) {
        return toolSurface(session, botConfig(session, versionId));
    }

    // 문 하나는 편집 도구와 Suggest 짝을 한 이름으로 싣는다 — 목록과 호출이 같은 조립을 탄다.
    private ToolSurface<AgentState> toolSurface(McpSession session, QuviRuntimeConfiguration config) {
        return componentFactory.buildOneDoorToolSurface(config, gateOf(session));
    }

    /** 이 표면의 AgentType 으로만 조립한다 — 표면 하나가 읽는 step 목록은 하나인데 tool call 마다 타는 경로다. */
    private QuviRuntimeConfiguration botConfig(McpSession session, Long versionId) {
        return configProvider.buildToolSurfaceConfiguration(session.getUserId(), versionId, AgentType.BOT);
    }

    // 문 하나의 operator tools 도 운영자 표면의 정책(quvi:<tool>)을 따른다 — 문을 합쳐도 걸어 둔 정책이 그대로 걸린다.
    private ToolCallGate gateOf(McpSession session) {
        return toolPolicyService.forSurface(session.getSurface().halfOf(true).getServerName());
    }

    /**
     * {@link #offers} 는 받았는데 이 사람의 표면에 없는 도구 — dispatcher 에 넘기면 배선이 없는 도구와 역할이 싣지 않는 도구가
     * 똑같이 "Unknown tool" 로 끝나, 부른 쪽은 무엇을 고칠지 모른다. Tool Policy 를 먼저 잰다: 숨기거나 막은 도구는 배선해도
     * 막히므로 배선 안내가 거짓이 된다.
     */
    private String notOnSurface(McpSession session, QuviRuntimeConfiguration config, String toolName,
                                Map<String, Object> arguments) {
        String name = ToolName.of(toolName).map(ToolName::wire).orElse(toolName);
        String refused = policyRefusal(session, name, arguments);
        if (refused != null) {
            return refused;
        }
        ComponentFactory.NotCarried why = componentFactory.whyNotCarried(config, name);
        String code;
        String reason;
        String message;
        if (why.cause() == ComponentFactory.NotCarried.Cause.ROLE) {
            code = ToolResponse.NOT_PERMITTED;
            reason = NOT_FOR_THIS_ROLE;
            message = why.standIn() != null
                    ? "Your role cannot write what " + name + " writes, so this connection offers " + why.standIn()
                            + " in its place: call " + why.standIn() + " with the same arguments to leave a "
                            + "Suggestion that a Semantic Layer Editor applies."
                    : "Your role does not carry " + name + " on the agent, so this connection does not offer it to "
                            + "you. A person whose role carries it can use it.";
        } else {
            code = ToolResponse.TOOL_NOT_AVAILABLE;
            reason = "tool definition is not available on this MCP surface";
            message = name + " is not available on this MCP server for this Universe.";
        }
        recordRefused(session, name, arguments, reason);
        log.info("MCP tools/call: 이 사람의 표면에 없는 도구 (tool={}, userId={}, reason={})",
                name, session.getUserId(), reason);
        return ToolResponse.error(code, message);
    }

    // 모르면 아니라고 본다 — 모르는 것을 경고하지 않는다.
    private boolean behindMain(McpSession session) {
        Long versionId = session.getPinnedVersionId();
        if (session.isPinnedMain() || versionId == null || session.getUniverseId() == null) {
            return false;
        }
        Long source = slVersionService.findVersionById(versionId).map(LayerVersion::getSourceVersionId).orElse(null);
        return source != null && slVersionService.findMainVersionForUniverse(session.getUniverseId())
                .map(main -> !source.equals(main.getVersionId())).orElse(false);
    }

    private boolean isErrorResult(String raw) {
        return McpToolSupport.isToolResponseError(MAPPER, raw);
    }

    private JsonNode toolResult(String text, boolean isError) {
        return McpToolSupport.toolResult(MAPPER, text, isError);
    }

    /**
     * 사람의 답을 받아 쓰기 전에 이 표면의 Tool Policy 를 다시 잰다 — 묻고 답하는 사이(최대 30분)에 숨겼거나 막은 도구는 첫 호출처럼
     * 거절한다. 카드의 [적용] 길은 dispatcher 를 지나지 않아 이 확인이 없으면 정책이 비켜 간다.
     *
     * @return 거절한 결과, 통과면 null
     */
    public JsonNode refusalByToolPolicy(McpSession session, String toolName, Map<String, Object> arguments) {
        String refused = policyRefusal(session, ToolName.of(toolName).map(ToolName::wire).orElse(toolName), arguments);
        return refused == null ? null : toolResult(refused, true);
    }

    private String policyRefusal(McpSession session, String name, Map<String, Object> arguments) {
        ToolCallGate.Decision decision = gateOf(session).check(session.getUserId(), name);
        if (decision.allowed()) {
            return null;
        }
        recordRefused(session, name, arguments, decision.reason());
        return ToolResponse.error(ToolResponse.NOT_PERMITTED, decision.message());
    }

    /**
     * 사람이 정한 것을 실행한 결과 — {@code decision} 이 받은 Branch 공급자를 부르면(Version 에 쓰는 결정) 그 결과 끝에 write 응답처럼
     * 떨어진 Branch 를 싣는다. 공급자는 {@code decision} 안에서만 부른다.
     */
    public JsonNode decide(McpSession session, Function<McpPersonDecision.DecisionBranch, JsonNode> decision) {
        AtomicBoolean wrote = new AtomicBoolean();
        AtomicBoolean forked = new AtomicBoolean();
        AtomicReference<String> notice = new AtomicReference<>();
        JsonNode result = decision.apply(new McpPersonDecision.DecisionBranch() {
            @Override
            public Long get() {
                wrote.set(true);
                return branchForDecision(session, forked, notice);
            }

            @Override
            public String notice() {
                return notice.get();
            }

            @Override
            public String switchTo(long versionId) {
                String done = switchPin(session, versionId);
                wrote.set(true);
                return done;
            }
        });
        return withNotice(withBranch(result, session, wrote.get(), forked.get()), notice.get());
    }

    /**
     * 사람이 직접 한 호출의 switchBranch 카드를 받아들인 결정 — {@code branch} prompt 처럼 session pin 과 채널 포인터를 함께 옮긴다.
     * main 이면 포인터를 비워 다음 write 가 새로 fork 한다. 카드를 세운 뒤(최대 30분) 닫히거나 다른 Universe 의 것이 됐으면 옮기지 않고
     * 거절한다 — 다른 Branch 로 대신 옮기지 않는다.
     */
    private String switchPin(McpSession session, long versionId) {
        session.getLock().lock();
        try {
            Long universeId = session.getUniverseId();
            LayerVersion v = slVersionService.findVersionById(versionId).orElse(null);
            if (v == null || universeId == null || !Objects.equals(universeId, v.getUniverseId())) {
                throw switchRefused(session, versionId, null, "No version " + versionId
                        + " in this connection's Universe — nothing was changed");
            }
            if (MAIN.equals(v.getBranchName())) {
                LayerVersion main = slVersionService.findMainVersionForUniverse(universeId).orElse(v);
                session.pinBranch(main.getVersionId(), MAIN, true);
                branchContextService.forgetMcpBranch(session.getUserId(), universeId);
                switched(session, MAIN, main.getVersionId());
                return "Now reading main. main is never written directly — the next edit starts a new Branch. Read "
                        + "again before editing: main can differ from the previous Branch.";
            }
            if (v.getStatus() != LayerVersionStatus.ACTIVE && v.getStatus() != LayerVersionStatus.PR_OPEN) {
                throw switchRefused(session, versionId, v.getBranchName(), v.getBranchName()
                        + " is no longer open (status " + v.getStatus() + ") — nothing was changed");
            }
            session.pinBranch(v.getVersionId(), v.getBranchName(), false);
            branchContextService.rememberMcpBranch(session.getUserId(), universeId, v.getVersionId());
            switched(session, v.getBranchName(), v.getVersionId());
            return "Switched to Branch " + v.getBranchName() + ". Edits from now on land there, including after a "
                    + "reconnect. Read again before editing: its content can differ from the previous Branch.";
        } finally {
            session.getLock().unlock();
        }
    }

    // branch prompt 의 줄과 같은 Action·Target 이다 — 같은 Branch 옮기기를 어느 길로 했든 한 필터에 걸린다.
    private void switched(McpSession session, String branchName, Long versionId) {
        auditLogService.recordAs(session.getUserId(), AuditLogService.ACTION_BRANCH_SWITCH, "Branch " + branchName,
                true, null, SWITCH_SUMMARY + " universeId=" + session.getUniverseId() + " versionId=" + versionId);
        log.info("MCP forward: switchBranch 카드로 옮김 (userId={}, branch={})", session.getUserId(), branchName);
    }

    private BusinessException switchRefused(McpSession session, long versionId, String branchName, String reason) {
        auditLogService.recordAs(session.getUserId(), AuditLogService.ACTION_BRANCH_SWITCH,
                branchName == null ? null : "Branch " + branchName, false, reason,
                SWITCH_SUMMARY + " universeId=" + session.getUniverseId() + " versionId=" + versionId);
        return new BusinessException(ExceptionMessage.INVALID_INPUT, reason);
    }

    // 확인을 받는 도구 가운데 미리보기 때 fork 하지 않은 것(카드만 세우는 도구)이 사람의 답을 받은 뒤 쓸 Branch — main pin 이면 첫 write
    // 처럼 fork 하고 pin 을 옮긴다. 묻고 답하는 사이(최대 30분)에 Branch 가 머지·닫힘·삭제됐으면 tools/call 처럼 먼저 지금 main 으로
    // 옮긴다 — 안 옮기면 사라진 Branch 를 쓰기 경로에 넘겨 version write guard 가 거절하고, 사람이 받아들인 결정이 아무것도 못 쓴다.
    private Long branchForDecision(McpSession session, AtomicBoolean forked, AtomicReference<String> notice) {
        session.getLock().lock();
        try {
            McpGonePin.Gone gone = McpGonePin.repinMain(session, slVersionService, branchContextService);
            if (gone != null) {
                notice.set(gone.notice(McpServer.branchCommand()));
                log.info("MCP forward: 결정이 쓸 Branch 가 사라져 main 으로 옮김 (userId={}, branch={}, {})",
                        session.getUserId(), gone.branchName(), gone.how());
            }
            return session.isPinnedMain() ? forkAndPin(session, forked) : session.getPinnedVersionId();
        } finally {
            session.getLock().unlock();
        }
    }
}
