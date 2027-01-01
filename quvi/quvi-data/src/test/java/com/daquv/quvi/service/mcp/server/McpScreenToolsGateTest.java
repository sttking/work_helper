package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.McpServerController;
import com.daquv.quvi.controller.McpServerControllerBuilder;
import com.daquv.quvi.dto.dbbrowse.ShapedSqlDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Document;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Mode;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — a screen tool is offered to every client alike and marked app-only, and it goes through the same
 * doors as every data tool: Guardrail, the person's Tool Policy, the person's own Access Rules, one Audit Log line with
 * the person as actor. Each tool answers what quvi-data's own screen
 * request answers for the same person.
 *
 * <p>The controller, router, Guardrail, screen tool service, {@code ShapedSql} and
 * {@code TablePreview} are real; the
 * database side is faked at the SQL gateways and the executor, so nothing runs.
 *
 * Rule: MSF-SC1, MSF-SC2, MSF-SC3, MSF-SC5
 */
class McpScreenToolsGateTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE_ID = 7L;
    private static final String AUTHORED = "SELECT * FROM Orders";
    private static final String SHAPED = "SELECT * FROM sales.T002M235 WHERE (dept = 'A01')";
    private static final DbSource CONNECTION = DbSource.builder().id(7L).dbType(DbType.POSTGRESQL).databaseName("db")
            .build();

    private record AuditLine(String actor, String action, boolean allowed, String reason) {
    }

    private final List<AuditLine> audit = new ArrayList<>();
    private final List<SemanticSqlRequest> shapedFor = new ArrayList<>();
    /** The people the column filter's counting statement was shaped for. */
    private final List<String> countedFor = new ArrayList<>();
    /** Each statement the executor was handed, with the values bound to it. */
    private final List<String> executed = new ArrayList<>();
    private final GuardrailPolicyService guardrailPolicy = mock(GuardrailPolicyService.class);
    private ToolCallGate gate = ToolCallGate.ALLOW_ALL;
    private String gateRejection;
    private McpServerStreamStore streams;
    private McpSession session;
    /** chat 의 Orchestrator(첫 호출자 token)의 연결은 데이터 표면에 선다 — 그 밖의 연결은 문 하나다. */
    private McpSession firstPartySession;
    private DbBrowseService browse;
    private McpServerController withScreenTools;

    @BeforeEach
    void setUp() {
        AuditLogService auditLog = mock(AuditLogService.class);
        doAnswer(i -> audit.add(new AuditLine(i.getArgument(0), i.getArgument(1), i.getArgument(3), i.getArgument(4))))
                .when(auditLog).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        when(guardrailPolicy.current(any())).thenReturn(new Document(Mode.MONITOR, Map.of()));
        GuardrailService guardrail = new GuardrailService(guardrailPolicy, new GuardrailScope(settings, null),
                mock(GuardrailEventRepository.class), auditLog, JsonMappers.DEFAULT);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn((user, tool) -> gate.check(user, tool));

        browse = browseService();
        // 목록의 이름 Orders·Dept 는 DB 의 public.orders·dept 다 — 소스 binding 21 은 이 사람의 기본 소스(CONNECTION)다.
        McpScreenTables screenTables = new ScreenTablesFixture().person(USER, UNIVERSE_ID)
                .table(UNIVERSE_ID, new ScreenTablesFixture.Table(SEMANTIC_TABLE, BINDING, "public", TABLE,
                        Map.of(SEMANTIC_COLUMN, COLUMN)))
                .build();
        McpScreenToolService screenTools = new McpScreenToolService(
                List.of(new McpShapedSqlTool(browse), new McpTablePreviewTool(browse, screenTables)),
                policy, auditLog);

        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        McpSessionStore sessions = new McpSessionStore(streams, 3600L);
        session = sessions.create(McpSurface.ONE, USER, UNIVERSE_ID, true);
        firstPartySession = sessions.create(McpSurface.DATA, USER, UNIVERSE_ID, true);
        withScreenTools = controller(sessions, guardrail, auditLog, settings, screenTools);

        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(USER), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
    }

    private McpServerController controller(McpSessionStore sessions, GuardrailService guardrail,
                                           AuditLogService auditLog, SettingService settings,
                                           McpScreenToolService screenTools) {
        McpDataPlaneService plane = mock(McpDataPlaneService.class);
        ObjectNode listed = JsonMappers.DEFAULT.createObjectNode();
        listed.putArray("tools").addObject().put("name", "ExecuteSql");
        when(plane.listTools(any(), anyString())).thenReturn(listed);
        when(plane.knows(anyString())).thenAnswer(i -> "ExecuteSql".equals(i.getArgument(0)));
        JsonNode none = JsonMappers.DEFAULT.createObjectNode().set("tools", JsonMappers.DEFAULT.createArrayNode());
        McpDataEndpointToolService endpoints = mock(McpDataEndpointToolService.class);
        when(endpoints.listTools(anyString())).thenReturn(none);
        McpNotificationToolService notifications = mock(McpNotificationToolService.class);
        when(notifications.listTools(anyString())).thenReturn(none);
        McpVocToolService vocs = mock(McpVocToolService.class);
        when(vocs.listTools(anyString())).thenReturn(none);
        McpDataToolRouter router = new McpDataToolRouter(plane, endpoints, notifications, vocs, guardrail, auditLog,
                settings);
        router.setScreenTools(screenTools);
        return McpServerControllerBuilder.controller().sessionStore(sessions).streamStore(streams)
                .dataTools(router).build();
    }

    // The real service over faked SQL gateways and executor: what reaches the database is never asked for.
    private DbBrowseService browseService() {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenAnswer(i -> {
            shapedFor.add(i.getArgument(0));
            return gateRejection == null ? new SemanticSqlGateway.Rewritten(SHAPED, null, List.of(), List.of(),
                    Map.of(), Map.of(), Set.of(), null, null, null)
                    : new SemanticSqlGateway.Rewritten(null, gateRejection, List.of(), List.of(), Map.of(), Map.of(),
                            Set.of(), null, null, null);
        });
        when(semantic.toExecutable(any(), any())).thenReturn(new SemanticSqlGateway.Executable(
                ExecutableSqlFixtures.of(SHAPED), null, false, null, List.of(), false, true, List.of(),
                List.of(new AccessShaper.AppliedRule("T002M235", "where", "dept = 'A01'", "Orders", "my department")),
                List.of(), Set.of(), AUTHORED, List.of()));
        // The column filter's counting statement: the table read through the physical gateway, grouped by the executor.
        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq(TABLE), eq("public"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName(COLUMN).dataType("varchar").build()));
        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenAnswer(i -> {
            countedFor.add(i.getArgument(2));
            return new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of("SELECT * FROM orders WHERE dept = 'A01'"),
                    null, true, List.of(), Set.of("aggregate"),
                    List.of(new AccessShaper.AppliedRule("orders", "where", "dept = 'A01'", "Orders", "my department")));
        });
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(i -> {
            String sql = i.<ExecutableSql>getArgument(0).sql();
            executed.add(sql + " " + i.<SqlExecutor.BoundedRead>getArgument(2).params());
            SqlExecutor.RowBatchHandler handler = i.getArgument(5);
            if (sql.contains("quvi_count")) {
                handler.onHeader(List.of(new ColumnHeader("quvi_value", ColumnType.VARCHAR),
                        new ColumnHeader("quvi_count", ColumnType.BIGINT)));
                handler.onBatch(new ArrayList<>(List.<Object[]>of(new Object[]{"A01", 3L}, new Object[]{null, 1L})));
                return false;
            }
            handler.onHeader(List.of(new ColumnHeader(COLUMN, ColumnType.VARCHAR)));
            handler.onBatch(new ArrayList<>(List.<Object[]>of(new Object[]{"A01"}, new Object[]{"A01"})));
            return true;
        });
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        return new DbBrowseService(connections, mock(UniverseSourceViewService.class), mock(SettingService.class),
                catalog, executor, semantic, physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }

    private JsonNode rpc(McpServerController controller, boolean firstParty, String method,
                         String tool, Map<String, Object> arguments) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        ObjectNode params = body.putObject("params");
        if (tool != null) {
            params.put("name", tool).set("arguments", JsonMappers.DEFAULT.valueToTree(arguments));
        }
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader(McpServer.SESSION_HEADER, (firstParty ? firstPartySession : session).getSessionId());
        if (firstParty) {
            request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_FIRST_PARTY, Boolean.TRUE);
        }
        return (JsonNode) controller.door(body, request).getBody();
    }

    private List<String> listedNames(McpServerController controller, boolean firstParty) {
        List<String> names = new ArrayList<>();
        rpc(controller, firstParty, "tools/list", null, Map.of()).path("result").path("tools")
                .forEach(tool -> names.add(tool.path("name").asText()));
        return names;
    }

    private JsonNode shapedSql(McpServerController controller, Map<String, Object> arguments) {
        return rpc(controller, false, "tools/call", "ShapedSql", arguments);
    }

    private static final Map<String, Object> SQL = Map.of("sql", AUTHORED);
    private static final String TABLE = "orders";
    private static final String COLUMN = "dept";
    private static final String SEMANTIC_TABLE = "Orders";
    private static final String SEMANTIC_COLUMN = "Dept";
    private static final Long BINDING = 21L;
    private JsonNode tablePreview(McpServerController controller, Map<String, Object> arguments) {
        return rpc(controller, false, "tools/call", "TablePreview", arguments);
    }

    private static final Map<String, Object> FILTERED_PAGE = Map.of("table", SEMANTIC_TABLE, "limit", 2, "offset", 4,
            "sort", Map.of("column", SEMANTIC_COLUMN, "direction", "desc"),
            "filters", List.of(Map.of("column", COLUMN, "values", List.of("A01", "it's"), "includeNull", true)));

    @Test
    void theToolStandsAfterTheOthers_markedAppOnly() {
        JsonNode tools = rpc(withScreenTools, false, "tools/list", null, Map.of()).path("result").path("tools");

        assertThat(tools).hasSize(3);
        assertThat(tools.get(0).path("name").asText()).isEqualTo("ExecuteSql");
        JsonNode shaped = tools.get(1);
        assertThat(shaped.path("name").asText()).isEqualTo("ShapedSql");
        assertThat(shaped.path("_meta").path("ui").path("visibility").toString()).isEqualTo("[\"app\"]");
        assertThat(shaped.path("_meta").path("ui").path("resourceUri").asText()).isEqualTo(McpShapedSqlTool.UI_URI);
        assertThat(shaped.path("_meta").path(McpScreenTool.META_ROLE).asText()).isEqualTo("sql.shaped");
        assertThat(shaped.path("inputSchema").path("properties").fieldNames()).toIterable().containsExactly("sql");
        JsonNode preview = tools.get(2);
        assertThat(preview.path("name").asText()).isEqualTo("TablePreview");
        assertThat(preview.path("_meta").path("ui").path("visibility").toString())
                .as("the model asks for a table to be shown; the screen reads on").isEqualTo("[\"model\",\"app\"]");
        assertThat(preview.path("_meta").path("ui").path("resourceUri").asText()).isEqualTo(McpTablePreviewTool.UI_URI);
        assertThat(preview.path("inputSchema").path("properties").fieldNames()).toIterable()
                .containsExactly("table", "limit", "offset", "sort", "filters");
    }

    @Test
    void theSurfaceAnswersEveryClientAlike_noCallerGetsAListOfItsOwn() {
        assertThat(rpc(withScreenTools, true, "tools/list", null, Map.of()).toString())
                .isEqualTo(rpc(withScreenTools, false, "tools/list", null, Map.of()).toString());
    }

    @Test
    void aCallAnswersWhatTheEditorsOwnRequestAnswersForTheSamePerson() {
        JsonNode result = shapedSql(withScreenTools, SQL).path("result");

        assertThat(result.path("isError").asBoolean()).isFalse();
        JsonNode envelope = parse(result.path("content").path(0).path("text").asText());
        assertThat(envelope.path("success").asBoolean()).isTrue();
        ShapedSqlDto direct = browse.shapedSql(USER, null, AUTHORED);
        assertThat(envelope.path("data")).isEqualTo(JsonMappers.DEFAULT.valueToTree(direct));
        assertThat(envelope.path("data").path("sql").asText()).isEqualTo(SHAPED);
        assertThat(envelope.path("data").path("rules").path(0).path("semanticTable").asText()).isEqualTo("Orders");
    }

    @Test
    void theStatementIsShapedForTheTokensPerson_andNoArgumentCanNameAnotherOrASource() {
        shapedSql(withScreenTools, SQL);
        assertThat(shapedFor).extracting(SemanticSqlRequest::userId).containsExactly(USER);
        shapedFor.clear();

        for (String argument : List.of("userId", "user", "universeSourceId", "sourceId", "attributes")) {
            JsonNode result = shapedSql(withScreenTools, Map.of("sql", AUTHORED, argument, "other")).path("result");

            assertThat(result.path("isError").asBoolean()).as(argument).isTrue();
            assertThat(result.path("content").path(0).path("text").asText()).contains("'" + argument + "' is not an argument");
        }
        assertThat(shapedFor).isEmpty();
    }

    @Test
    void aCallWritesOneAuditLineWithThePersonAsActor() {
        shapedSql(withScreenTools, SQL);

        assertThat(audit).containsExactly(new AuditLine(USER, "tool.ShapedSql", true, null));
    }

    @Test
    void aToolPolicyThatHidesOrBlocksTheTool_leavesItOutOfTheListAndRefusesTheCall() {
        gate = (user, tool) -> "ShapedSql".equals(tool)
                ? ToolCallGate.Decision.deny("not for you", "Tool Policy: role") : ToolCallGate.Decision.ALLOW;

        assertThat(listedNames(withScreenTools, false)).containsExactly("ExecuteSql", "TablePreview");
        JsonNode result = shapedSql(withScreenTools, SQL).path("result");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText()).isEqualTo("not for you");
        assertThat(shapedFor).isEmpty();
        assertThat(audit).containsExactly(new AuditLine(USER, "tool.ShapedSql", false, "Tool Policy: role"));
    }

    @Test
    void aRefusalOfTheGateIsTheSentenceTheEditorWouldGive_andIsAudited() {
        gateRejection = "the table is not on this DB Source";

        JsonNode result = shapedSql(withScreenTools, SQL).path("result");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText()).contains("the table is not on this DB Source");
        assertThat(audit).extracting(AuditLine::allowed).containsExactly(false);
    }

    @Test
    void guardrailJudgesTheCallFirst_soABlockedCallNeverReachesTheTool() {
        when(guardrailPolicy.current(null)).thenReturn(new Document(Mode.ENFORCE, Map.of("rate",
                new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.RATE,
                        GuardrailRule.Action.BLOCK, true, List.of(), List.of(), 0, 60, List.of(), null, List.of()))));

        JsonNode result = shapedSql(withScreenTools, SQL).path("result");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(shapedFor).isEmpty();
    }

    @Test
    void aMissingSqlIsRefusedBeforeAnythingRuns() {
        JsonNode result = shapedSql(withScreenTools, Map.of()).path("result");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText()).contains("'sql' is required");
        assertThat(shapedFor).isEmpty();
    }

    @Test
    void tablePreviewAnswersWhatThePreviewsOwnRequestAnswersForTheSamePerson() {
        JsonNode result = tablePreview(withScreenTools, FILTERED_PAGE).path("result");

        assertThat(result.path("isError").asBoolean()).isFalse();
        // the screen reads the whole page from structuredContent; what the model reads has no row in it
        JsonNode envelope = result.path("structuredContent");
        assertThat(envelope.path("success").asBoolean()).isTrue();
        JsonNode modelText = parse(result.path("content").path(0).path("text").asText());
        assertThat(modelText.has("rows")).isFalse();
        assertThat(modelText.path("rowsInPage").asInt()).isEqualTo(2);
        assertThat(modelText.path("columns").toString()).isEqualTo("[\"" + COLUMN + "\"]");
        TablePreviewDto direct = browse.preview(USER, new TablePreviewRequest(BINDING, TABLE, "public", 2, 4,
                new TablePreviewRequest.SortSpec(COLUMN, "desc"),
                List.of(new TablePreviewRequest.ColumnFilter(COLUMN, List.of("A01", "it's"), true))));
        assertThat(envelope.path("data").toString()).isEqualTo(JsonMappers.DEFAULT.valueToTree(direct).toString());
        assertThat(envelope.path("data").path("rows").toString()).isEqualTo("[[\"A01\"],[\"A01\"]]");
        assertThat(envelope.path("data").path("truncated").asBoolean()).isTrue();
        assertThat(envelope.path("data").path("accessRules").path(0).path("table").asText()).isEqualTo("Orders");
        // Both reads sent one statement, with the picked values bound to it rather than written into it.
        assertThat(executed).hasSize(2).allSatisfy(statement -> assertThat(statement)
                .doesNotContain("'it''s'").contains("ORDER BY").endsWith("[A01, it's]"));
        assertThat(executed.get(0)).isEqualTo(executed.get(1));
    }

    @Test
    void tablePreviewReadsForTheTokensPerson_andNoArgumentCanNameAnotherOrASource() {
        tablePreview(withScreenTools, Map.of("table", SEMANTIC_TABLE));
        assertThat(countedFor).containsExactly(USER);
        countedFor.clear();

        for (String argument : List.of("userId", "user", "universeSourceId", "sourceId", "attributes", "schema")) {
            Map<String, Object> arguments = new LinkedHashMap<>(Map.of("table", SEMANTIC_TABLE));
            arguments.put(argument, "other");
            JsonNode result = tablePreview(withScreenTools, arguments).path("result");

            assertThat(result.path("isError").asBoolean()).as(argument).isTrue();
            assertThat(result.path("content").path(0).path("text").asText()).contains("'" + argument + "' is not an argument");
        }
        assertThat(countedFor).isEmpty();
        assertThat(executed).hasSize(1);
    }

    @Test
    void tablePreviewRefusesAMisshapenSortOrFilterBeforeAnythingRuns() {
        for (Map<String, Object> arguments : List.<Map<String, Object>>of(
                Map.of("limit", 10),
                Map.of("table", SEMANTIC_TABLE, "limit", "ten"),
                Map.of("table", SEMANTIC_TABLE, "offset", 1.5),
                Map.of("table", SEMANTIC_TABLE, "sort", "dept"),
                Map.of("table", SEMANTIC_TABLE, "sort", Map.of("direction", "desc")),
                Map.of("table", SEMANTIC_TABLE, "sort", Map.of("column", COLUMN, "userId", "other")),
                Map.of("table", SEMANTIC_TABLE, "filters", Map.of("column", COLUMN)),
                Map.of("table", SEMANTIC_TABLE, "filters", List.of(Map.of("values", List.of("A01")))),
                Map.of("table", SEMANTIC_TABLE, "filters", List.of(Map.of("column", COLUMN, "values", List.of(1)))),
                Map.of("table", SEMANTIC_TABLE, "filters", List.of(Map.of("column", COLUMN, "includeNull", "yes"))),
                Map.of("table", SEMANTIC_TABLE, "filters", List.of(Map.of("column", COLUMN, "universeSourceId", 3))))) {
            JsonNode result = tablePreview(withScreenTools, arguments).path("result");

            assertThat(result.path("isError").asBoolean()).as(arguments.toString()).isTrue();
        }
        assertThat(countedFor).isEmpty();
        assertThat(executed).isEmpty();
        assertThat(audit).extracting(AuditLine::allowed).containsOnly(false);
    }

    @Test
    void tablePreviewWritesOneAuditLineWithThePersonAsActor() {
        tablePreview(withScreenTools, FILTERED_PAGE);

        assertThat(audit).containsExactly(new AuditLine(USER, "tool.TablePreview", true, null));
    }

    private static JsonNode parse(String text) {
        try {
            return JsonMappers.DEFAULT.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(text, e);
        }
    }
}
