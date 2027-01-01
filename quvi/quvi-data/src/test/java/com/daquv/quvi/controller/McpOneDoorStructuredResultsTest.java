package com.daquv.quvi.controller;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.DriftWatchView;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.agent.tool.settings.DriftWatchSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.settings.ToolTuningSettingArea;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.mcp.server.McpBotToolResults;
import com.daquv.quvi.service.mcp.server.McpDataToolRouter;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerToolService;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpStatelessHandles;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.sl.drift.DriftWatchService;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.tooltuning.ToolTuning;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — an operator tool called through the one door returns structuredContent as the operator door did:
 *          the server adds the hints and the schema to the list and the tool's JSON as {@code structuredContent} beside the
 *          unchanged text — a JSON the listed schema admits, also when the call named a setting area (an area's read, one of
 *          its views, the Settings screen itself) and so got another shape than the tool's own work. A name both halves
 *          offer is the data tool's, with no schema keyed to the operator one, and the merged edit tool answers in two shapes
 *          (write and Suggestion), so it lists no schema and both shapes carry structuredContent.
 *
 * Rule: MSF-OD7, MSF-C10
 */
class McpOneDoorStructuredResultsTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final JsonSchemaFactory SCHEMAS = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    private static final String VERSION = "2026-07-28";
    private static final Long UNIVERSE = 1L;
    private static final Long BRANCH = 7L;
    private static final String RAW = "{\"success\":true,\"data\":{\"tables\":[{\"name\":\"orders\",\"description\":null}],"
            + "\"count\":1}}";
    private static final String CONTEXTS_RAW = "{\"success\":true,\"data\":{\"type\":\"memory\",\"items\":[],\"count\":0}}";
    private static final String WROTE_RAW = "{\"success\":true,\"data\":{\"applied\":true,\"changes\":[]}}";
    private static final String SUGGESTED_RAW = "{\"success\":true,\"data\":{\"applied\":false,"
            + "\"suggestion\":{\"kind\":\"EditExpression\",\"id\":7},\"suggestedBecause\":\"your role cannot write this\"}}";
    private static final String DATA_RAW = "{\"tables\":[{\"name\":\"orders\"}],\"count\":1}";

    private JsonNode listed;
    private JsonNode dataListed;
    private JsonNode called;
    private JsonNode dataCalled;
    private McpServerControllerBuilder builder;
    private AgentState state;

    @BeforeEach
    void setUp() throws Exception {
        listed = MAPPER.readTree("{\"tools\":[" + tool("ListTables") + "," + tool("remote__search") + ","
                + tool("ListContexts") + "," + tool("ReadVersions") + "," + tool("ReadEval") + ","
                + tool("EditExpression") + "]}");
        dataListed = MAPPER.readTree("{\"tools\":[" + tool("ListTables") + "]}");
        called = callResult(RAW);
        dataCalled = callResult(DATA_RAW);

        McpServerToolService tools = mock(McpServerToolService.class);
        when(tools.listTools(any())).thenAnswer(i -> listed.deepCopy());
        when(tools.offers(eq(McpSurface.ONE), anyString())).thenReturn(true);
        when(tools.callTool(any(), anyString(), anyMap())).thenAnswer(i -> called.deepCopy());
        McpDataToolRouter dataTools = mock(McpDataToolRouter.class);
        when(dataTools.listTools(any(), any())).thenAnswer(i -> dataListed.deepCopy());
        when(dataTools.offers(eq("ListTables"), any())).thenReturn(true);
        when(dataTools.call(any(), any(), anyBoolean(), anyBoolean(), eq("ListTables"), anyMap(), any()))
                .thenAnswer(i -> dataCalled.deepCopy());
        McpStatelessHandles handles = mock(McpStatelessHandles.class);
        when(handles.prepare(any(), anyString(), any(), anyMap(), any()))
                .thenAnswer(i -> new McpStatelessHandles.Call(i.getArgument(3), null, null, null));
        when(handles.sessionFor(any(), any(), anyString(), any()))
                .thenAnswer(i -> new McpSession("s", McpSurface.ONE, i.getArgument(2), null, System.currentTimeMillis()));
        when(handles.rewriteToolList(any())).thenAnswer(i -> i.getArgument(0));
        when(handles.finish(any(), anyString(), anyString(), any(), any(), any())).thenAnswer(i -> i.getArgument(5));
        GuardrailService guardrail = mock(GuardrailService.class);
        when(guardrail.guard(any(McpSurface.class), anyString(), anyString(), anyMap(), any()))
                .thenAnswer(i -> i.<Function<Map<String, Object>, JsonNode>>getArgument(4).apply(i.getArgument(3)));
        builder = McpServerControllerBuilder.controller().toolService(tools).dataTools(dataTools).handles(handles)
                .guardrailService(guardrail);

        User operator = UserFixtures.createAdminUser();
        QuviUserDetails details = new QuviUserDetails(operator, UserFixtures.OPERATOR_ROLES);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        state = new AgentState();
        state.setUserId(operator.getUserId());
        state.setVersionId(BRANCH);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anOperatorToolListsItsHintsAndSchema_andItsResultCarriesItsJson() throws Exception {
        McpServerController controller = builder.botToolResults(new McpBotToolResults()).build();

        JsonNode list = result(post(controller, "tools/list", null, Map.of()));
        called = callResult(CONTEXTS_RAW);
        JsonNode call = result(post(controller, "tools/call", "ListContexts", Map.of()));

        JsonNode listContexts = toolOf(list, "ListContexts");
        assertThat(listContexts.path("annotations").path("readOnlyHint").asBoolean()).isTrue();
        assertThat(listContexts.path("outputSchema").path("type").asText()).isEqualTo("object");
        assertThat(toolOf(list, "remote__search")).isEqualTo(listed.path("tools").get(1));
        assertThat(call.get("structuredContent")).isEqualTo(MAPPER.readTree(CONTEXTS_RAW));
        assertThat(call.get("content")).isEqualTo(called.get("content"));
        assertConforms(list, "ListContexts", Map.of(), call);
    }

    @Test
    void aNameOnBothHalvesIsTheDataTool_withNoSchemaOrStructureKeyedToTheOperatorOne() throws Exception {
        McpServerController controller = builder.botToolResults(new McpBotToolResults()).build();

        JsonNode list = result(post(controller, "tools/list", null, Map.of()));
        JsonNode call = result(post(controller, "tools/call", "ListTables", Map.of()));

        JsonNode listTables = toolOf(list, "ListTables");
        assertThat(listTables.has("outputSchema")).isFalse();
        assertThat(listTables.has("annotations")).isFalse();
        assertThat(call.has("structuredContent")).isFalse();
        assertThat(call.get("content")).isEqualTo(dataCalled.get("content"));
    }

    @Test
    void theMergedEditToolListsNoSchema_butEveryShapeItAnswersCarriesStructuredContent() throws Exception {
        McpServerController controller = builder.botToolResults(new McpBotToolResults()).build();

        JsonNode list = result(post(controller, "tools/list", null, Map.of()));
        JsonNode edit = toolOf(list, "EditExpression");
        assertThat(edit.path("annotations").path("readOnlyHint").asBoolean(true)).isFalse();
        assertThat(edit.has("outputSchema")).as("one name answers as a write and as a Suggestion").isFalse();

        for (String raw : List.of(WROTE_RAW, SUGGESTED_RAW)) {
            called = callResult(raw);
            JsonNode call = result(post(controller, "tools/call", "EditExpression", Map.of("name", "revenue")));

            assertThat(call.get("structuredContent")).as(raw).isEqualTo(MAPPER.readTree(raw));
            assertThat(call.get("content")).isEqualTo(called.get("content"));
        }
        // the old Suggest name still answers, and answers structured too
        called = callResult(SUGGESTED_RAW);
        assertThat(result(post(controller, "tools/call", "SuggestEditExpression", Map.of("name", "revenue")))
                .get("structuredContent")).isEqualTo(MAPPER.readTree(SUGGESTED_RAW));
    }

    @Test
    void aFailedResultAndAnExternalServersResultAreAsTheyCame() throws Exception {
        McpServerController controller = builder.botToolResults(new McpBotToolResults()).build();
        ObjectNode failed = (ObjectNode) callResult(RAW);
        failed.put("isError", true);
        called = failed;

        assertThat(result(post(controller, "tools/call", "ListContexts", Map.of())).has("structuredContent")).isFalse();
        called = callResult(RAW);
        assertThat(result(post(controller, "tools/call", "remote__search", Map.of())).has("structuredContent")).isFalse();
    }

    private record AreaCall(String tool, Map<String, Object> arguments, String raw) {
    }

    // What the tools' setting-area handlers answer to these calls — the real handlers over mocked services, so each
    // shape is the one a deployment sends.
    private List<AreaCall> areaCalls() throws Exception {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        when(settings.loadSettingForEditor(anyString(), eq(BRANCH)))
                .thenAnswer(i -> Setting.builder().tableTopK(50).build());

        DriftWatchService drift = mock(DriftWatchService.class);
        UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
        Map<String, Object> driftView = new LinkedHashMap<>();
        driftView.put("enabled", false);
        driftView.put("periodHours", 24L);
        driftView.put("lastRunAt", null);
        driftView.put("sources", List.of());
        driftView.put("items", List.of());
        driftView.put("openCount", 0);
        when(drift.view(UNIVERSE)).thenReturn(driftView);
        ReadSettingAreasHandler semanticLayer = new ReadSettingAreasHandler(SettingBundle.SEMANTIC_LAYER, settings,
                new SettingAreas(List.of(new DriftWatchSettingArea(drift, guard))),
                List.of(new DriftWatchView(new SlDriftWatchController(guard, drift))));

        ToolTuningService tuning = mock(ToolTuningService.class);
        when(tuning.current(anyLong())).thenReturn(new ToolTuning(Map.of("ListTables", "d"), List.of()));
        ReadSettingAreasHandler context = new ReadSettingAreasHandler(SettingBundle.CONTEXT, settings, new SettingAreas(List.of(new ToolTuningSettingArea(tuning))));
        ReadSettingAreasHandler versions = new ReadSettingAreasHandler(SettingBundle.VERSIONS, settings, SettingAreas.none());

        return List.of(
                areaCall(semanticLayer, "ListTables", Map.of("area", "driftWatch")),
                areaCall(semanticLayer, "ListTables", Map.of("area", "driftWatch", "view", "drift")),
                areaCall(context, "ListContexts", Map.of("area", "toolTuning")),
                areaCall(versions, "ReadVersions", Map.of("area", "settings")),
                // not in ListContexts' area enum, but nothing refuses it: the Settings screen's area list comes back
                areaCall(context, "ListContexts", Map.of("area", "settings")));
    }

    private AreaCall areaCall(ReadSettingAreasHandler handler, String tool, Map<String, Object> arguments)
            throws Exception {
        String raw = handler.execute(state, tool, arguments);
        assertThat(ToolResponse.isError(raw)).as("%s %s answers %s", tool, arguments, raw).isFalse();
        return new AreaCall(tool, arguments, raw);
    }

    private static void assertConforms(JsonNode list, String tool, Map<String, Object> arguments, JsonNode call) {
        JsonNode schema = null;
        for (JsonNode def : list.path("tools")) {
            if (tool.equals(def.path("name").asText())) {
                schema = def.get("outputSchema");
            }
        }
        assertThat(schema).as("the outputSchema tools/list gives %s", tool).isNotNull();
        assertThat(SCHEMAS.getSchema(schema).validate(call.get("structuredContent")))
                .as("%s %s: %s against the listed outputSchema", tool, arguments, call.get("structuredContent"))
                .isEmpty();
    }

    private static JsonNode toolOf(JsonNode list, String name) {
        for (JsonNode def : list.path("tools")) {
            if (name.equals(def.path("name").asText())) {
                return def;
            }
        }
        throw new AssertionError(name + " is not on the list: " + list);
    }

    private static String tool(String name) {
        return "{\"name\":\"" + name + "\",\"description\":\"d\",\"inputSchema\":{\"type\":\"object\"}}";
    }

    private static JsonNode callResult(String raw) {
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw);
        result.put("isError", false);
        return result;
    }

    private static ResponseEntity<?> post(McpServerController controller, String method, String tool,
                                          Map<String, Object> arguments) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_LEGACY);
        request.addHeader("Authorization", "Bearer token");
        request.addHeader(McpServer.HEADER_PROTOCOL_VERSION, VERSION);
        request.addHeader(McpServer.HEADER_METHOD, method);
        if (tool != null) {
            request.addHeader(McpServer.HEADER_NAME, tool);
        }
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        String params = "\"_meta\":{\"" + McpServer.META_PROTOCOL_VERSION + "\":\"" + VERSION + "\",\""
                + McpServer.META_CLIENT_CAPABILITIES + "\":{}}"
                + (tool == null ? "" : ",\"name\":\"" + tool + "\",\"arguments\":"
                + MAPPER.writeValueAsString(arguments));
        return controller.door(MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method
                + "\",\"params\":{" + params + "}}"), request);
    }

    private static JsonNode result(ResponseEntity<?> response) {
        JsonNode body = (JsonNode) response.getBody();
        assertThat(body.has("result")).as("response %s", body).isTrue();
        return body.get("result");
    }
}
