package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.i18n.PersonUiLanguage;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.service.agent.AgentStepConfig;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import static com.daquv.quvi.service.mcp.server.McpToolSupport.caseInsensitiveNames;

/**
 * MCP 정방향 서버 <b>데이터 표면</b>({@code /mcp/data}) — 밖의 agent 가 데이터를 얻는 결정적 도구들이다. 이 서비스는 LLM 을
 * 부르지 않는다.
 *
 * <p>질의 agent 자리의 도구 — {@code ListTables}·{@code GetTableSchema}·{@code ExecuteSql}·{@code RetrieveCodeMapping}.
 * 정의는 그 자리(SQL_AGENT step)에 link 된 것 그대로다. 조회는 그 사람에게 닫힌 표를 빼고, 실행은 DB 브라우저 편집기와 같은
 * 관문을 지나며, 결과는 열람자의 역할대로 가린다. {@code ExecuteSql} 의 이어 읽기 번호는 이 MCP session 의 것이다. 그 행으로 부른
 * 쪽이 쓴 답 문장의 숫자를 채우는 일은 {@code MakeDataResponse}, 그 SQL 을 다시 돌 수 있게 두는 일은 {@code CreateDataEndpoint}
 * 가 맡는다.
 *
 * <p>신원은 그 사람이 동의해 내준 access token 이다 — 인자에 신원을 닮은 칸을 두지 않는다(model 출력이 신원이 된다).
 * 이 사람이 부를 수 없는 도구는 목록에서 빠진다(Tool Policy, 표면 이름 {@code quvi-data:<tool>} 이 먼저다).
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpDataPlaneService {

    public static final String TOOL_LIST_TABLES = ToolName.LIST_TABLES.wire();
    public static final String TOOL_MAKE_DATA_RESPONSE = McpDataResponseTool.TOOL;
    // 광고하지 않는 칸 — Starter Question 확인 실행의 turn 이면 Orchestrator 가 박는다. 그 turn 도 사람이 묻는 turn 이 아니다.
    public static final String ARG_STARTER_CHECK = "starterCheck";

    static final long DIRECT_LOCK_WAIT_MS = 10_000;

    // 한 질문의 도구 호출마다 main version·runtime 설정·직접 도구 표면을 다시 짓지 않게 session 이 이만큼 든다. 관문은 판정마다
    // Tool Policy 를 다시 읽어 여기 묶이지 않는다 — 늦게 따라오는 것은 Setting·main version·pipeline step 의 바뀜이고, 그 늦음이
    // 이 시간 안이다.
    static final long BUILD_TTL_MS = 30_000;

    /** 질의 agent 자리의 도구 가운데 밖에 내는 것 — 제품이 정하는 후보다. 누구에게 열지는 Tool Policy 가 정한다. */
    private static final List<ToolName> DIRECT_TOOLS_IN_ORDER =
            List.of(ToolName.GET_TABLE_SCHEMA, ToolName.EXECUTE_SQL, ToolName.RETRIEVE_CODE_MAPPING);
    static final Set<String> DIRECT_TOOLS = caseInsensitiveNames(
            DIRECT_TOOLS_IN_ORDER.stream().map(ToolName::wire).toArray(String[]::new));

    /** 이 표면이 밖에 내는 tool 이름 전부 — MCP Gateway 가 표면 정책을 걸 자리로 보인다. */
    public static Set<String> catalog() {
        Set<String> all = caseInsensitiveNames(TOOL_LIST_TABLES, TOOL_MAKE_DATA_RESPONSE);
        all.addAll(DIRECT_TOOLS);
        all.addAll(McpDataEndpointCatalog.names());
        all.addAll(McpNotificationCatalog.names());
        all.addAll(McpVocCatalog.names());
        return all;
    }

    /** {@link #catalog()} 를 사람이 읽는 순서로 — 같은 이름 집합이다(테스트가 잠근다). */
    public static List<String> catalogInOrder() {
        List<String> ordered = new ArrayList<>(List.of(TOOL_MAKE_DATA_RESPONSE, TOOL_LIST_TABLES));
        DIRECT_TOOLS_IN_ORDER.forEach(t -> ordered.add(t.wire()));
        ordered.addAll(McpDataEndpointCatalog.names());
        ordered.addAll(McpNotificationCatalog.names());
        ordered.addAll(McpVocCatalog.names());
        return ordered;
    }

    /**
     * {@link #catalogInOrder()} 가운데 그 배선과 받는 곳에서 {@code tools/list} 에 설 수 있는 것 — Tool Policy 는 재지 않는다.
     * 질의 agent 자리의 도구는 SQL_AGENT step 에 link 된 것만, 알림 도구는 Universe 에 받는 곳이 있을 때만 선다.
     */
    public static List<String> catalogInOrder(Collection<String> sqlAgentTools, boolean recipients) {
        Set<String> linked = caseInsensitiveNames(sqlAgentTools.toArray(String[]::new));
        return catalogInOrder().stream()
                .filter(t -> !DIRECT_TOOLS.contains(t) || linked.contains(t))
                .filter(t -> recipients || !McpNotificationCatalog.names().contains(t))
                .toList();
    }

    // 직접 도구(ListTables 포함) 밖에서 이 서비스가 스스로 답하는 도구.
    private static final List<String> OWN_TOOLS = List.of(TOOL_MAKE_DATA_RESPONSE);

    // 조회 — 결과는 부른 대화가 든다. 여기 없는 이름(알림·Data Endpoint 등록·갱신·삭제, 새로 붙는 도구)은 조작이다.
    private static final Set<String> READS = caseInsensitiveNames(TOOL_MAKE_DATA_RESPONSE, TOOL_LIST_TABLES,
            ToolName.GET_TABLE_SCHEMA.wire(), ToolName.EXECUTE_SQL.wire(), ToolName.RETRIEVE_CODE_MAPPING.wire());

    // Branch 를 읽는 연결이 내는 도구 — 그 Version 의 Semantic Layer 를 읽는 것뿐이다. 나머지는 main 에 서야 할 것을 남기거나 그
    // Version 을 읽지 않는다. 새 도구는 여기 넣기 전까지 그 연결에 서지 않는다.
    private static final Set<String> BRANCH_READS = caseInsensitiveNames(TOOL_LIST_TABLES,
            ToolName.GET_TABLE_SCHEMA.wire(), ToolName.EXECUTE_SQL.wire(), ToolName.RETRIEVE_CODE_MAPPING.wire(),
            TOOL_MAKE_DATA_RESPONSE);

    /** URL 로 Branch 를 읽는 연결에 그 도구가 서는가. */
    public static boolean readsTheBranch(String tool) {
        return tool != null && BRANCH_READS.contains(tool);
    }

    /** {@link #catalog()} 의 이름이 조회인가 — 이 표면의 이름을 조회와 조작으로 가르는 자리는 여기 하나다. */
    public static boolean isRead(String tool) {
        return tool != null && (READS.contains(tool) || McpDataEndpointCatalog.isRead(tool)
                || McpStarterQuestionCatalog.names().contains(tool) || McpScreenToolCatalog.reads().contains(tool)
                || McpAuditLogCatalog.names().contains(tool));
    }

    /**
     * Orchestrator 가 모델에게 내지 않는 도구 — 시작 질문 읽기({@code ListStarterQuestions})는 빈 화면이 읽는 길이라 모델이 쓸 일이
     * 없다. Audit Log 도구 둘({@code ReadAuditLog}·{@code ExportAuditLog})은 quring 의 turn 이 두 기록을 함께 읽으려고 둔 것이다.
     * 모델에게도 내는 화면 도구({@link McpScreenToolCatalog#forModel})는 그 채팅에서 web_quvi 의 화면이 하는 일이고, 쓰는 것은 그
     * Orchestrator 가 물을 길이 없어 어차피 거절된다(MSF-SC6). 밖의 agent 에게는 그대로 열려 있다.
     */
    public static boolean hiddenFromOrchestrator(String tool) {
        return McpStarterQuestionCatalog.TOOL_LIST_STARTER_QUESTIONS.equalsIgnoreCase(tool)
                || McpAuditLogCatalog.names().stream().anyMatch(name -> name.equalsIgnoreCase(tool))
                || McpScreenToolCatalog.forModel().stream().anyMatch(name -> name.equalsIgnoreCase(tool));
    }

    private final QuviRuntimeConfigurationProvider configProvider;
    private final ComponentFactory componentFactory;
    private final SettingService settingService;
    private final SlVersionService slVersionService;
    private final ToolPolicyService toolPolicyService;
    /** Spring 의 ObjectMapper — REST wire 와 같은 직렬화(날짜 형식·BigDecimal 표기)를 낸다. */
    private final ObjectMapper objectMapper;
    private final McpDataResponseTool dataResponseTool;
    private final AuditLogService auditLogService;
    private final InquiryPurposeGate inquiryPurposeGate;

    // 생성자 밖에서 — 없으면 실패 문장이 한국어로 나간다(손으로 만든 test service).
    private PersonUiLanguage personUiLanguage;

    @Autowired(required = false)
    void setPersonUiLanguage(PersonUiLanguage personUiLanguage) {
        this.personUiLanguage = personUiLanguage;
    }

    // 생성자 밖에서 — 없으면 ListTables 가 제품의 설명으로 선다(손으로 만든 test service).
    private ToolTuningService toolTuningService;

    @Autowired(required = false)
    void setToolTuningService(ToolTuningService toolTuningService) {
        this.toolTuningService = toolTuningService;
    }

    // 구성요소 주소를 켠 배포인가 — 켜면 도구의 답이 구성요소마다 자기 주소를 싣는다.
    @Value("${" + McpServer.PROPERTY_COMPONENT_ADDRESSES + ":false}")
    private boolean componentAddresses;

    // 테스트가 실제로 자지 않고 시계를 앞당기는 자리.
    LongSupplier nanoClock = System::nanoTime;

    // 같은 MCP session 의 직접 도구가 앞 호출을 기다리는 상한 — 호출자 client 의 타임아웃(보통 수십 초)보다 짧아야 거절이 닿는다.
    long directLockWaitMs = DIRECT_LOCK_WAIT_MS;

    // ── tools/list ──────────────────────────────────────────────────────────

    public JsonNode listTools(McpSession session, String userId) {
        ToolCallGate gate = gate();
        InquiryPurposePolicy purpose = inquiryPurposeGate.policyForUser(userId);
        ArrayNode tools = objectMapper.createArrayNode();
        for (ObjectNode tool : ownTools()) {
            if (gate.check(userId, tool.path("name").asText()).allowed()) {
                tuneListTables(tool, session, userId);
                McpInquiryPurposeArgument.declare(objectMapper, tool, purpose);
                tools.add(tool);
            }
        }
        try {
            for (ToolDefinition def : directSurface(buildOf(session, userId)).definitions()) {
                if (!gate.check(userId, def.getName()).allowed()) {
                    continue;
                }
                ObjectNode listed = McpToolSupport.toMcpTool(objectMapper, def);
                McpInquiryPurposeArgument.declare(objectMapper, listed, purpose);
                tools.add(listed);
            }
        } catch (Exception e) {
            // 설정 미비 — 직접 도구 없이 degrade 한다. 직접 도구를 부르면 그 상세가 isError 로 간다.
            log.warn("MCP 데이터 표면: direct 도구 조립 실패 (userId={}): {}", userId, e.toString());
        }
        ObjectNode result = objectMapper.createObjectNode();
        result.set("tools", tools);
        return result;
    }

    // ListTables 의 정의는 배선이 아니라 이 표면이 짓는다 — 여기서 입히지 않으면 그 응답 규칙만 걸리고 설명은 빠진다.
    private void tuneListTables(ObjectNode tool, McpSession session, String userId) {
        if (toolTuningService == null || !TOOL_LIST_TABLES.equals(tool.path("name").asText())) {
            return;
        }
        try {
            toolTuningService.descriptionOf(buildOf(session, userId).versionId(), TOOL_LIST_TABLES)
                    .ifPresent(description -> tool.put("description", description));
        } catch (Exception e) {
            // 설정 미비 — 바로 뒤의 direct 도구 조립이 같은 까닭으로 실패해 WARN 을 남긴다.
            log.debug("MCP 데이터 표면: ListTables 설명을 읽을 version 이 없다 (userId={}): {}", userId, e.toString());
        }
    }

    /**
     * 이 사람의 {@code tools/list} 에 서는 이 표면 도구의 이름 — 사람이 읽는 화면용이라 질의 agent 자리의 도구를 조립하지
     * 않고 정책만 잰다.
     */
    public List<String> toolNamesFor(String userId) {
        ToolCallGate gate = gate();
        Set<String> own = caseInsensitiveNames(DIRECT_TOOLS.toArray(String[]::new));
        ownTools().forEach(tool -> own.add(tool.path("name").asText()));
        return catalogInOrder().stream()
                .filter(own::contains)
                .filter(name -> gate.check(userId, name).allowed())
                .toList();
    }

    private List<ObjectNode> ownTools() {
        List<ObjectNode> tools = new ArrayList<>();
        tools.add(tool(TOOL_LIST_TABLES,
                "List the tables you can query, as name and description. Pass `query` to keep only tables whose name "
                + "or description contains it. Read a table's columns, Expressions and Joins with GetTableSchema.",
                listTablesInputSchema()));
        tools.add(dataResponseTool.definition());
        return tools;
    }

    private ObjectNode tool(String name, String description, ObjectNode inputSchema) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("name", name);
        tool.put("description", description);
        tool.set("inputSchema", inputSchema);
        return tool;
    }

    // ── tools/call ──────────────────────────────────────────────────────────

    /**
     * @param userId   이 호출의 사람 — access token 의 주인
     * @param recordReads 조회를 Audit Log 에 남기는가 — 부른 쪽이 밖의 agent 면 참, 조회를 대화가 들고 있는
     *                    quvi-data 자신의 Orchestrator 면 거짓. 조작과 Tool Policy 거절은 어느 쪽이든 남는다
     * @param auditActor  이 호출이 남기는 줄의 행위자 — 사람이 부른 것이면 {@code userId}
     */
    public JsonNode callTool(McpSession session, String userId, String toolName, Map<String, Object> arguments,
                             boolean recordReads, String auditActor) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        return carryingPurpose(userId, toolName, args, () -> callToolCarrying(session, userId, toolName, args,
                recordReads, auditActor));
    }

    // 조회 목적은 token 이 아니라 인자로 온다 — 입구가 읽는 자리(요청의 속성)에 실어 그 호출 동안만 둔다.
    private JsonNode carryingPurpose(String userId, String toolName, Map<String, Object> args,
                                     Supplier<JsonNode> call) {
        RequestAttributes current = RequestAttributeContext.current();
        RequestAttributes carried = McpInquiryPurposeArgument.carry(inquiryPurposeGate.policyForUser(userId),
                current, toolName, args);
        return carried == current ? call.get() : RequestAttributeContext.supplyWith(carried, call);
    }

    private JsonNode callToolCarrying(McpSession session, String userId, String toolName, Map<String, Object> args,
                                      boolean recordReads, String auditActor) {
        if (!knows(toolName)) {
            return toolResult("tool '" + toolName + "' is not available on the "
                    + McpSurface.DATA.getServerName() + " surface", true);
        }
        toolName = canonicalName(toolName);
        if (DIRECT_TOOLS.contains(toolName) || TOOL_LIST_TABLES.equalsIgnoreCase(toolName)) {
            // 데이터를 읽는 직접 도구는 질문 입구를 지나지 않아 여기서 본다. 사람 없이 연 turn(Starter Question 확인 실행)의
            // Orchestrator 가 부른 것은 고를 사람이 없어 보지 않는다.
            if (ToolName.EXECUTE_SQL.wire().equalsIgnoreCase(toolName) && !byStarterCheck(recordReads, args)) {
                try {
                    // 밖의 agent 의 호출만 조회 한 줄이다 — quvi-data 자신의 Orchestrator 가 사람의 turn 안에서 부른 것은 그 turn 이 이미 받았다.
                    inquiryPurposeGate.admitExecuteSql(userId, RequestAttributeContext.current(), recordReads);
                } catch (BusinessException e) {
                    recordCall(auditActor, toolName, args, false, e.getMessage());
                    return refusal(userId, e, e.getMessage());
                }
            }
            return direct(session, userId, auditActor, toolName, args, recordReads);
        }
        // 공통 입구는 MCP 경로를 빼고 직접 도구처럼 dispatcher 를 지나지도 않는다 — 여기서 남기지 않으면 이 호출과 그 거절은
        // 어디에도 없다.
        ToolCallGate.Decision decision = gate().check(userId, toolName);
        if (!decision.allowed()) {
            recordCall(auditActor, toolName, args, false, decision.reason());
            return toolResult(decision.message(), true);
        }
        JsonNode result = switch (toolName) {
            case TOOL_MAKE_DATA_RESPONSE -> makeDataResponse(session, userId, args);
            default -> toolResult("tool '" + toolName + "' is not available", true);
        };
        if (recordReads) {
            boolean failed = result.path("isError").asBoolean(false);
            recordCall(auditActor, toolName, args, !failed,
                    failed ? result.path("content").path(0).path("text").asText("tool error") : null);
        }
        return result;
    }

    private static boolean byStarterCheck(boolean recordReads, Map<String, Object> args) {
        return !recordReads && Boolean.TRUE.equals(args.get(ARG_STARTER_CHECK));
    }

    private void recordCall(String auditActor, String toolName, Map<String, Object> args, boolean allowed,
                            String reason) {
        StringJoiner summary = new StringJoiner(" ");
        args.forEach((name, value) -> summary.add(name + "=" + AuditLogService.maskArgument(name, value)));
        auditLogService.recordAs(auditActor, "tool." + toolName, McpSurface.DATA.getServerName(), allowed, reason,
                summary.length() == 0 ? null : summary.toString());
    }

    public boolean knows(String toolName) {
        return toolName != null && (DIRECT_TOOLS.contains(toolName) || TOOL_LIST_TABLES.equalsIgnoreCase(toolName)
                || ownToolOf(toolName) != null);
    }

    /**
     * 이 표면이 받는 이름이면 상수의 철자, 아니면 받은 그대로. 이름은 {@link #catalog()} 처럼 대소문자를 가리지 않는다 — 받은
     * 철자로 Audit Log 에 남기면 조회가 Read 가 아닌 Other 로 보이고, 정책 이름·switch 도 한 이름을 보지 못한다.
     */
    static String canonicalName(String toolName) {
        for (ToolName direct : DIRECT_TOOLS_IN_ORDER) {
            if (direct.wire().equalsIgnoreCase(toolName)) {
                return direct.wire();
            }
        }
        if (TOOL_LIST_TABLES.equalsIgnoreCase(toolName)) {
            return TOOL_LIST_TABLES;
        }
        String own = ownToolOf(toolName);
        return own != null ? own : toolName;
    }

    private static String ownToolOf(String toolName) {
        return OWN_TOOLS.stream().filter(name -> name.equalsIgnoreCase(toolName)).findFirst().orElse(null);
    }

    /** 이 표면의 관문 — {@code quvi-data:<tool>} 정책이 있으면 그것, 없으면 tool 이름의 정책. */
    private ToolCallGate gate() {
        return toolPolicyService.forSurface(McpSurface.DATA.getServerName());
    }

    // 조회 목적이 없어 받지 않은 거절에 그 분류를 달아, 사람의 화면을 그리는 쪽이 목적 창을 열게 한다. 목적을 받는 Universe 면 무엇을 어떻게
    // 실어 다시 부르는지도 싣는다 — 받지 않는 Universe 의 거절은 달라지지 않는다.
    private JsonNode refusal(String userId, RuntimeException e, String text) {
        if (!(e instanceof BusinessException refused)
                || refused.getExceptionMessage() != ExceptionMessage.INQUIRY_PURPOSE_REQUIRED) {
            return toolResult(text, true);
        }
        InquiryPurposePolicy policy = inquiryPurposeGate.policyForUser(userId);
        ObjectNode result = (ObjectNode) toolResult(policy.enabled() ? text + McpInquiryPurposeArgument.refusalSentence(policy)
                : text, true);
        ObjectNode structured = objectMapper.createObjectNode()
                .put("errorCode", ExceptionMessage.INQUIRY_PURPOSE_REQUIRED.name());
        if (policy.enabled()) {
            structured.set(McpInquiryPurposeArgument.ARG, McpInquiryPurposeArgument.refusalHint(objectMapper, policy));
        }
        result.set("structuredContent", structured);
        return result;
    }

    private JsonNode makeDataResponse(McpSession session, String userId, Map<String, Object> args) {
        McpDataResponseTool.SqlAccess sqlAccess = McpDataResponseTool.SqlAccess.denied();
        boolean answerFirst = QuviSettingDefaults.DATA_RESPONSE_FALLBACK;
        try {
            McpDataSurfaceBuild build = buildOf(session, userId);
            Long versionId = build.versionId();
            QuviRuntimeConfiguration config = build.config();
            // SQL 표를 받을 자리와 따로 읽는다.
            answerFirst = config.dataResponseFallback();
            sqlAccess = sqlAccessOf(config, versionId, userId, session.isCallScoped() ? null
                    : AgentSqlService.sessionScope("mcp", session.getSessionId()));
            // 숫자를 손으로 적은 SELECT 가 확인된 값의 card 로 보이지 않게 — 이 session 에서 행을 읽은 문장만 받는다.
            if (!session.isCallScoped()) {
                sqlAccess = sqlAccess.withRanSql(new HashSet<>(session.dataState().executedSql()));
            }
        } catch (Exception e) {
            // 설정 미비 — SQL 표를 주면 그 사실이 거절로 간다.
            log.warn("MCP MakeDataResponse: SQL 자리 판정 실패 (userId={}): {}", userId, e.toString());
        }
        return dataResponseTool.call(userId, args, sqlAccess, answerFirst);
    }

    /** 설정을 읽지 못하면 닫힌 것으로 본다. */
    boolean executeSqlOpenTo(String userId) {
        try {
            Long versionId = mainVersionOf(userId);
            QuviRuntimeConfiguration config = configProvider.buildToolSurfaceConfiguration(
                    userId, versionId, AgentType.NL2SQL);
            return sqlAccessOf(config, versionId, userId, null).allowed();
        } catch (Exception e) {
            log.warn("MCP ExecuteSql 열림 판정 실패 (userId={}): {}", userId, e.toString());
            return false;
        }
    }

    // ExecuteSql 이 이 사람의 목록에 서는 조건 그대로 — SQL_AGENT 에 link 되었고 Tool Policy 가 연다.
    private McpDataResponseTool.SqlAccess sqlAccessOf(QuviRuntimeConfiguration config, Long versionId, String userId,
                                                      String queryScope) {
        if (!gate().check(userId, ToolName.EXECUTE_SQL.wire()).allowed()) {
            return McpDataResponseTool.SqlAccess.denied();
        }
        boolean linked = AgentStepConfig.linkedToolDefinitions(config.getAgentSteps(), NodeType.SQL_AGENT)
                .stream().anyMatch(d -> ToolName.EXECUTE_SQL.matches(d.getName()));
        return linked
                ? new McpDataResponseTool.SqlAccess(true, versionId, queryScope)
                : McpDataResponseTool.SqlAccess.denied();
    }

    // ── 직접 쓰기 ──────────────────────────────────────────────────────────

    /**
     * 질의 agent 자리의 도구를 그 연결이 읽는 Version(그 사람의 main, 또는 연결의 Branch) 위에서 — session lock 아래(이어 읽기
     * 번호가 session 의 것이다). 관문은 표면 정책으로 한 ToolDispatcher 가 재고, 막히면 그 사실이 Audit Log 에 남는다.
     */
    private JsonNode direct(McpSession session, String userId, String auditActor, String toolName,
                            Map<String, Object> args, boolean recordReads) {
        if (!lockDirect(session)) {
            String error = "another tool call in this MCP session is still running — retry shortly";
            if (recordReads || !ToolDispatcher.isReadOnly(toolName)) {
                ToolDispatcher.recordRefusedBeforeDispatch(auditLogService, auditActor, toolName, args, error);
            }
            return toolResult(error, true);
        }
        try {
            McpDataAgentState state = session.dataState();
            McpDataSurfaceBuild build = buildOf(session, userId);
            Long versionId = build.versionId();
            state.agentContext().setUserId(userId);
            state.agentContext().setActingUserId(userId);
            // session 의 state 는 호출마다 다시 쓴다 — 앞 호출의 행위자가 남지 않게 사람이 부른 것이어도 적는다.
            state.agentContext().setAuditActor(auditActor);
            state.agentContext().setAuditUniverseId(settingService.universeIdOf(userId));
            state.setVersionId(versionId);
            state.setQueryScope(session.isCallScoped() ? null
                    : AgentSqlService.sessionScope("mcp", session.getSessionId()));
            // 조회가 그 사람에게 닫힌 표를 빼는 데 읽는 값 — access token 이 든 권한 속성이 이 스레드에 서 있다.
            state.agentContext().setRequestAttributes(RequestAttributeContext.current());
            // 물을 길은 호출마다 다르다 — session 은 여러 호출이 잇는다.
            state.setPersonReach(McpPersonReach.current());
            McpBranchRead.Pin read = session.getReadBranch();
            state.setWriteRefusal(read == null ? null : McpBranchRead.writeRefusal(read));
            ToolCall call = ToolCall.builder().name(toolName).arguments(args).build();
            ToolDispatcher<ExecuteSqlState> handler = directSurface(build).handler();
            String raw = (recordReads ? handler.recordingReads() : handler).executeTool(state, call);
            if (ToolResponse.INTERNAL_ERROR.equals(ToolResponse.errorCode(raw))) {
                // 도구 계층이 예상 못 한 예외를 봉투에 담은 것 — 원문(driver·내부 주소)은 밖의 agent 에 내지 않고 그 ID 를 단 ERROR 줄에만 남긴다.
                String reason = ToolResponse.errorReason(raw);
                log.error("MCP 데이터 표면 direct 도구 실패 [오류 ID: {}] (tool={}, userId={}): {}",
                        AgentExceptions.currentReferenceId(), toolName, userId, reason);
                String shown = McpToolSupport.errorText(new IllegalStateException(reason));
                // 그 문장으로 갈면 dispatcher 가 건 응답 규칙이 지워진다 — 원문을 뺀 문장에 다시 건다.
                String envelope = ToolResponse.error(ToolResponse.INTERNAL_ERROR, shown);
                String tuned = handler.tune(state, toolName, envelope);
                return toolResult(tuned.equals(envelope) ? shown : tuned, true);
            }
            // URL 로 이름 붙인 Branch 는 연결이 스스로 고른 것이라 결과마다 알리지 않는다 — instructions 가 한 번 말한다.
            return withBranchRead(toolResult(raw, McpToolSupport.isToolResponseError(objectMapper, raw)), session,
                    read == null ? build.branch() : null);
        } catch (Exception e) {
            log.warn("MCP 데이터 표면 direct 도구 실패 (tool={}, userId={})", toolName, userId, e);
            String error = McpToolSupport.errorText(e);
            // versionId·도구 표면을 정하다 끊긴 호출은 dispatcher 를 지나지 않았다 — dispatcher 와 같은 기준으로 여기서 남긴다.
            if (recordReads || !ToolDispatcher.isReadOnly(toolName)) {
                ToolDispatcher.recordRefusedBeforeDispatch(auditLogService, auditActor, toolName, args, error);
            }
            return toolResult(error, true);
        } finally {
            session.getLock().unlock();
        }
    }

    /**
     * 사람이 승인한 쓰기를 이 표면의 길로 — 첫 호출처럼 Tool Policy 와 질문 목적 관문을 다시 지나고, 핸들러가 SX-C6 를 처음부터 다시
     * 판정한 뒤 그 사람으로 돈다. 돌기 전에 거절되면 {@link BusinessException}(4xx)을 던져 물음이 다시 답할 수 있게 남는다.
     */
    JsonNode runApprovedWrite(McpSession session, String userId, Map<String, Object> arguments) {
        return runApprovedWrite(session, userId, arguments, McpPersonReach.FORM);
    }

    /** @param via 승인이 온 길 — 그 쓰기의 줄에 남는다 */
    JsonNode runApprovedWrite(McpSession session, String userId, Map<String, Object> arguments, McpPersonReach via) {
        return carryingPurpose(userId, ToolName.EXECUTE_SQL.wire(), arguments,
                () -> runApprovedWriteCarrying(session, userId, arguments, via));
    }

    private JsonNode runApprovedWriteCarrying(McpSession session, String userId, Map<String, Object> arguments,
                                              McpPersonReach via) {
        String tool = ToolName.EXECUTE_SQL.wire();
        if (!executeSqlOpenTo(userId)) {
            recordCall(userId, tool, arguments, false, "ExecuteSql is not open to this person");
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "ExecuteSql is not available to this person on this surface — nothing was written.");
        }
        try {
            inquiryPurposeGate.admitExecuteSql(userId, RequestAttributeContext.current(), true);
        } catch (BusinessException e) {
            recordCall(userId, tool, arguments, false, e.getMessage());
            throw e;
        }
        McpDataAgentState state = session.dataState();
        JsonNode result;
        state.setWriteApproved(true);
        try (McpPersonReach.Scope ignored = McpPersonReach.open(via)) {
            result = direct(session, userId, userId, tool, arguments, true);
        } finally {
            state.setWriteApproved(false);
        }
        String raw = result.path("content").path(0).path("text").asText("");
        String code = ToolResponse.errorCode(raw);
        // 판정의 거절·Tool Policy 의 거절은 돌기 전이다 — 엔진의 거절(SQL_EXECUTION_ERROR)은 돈 뒤라 물음을 다 쓴 채 둔다.
        if (ToolResponse.INVALID_ARGUMENT.equals(code) || ToolResponse.NOT_PERMITTED.equals(code)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, ToolResponse.errorReason(raw));
        }
        return result;
    }

    // ExecuteSql 은 몇 분씩 lock 을 쥘 수 있다 — 끝없이 기다리면 client 가 이미 끊은 요청이 servlet 스레드를 붙잡고 쌓인다.
    private boolean lockDirect(McpSession session) {
        try {
            return session.getLock().tryLock(directLockWaitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 조립이 실패하면 던지고 session 에 아무것도 남기지 않는다 — 다음 호출이 다시 짓는다. */
    private McpDataSurfaceBuild buildOf(McpSession session, String userId) {
        long now = nanoClock.getAsLong();
        McpDataSurfaceBuild build = session.getDataBuild();
        Long branch = branchOf(session);
        boolean keepsCitations = keepsCitations(session);
        if (build != null && build.freshFor(userId, now, TimeUnit.MILLISECONDS.toNanos(BUILD_TTL_MS))
                && Objects.equals(build.branch(), branch) && build.keepsCitations() == keepsCitations) {
            return build;
        }
        Long versionId = branch != null ? branch : mainVersionOf(userId);
        QuviRuntimeConfiguration config = configProvider.buildToolSurfaceConfiguration(
                userId, versionId, AgentType.NL2SQL);
        McpDataSurfaceBuild built = new McpDataSurfaceBuild(userId, versionId, branch, keepsCitations, config, now);
        session.setDataBuild(built);
        return built;
    }

    private ToolSurface<ExecuteSqlState> directSurface(McpDataSurfaceBuild build) {
        ToolSurface<ExecuteSqlState> surface = build.surface();
        if (surface == null) {
            // 둘 다 아니면 옛 호출 그대로다 — 주소를 싣는 길은 켠 배포에서만 선다.
            surface = componentAddresses || build.keepsCitations()
                    ? componentFactory.buildDataToolSurface(build.config(), DIRECT_TOOLS, gate(),
                            componentAddresses ? settingService.universeIdOf(build.userId()) : null,
                            build.keepsCitations())
                    : componentFactory.buildDataToolSurface(build.config(), DIRECT_TOOLS, gate());
            build.keepSurface(surface);
        }
        return surface;
    }

    // 문 하나에서 operator tools 의 조회도 받는 사람은 여기서 읽은 설명·expr 을 편집 도구로 고쳐 쓴다. 이름이 양쪽에 있으면 데이터
    // 도구가 서므로, 벗겨 주면 원문을 읽을 자리가 없어 저장하는 순간 인용이 사라진다. DATA 연결에는 편집 도구가 없다.
    private static boolean keepsCitations(McpSession session) {
        return session.getSurface() == McpSurface.ONE
                && ToolAccess.of(ToolName.GET_TABLE_SCHEMA.wire(), AuthContext.getCurrentRoles()) == ToolAccess.Access.LOAD;
    }

    /** 이 연결이 데이터 도구로 읽는 Version — 구성요소 주소도 그것을 읽는다. 읽을 Version 이 없으면 null. */
    Long versionReadBy(McpSession session, String userId) {
        return buildOf(session, userId).versionId();
    }

    /**
     * 연결이 URL 로 읽는 Branch, 아니면 문 하나의 연결이 Branch 로 옮겼으면 그 Branch — 데이터 도구도 그 연결이 고치는 Semantic Layer 를 읽는다. 머지·닫힘·지움으로
     * 살아 있지 않거나 연결의 Universe 의 것이 아니면 null(main)이다 — 연결을 main 으로 옮기는 것은 operator tools 의 호출이 알리며 한다.
     */
    private Long branchOf(McpSession session) {
        if (session.getReadBranch() != null) {
            // 읽을 수 있는지는 호출마다 controller 가 먼저 쟀다 — 여기서 다시 재어 main 으로 떨어뜨리지 않는다.
            return session.getReadBranch().versionId();
        }
        return McpGonePin.liveBranchOf(session, slVersionService);
    }

    // Branch 로 읽은 결과에는 그 Branch 를 싣는다 — pin 은 사람마다 남은 포인터라, 다른 client 에서 옮긴 Branch 를 이 연결의
    // 데이터 답이 읽을 수 있다. 싣지 않으면 agent 는 머지되지 않은 정의로 낸 답을 배포된 것처럼 말한다.
    private JsonNode withBranchRead(JsonNode result, McpSession session, Long branch) {
        if (branch == null || !(result.get("content") instanceof ArrayNode content)) {
            return result;
        }
        String name = session.getPinnedBranchName();
        ObjectNode read = objectMapper.createObjectNode();
        read.put("name", name);
        read.put("versionId", branch);
        read.put("note", "This call read the Semantic Layer of Branch '" + name + "', which this connection is "
                + "pinned to, not the live main. Tell the person the answer follows that Branch's definitions; to "
                + "read main, the user runs " + McpServer.branchCommand() + " with 'main'.");
        ObjectNode wrapper = objectMapper.createObjectNode();
        wrapper.set("branch", read);
        content.addObject()
                .put("type", "text")
                .put("text", serialize(wrapper));
        return result;
    }

    /** 그 사람 Universe 의 main — 밖의 agent 는 배포된 Semantic Layer 를 읽는다. */
    private Long mainVersionOf(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            return null;
        }
        return slVersionService.findMainVersionForUniverse(universeId).map(v -> v.getVersionId()).orElse(null);
    }

    // ── schemas ─────────────────────────────────────────────────────────────

    static ObjectNode listTablesInputSchema() {
        ObjectMapper m = new ObjectMapper();
        ObjectNode schema = object(m);
        ObjectNode props = m.createObjectNode();
        props.set("query", string(m, "Keep only tables whose name or description contains this text. "
                + "Omit to list all."));
        schema.set("properties", props);
        return schema;
    }

    private static ObjectNode object(ObjectMapper m) {
        ObjectNode schema = m.createObjectNode();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        return schema;
    }

    private static ObjectNode string(ObjectMapper m, String description) {
        ObjectNode node = m.createObjectNode();
        node.put("type", "string");
        node.put("description", description);
        return node;
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private String serialize(JsonNode node) {
        return McpToolSupport.serialize(objectMapper, node);
    }

    private JsonNode toolResult(String text, boolean isError) {
        return McpToolSupport.toolResult(objectMapper, text, isError);
    }
}
