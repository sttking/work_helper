package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ExecuteSqlHandler;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a data connection that names a Branch on its URL reads that Branch's Version with every data
 * tool, so GetTableSchema shows the Branch's edit and ExecuteSql runs against it, while a connection without it reads
 * main and does not see the edit (a Tool Tuning description of ListTables included); the Branch's results carry no per-call notice (the connection chose it). A statement
 * that changes data is refused on such a connection with its own reason, even as a person's approved answer, while the
 * same statement on a main connection still goes to the person.
 *
 * Rule: MSF-ID16, SX-C6, CTX-C13
 */
class ABranchConnectionReadsThatBranchTest {

    private static final String USER = "u1";
    private static final Long UNIVERSE = 1L;
    private static final Long MAIN = 7L;
    private static final Long BRANCH = 20L;
    private static final McpBranchRead.Pin PIN = new McpBranchRead.Pin(BRANCH, "fix-sales");

    private final List<Long> versionsSeen = new ArrayList<>();
    private final List<String> refusalsSeen = new ArrayList<>();
    private McpDataPlaneService service;

    @BeforeEach
    void setUp() {
        AuditLogService auditLogService = mock(AuditLogService.class);
        // 정의는 Version 마다 갈린다 — Branch 에서 고친 설명이 main 에는 없다.
        ToolHandler<ExecuteSqlState> tools = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ExecuteSqlState state, String toolName, Map<String, Object> arguments) {
                versionsSeen.add(state.getVersionId());
                refusalsSeen.add(state.writeRefusal());
                String description = BRANCH.equals(state.getVersionId()) ? "net sales after returns" : "gross sales";
                return "{\"success\":true,\"data\":{\"description\":\"" + description + "\"}}";
            }
        };
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildDataToolSurface(any(), any(), any())).thenAnswer(inv -> new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(tools), auditLogService, ToolCallGate.ALLOW_ALL)));
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenAnswer(inv -> QuviRuntimeConfiguration.builder().build());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        SlVersionService slVersions = mock(SlVersionService.class);
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(MAIN);
        when(main.getBranchName()).thenReturn(LayerVersion.MAIN_BRANCH_NAME);
        when(main.getStatus()).thenReturn(LayerVersionStatus.ACTIVE);
        when(slVersions.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        when(slVersions.findVersionById(anyLong())).thenReturn(Optional.empty());
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        McpDataResponseTool responseTool = mock(McpDataResponseTool.class);
        when(responseTool.definition()).thenReturn(
                JsonMappers.DEFAULT.createObjectNode().put("name", McpDataResponseTool.TOOL));
        service = new McpDataPlaneService(configProvider, factory, settings, slVersions, policy, JsonMappers.DEFAULT, responseTool, auditLogService, InquiryPurposeGate.OPEN);
    }

    private static McpSession connection(McpBranchRead.Pin read) {
        McpSession session = new McpSession("s1", McpSurface.DATA, USER, UNIVERSE, 0L);
        session.readBranch(read);
        return session;
    }

    private JsonNode call(McpSession session, String tool, Map<String, Object> args) {
        return service.callTool(session, USER, tool, args, true, USER);
    }

    @Test
    void theBranchConnectionSeesTheBranchsEdit_andMainsDoesNot() {
        JsonNode onBranch = call(connection(PIN), "GetTableSchema", Map.of("tableNames", List.of("sales")));
        JsonNode onMain = call(connection(null), "GetTableSchema", Map.of("tableNames", List.of("sales")));

        assertThat(onBranch.toString()).contains("net sales after returns").doesNotContain("gross sales");
        assertThat(onMain.toString()).contains("gross sales").doesNotContain("net sales after returns");
        assertThat(onBranch.path("content")).as("one item: no per-call Branch notice").hasSize(1);
    }

    @Test
    void listTablesCarriesTheBranchsToolTuningDescription_andMainsTheProducts() {
        ToolTuningService toolTuning = mock(ToolTuningService.class);
        when(toolTuning.descriptionOf(any(), anyString())).thenReturn(Optional.empty());
        when(toolTuning.descriptionOf(BRANCH, "ListTables")).thenReturn(Optional.of("tuned list"));
        service.setToolTuningService(toolTuning);

        assertThat(listTablesDescription(connection(PIN))).isEqualTo("tuned list");
        assertThat(listTablesDescription(connection(null))).startsWith("List the tables you can query");
    }

    private String listTablesDescription(McpSession session) {
        for (JsonNode tool : service.listTools(session, USER).path("tools")) {
            if ("ListTables".equals(tool.path("name").asText())) {
                return tool.path("description").asText();
            }
        }
        return null;
    }

    @Test
    void executeSqlRunsAgainstTheBranch_andCarriesTheRefusalOfWrites() {
        call(connection(PIN), "ExecuteSql", Map.of("sql", "SELECT 1"));
        call(connection(null), "ExecuteSql", Map.of("sql", "SELECT 1"));

        assertThat(versionsSeen).containsExactly(BRANCH, MAIN);
        assertThat(refusalsSeen.get(0)).contains("fix-sales").contains("Nothing was written");
        assertThat(refusalsSeen.get(1)).isNull();
    }

    @Test
    void aStatementThatChangesDataIsRefusedOnTheBranchConnection_evenApproved() throws Exception {
        String delete = "DELETE FROM orders";
        DbSource source = DbSource.builder().id(1L).build();
        AgentWriteService writes = mock(AgentWriteService.class);
        AgentWriteService.Write write = new AgentWriteService.Write(source, USER, null, delete, null, 2,
                "Only read-only queries are allowed. Found: DELETE", null, null, false);
        when(writes.recognize(any(), anyString(), any(), eq(delete))).thenReturn(Optional.of(write));
        when(writes.respond(eq(write), eq(AgentWriteService.Mode.NO_ONE_TO_ASK), anyString(), any())).thenReturn(
                new AgentWriteService.Response(AgentWriteService.Refusal.NO_ONE_TO_ASK, "Not run — nobody to ask.",
                        null, null));
        when(writes.respond(eq(write), eq(AgentWriteService.Mode.APPROVED), anyString(), any())).thenReturn(
                new AgentWriteService.Response(null, "Approved and run.", null,
                        new SqlExecutor.WriteRun(List.of(3L), -1, null)));
        when(writes.respond(eq(write), eq(AgentWriteService.Mode.ASK), anyString(), any())).thenReturn(
                new AgentWriteService.Response(null, "Not run yet.", new AgentWriteService.Ask(
                        Map.of("statements", List.of()), List.of("orders"), null), null));
        ExecuteSqlHandler handler = new ExecuteSqlHandler(mock(AgentSqlService.class), userId -> source,
                new ReadBudget(1024, TokenEstimator.fixed(1)), writes);

        McpDataAgentState onBranch = new McpDataAgentState();
        onBranch.agentContext().setUserId(USER);
        onBranch.setWriteRefusal(McpBranchRead.writeRefusal(PIN));
        onBranch.setWriteApproved(true);
        McpDataAgentState onMain = new McpDataAgentState();
        onMain.agentContext().setUserId(USER);
        onMain.setPersonReach(McpPersonReach.FORM);

        JsonNode refused = JsonMappers.DEFAULT.readTree(handler.execute(onBranch, "ExecuteSql", Map.of("sql", delete)));
        JsonNode asked = JsonMappers.DEFAULT.readTree(handler.execute(onMain, "ExecuteSql", Map.of("sql", delete)));

        assertThat(refused.path("success").asBoolean()).isFalse();
        assertThat(refused.path("error").path("message").asText()).contains("reads Branch 'fix-sales'");
        assertThat(asked.path("data").path("confirmRequired").asBoolean()).isTrue();
    }
}
