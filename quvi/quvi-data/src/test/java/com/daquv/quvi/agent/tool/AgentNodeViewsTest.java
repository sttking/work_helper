package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.AgentNodesSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.AgentNodeConfigController;
import com.daquv.quvi.controller.ContextEditController;
import com.daquv.quvi.controller.SettingController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.context.ContextEditView;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.BuiltinMcpView;
import com.daquv.quvi.service.agent.NodeAgentGroup;
import com.daquv.quvi.service.agent.NodeConfigEditService;
import com.daquv.quvi.service.agent.NodeContextView;
import com.daquv.quvi.service.agent.NodeEditorService;
import com.daquv.quvi.service.agent.NodeEditorView;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.service.agent.NodeRowView;
import com.daquv.quvi.service.agent.PromptChoiceView;
import com.daquv.quvi.service.agent.ToolChoiceView;
import com.daquv.quvi.service.agent.ToolRefView;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Purpose: invariant — the Agent screen reads node wiring through the agent's own read tool: each ListContexts area
 * agentNodes view answers, as its body, the JSON the screen's own request answers on the conversation's Version (the
 * same controller call with the screen's defaults; the unsaved choices passed as given, "" staying ""), the Universe
 * setting view carries only whether a model may call tools in parallel, an Auditor reads them as on the screen, and an
 * unknown node or a malformed flag is refused before the request.
 *
 * Rule: PL-I7d
 */
class AgentNodeViewsTest {

    private static final String USER = "user1";
    private static final long VERSION = 70L;

    private final ObjectMapper spring = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final SettingService settingService = mock(SettingService.class);
    private final AgentNodeConfigController nodes = mock(AgentNodeConfigController.class);
    private final ContextEditController context = mock(ContextEditController.class);
    private final SettingController settings = mock(SettingController.class);
    private final ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.CONTEXT, settingService,
            new SettingAreas(List.of(new AgentNodesSettingArea(mock(NodeEditorService.class),
                    mock(NodeConfigEditService.class)))),
            List.of(new AgentNodeViews(nodes, context)));
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId(USER);
        state.setVersionId(VERSION);
        when(settingService.universeIdOf(USER)).thenReturn(7L);
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.AUDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    @Test
    void nodeGroupsAndEditor_areTheScreensReads_onTheConversationsVersion() throws Exception {
        List<NodeAgentGroup> groups = List.of(new NodeAgentGroup(AgentType.NL2SQL, "chat questions", List.of(
                new NodeRowView(NodeType.SQL_AGENT, false, true, true, null, "sql_agent", "default", "default",
                        List.of(new ToolRefView("ExecuteSql", "SQL", null)), "maxIterations=8",
                        new NodeRowView.CustomContextLoad(true, 2)))));
        when(nodes.groups(null, VERSION)).thenReturn(ok(groups));
        NodeOverride override = new NodeOverride();
        override.setMaxIterations(8);
        override.setParallelToolCalls(true);
        override.setResidentTools(List.of("ExecuteSql"));
        Map<String, Boolean> switches = new HashMap<>();
        switches.put("concurrentToolExecution", false);
        switches.put("finalOnLimit", null);
        NodeEditorView editor = new NodeEditorView(NodeType.SQL_AGENT, "sql_agent", false, true, true, true,
                "default", "default", List.of(new PromptChoiceView("default", null)),
                List.of(new ToolChoiceView("ExecuteSql", "Runs SQL", "SQL", true, null, null, false, true)),
                override, 10, switches, Map.of("resultViewMaxChars", 4000),
                List.of("medium"), List.of("ExecuteSql"), List.of(),
                List.of(new BuiltinMcpView("quvi-data", "data", List.of("ReadTable"), 1, true)));
        when(nodes.editor(NodeType.SQL_AGENT, null, VERSION)).thenReturn(ok(editor));

        assertThat(body("nodes", Map.of())).isEqualTo(screen(groups));
        assertThat(body("node", Map.of("nodeType", "SQL_AGENT"))).isEqualTo(screen(editor));
    }

    @Test
    void nodeContext_passesTheUnsavedChoicesAsTheScreenSendsThem_anEmptyListStayingEmpty() throws Exception {
        NodeContextView view = new NodeContextView(NodeType.SQL_AGENT, "sql_agent", VERSION, "feature-a", true,
                new NodeContextView.PromptBody("default", "You write SQL."), new NodeContextView.PromptBody(null, null),
                new NodeContextView.ResponseFormatBody("answer", Map.of("type", "object")),
                new NodeContextView.ToolLoad(true, List.of(
                        new NodeContextView.ToolEntry("ExecuteSql", "SQL", true, false, false))),
                new NodeContextView.CustomContext(true, false, false, List.of(
                        new NodeContextView.CustomContextEntry("Fiscal year", "memory", "starts in April",
                                List.of("NL2SQL"), List.of(), true, true, true, false, true))));
        when(nodes.context(NodeType.SQL_AGENT, null, VERSION, "variant-b", null, "", null, true))
                .thenReturn(ok(view));

        assertThat(body("nodeContext", Map.of("nodeType", "SQL_AGENT", "systemPromptDescription", "variant-b",
                "toolNames", "", "residentToolsDefault", true))).isEqualTo(screen(view));
    }

    @Test
    void contextRows_areTheScreensLists_withBodiesAndIds() throws Exception {
        List<ContextEditView.Prompt> prompts = List.of(
                new ContextEditView.Prompt(3L, "sql_agent", "default", "You write SQL.", true, List.of()));
        List<ContextEditView.Tool> tools = List.of(
                new ContextEditView.Tool(4L, "ExecuteSql", "Runs SQL", "{}", true, "SQL", false));
        List<ContextEditView.ResponseFormat> formats = List.of(
                new ContextEditView.ResponseFormat(5L, "answer", "the answer", "{}", false, List.of("NL2SQL")));
        when(context.prompts(VERSION, "sql_agent")).thenReturn(ok(prompts));
        when(context.tools(VERSION)).thenReturn(ok(tools));
        when(context.responseFormats(VERSION)).thenReturn(ok(formats));

        assertThat(body("prompts", Map.of("name", "sql_agent"))).isEqualTo(screen(prompts));
        assertThat(body("tools", Map.of())).isEqualTo(screen(tools));
        assertThat(body("responseFormats", Map.of())).isEqualTo(screen(formats));
    }

    @Test
    void anUnknownNodeOrAMalformedFlag_isRefusedBeforeTheRequest() throws Exception {
        for (String view : List.of("node", "nodeContext")) {
            assertThat(read(view, Map.of("nodeType", "sql_agent")).path("error").path("code").asText())
                    .as(view).isEqualTo(ToolResponse.INVALID_ARGUMENT);
            assertThat(read(view, Map.of()).path("error").path("code").asText())
                    .as(view).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        }
        assertThat(read("nodeContext", Map.of("nodeType", "SQL_AGENT", "residentToolsDefault", "yes"))
                .path("error").path("code").asText()).isEqualTo(ToolResponse.ARGS_PARSE_ERROR);
        assertThat(read("nodes", Map.of("nodeType", "SQL_AGENT")).path("error").path("code").asText())
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
        verifyNoInteractions(nodes);
    }

    @Test
    void someoneWhoDoesNotOpenTheAgentScreen_isRefused() throws Exception {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.ACCESS_ADMIN));

        assertThat(read("nodes", Map.of()).path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNoInteractions(nodes);
    }

    private JsonNode screen(Object data) throws Exception {
        return spring.readTree(spring.writeValueAsString(data));
    }

    private JsonNode body(String view, Map<String, Object> filters) throws Exception {
        JsonNode out = read(view, filters);
        assertThat(out.path("success").asBoolean()).as("%s", out).isTrue();
        assertThat(out.path("data").path("view").asText()).isEqualTo(view);
        return out.path("data").path("body");
    }

    private JsonNode read(String view, Map<String, Object> filters) throws Exception {
        Map<String, Object> args = Map.of("area", AgentNodesSettingArea.NAME, "view", view, "filters", filters);
        String tool = ToolName.LIST_CONTEXTS.wire();
        return JsonMappers.DEFAULT.readTree(whenSuccess(tool, handler.execute(state, tool, args)));
    }
}
