package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — StartEvalRun opens a run on the Branch it names, resolved by the same rule a data connection's
 * URL uses, and tells the driver the data connection the answering agents must use: the data address with that Branch
 * on its query, or the plain data address for main. A Branch that is not open is refused and no run is opened.
 *
 * Rule: TI-C20
 */
class StartEvalRunNamesTheConnectionToAnswerThroughTest {

    private static final String USER = "u-1";
    private static final Long UNIVERSE = 3L;
    private static final Long BRANCH = 20L;

    private final AgentDrivenEvalRunService evalRuns = mock(AgentDrivenEvalRunService.class);
    private McpEvalToolService tools;
    private McpSession session;

    @BeforeEach
    void setUp() {
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.BOT.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        SlVersionService versions = mock(SlVersionService.class);
        LayerVersion branch = mock(LayerVersion.class);
        when(branch.getVersionId()).thenReturn(BRANCH);
        when(branch.getBranchName()).thenReturn("fix sales");
        when(branch.getUniverseId()).thenReturn(UNIVERSE);
        when(branch.getStatus()).thenReturn(LayerVersionStatus.ACTIVE);
        when(versions.listBranchesForUniverse(eq(UNIVERSE), any()))
                .thenReturn(BranchListResponse.builder().branches(List.of(branch)).build());
        tools = new McpEvalToolService(evalRuns, mock(EvalRunService.class), policy, settings,
                mock(AuditLogService.class), new McpBranchRead(versions));
        session = new McpSession("s-1", McpSurface.BOT, USER, UNIVERSE, 0L);
        when(evalRuns.start(eq(USER), eq(UNIVERSE), eq(BRANCH), eq("fix sales"), any(), any(), any()))
                .thenReturn(started(BRANCH));
        when(evalRuns.start(eq(USER), eq(UNIVERSE), isNull(), eq("main"), any(), any(), any()))
                .thenReturn(started(7L));
    }

    @Test
    void aRunOnABranchNamesTheDataConnectionWithThatBranch() {
        JsonNode data = start(Map.of("branch", "fix sales")).path("structuredContent");

        assertThat(data.path("versionId").asLong()).isEqualTo(BRANCH);
        assertThat(data.path("branch").asText()).isEqualTo("fix sales");
        assertThat(data.path("connection").path("path").asText()).isEqualTo("/mcp/data?branch=fix+sales");
        assertThat(data.path("connection").path("note").asText()).contains("Branch 'fix sales'");
    }

    @Test
    void aRunOnMainNamesThePlainDataConnection() {
        JsonNode data = start(Map.of()).path("structuredContent");

        assertThat(data.path("branch").asText()).isEqualTo("main");
        assertThat(data.path("connection").path("path").asText()).isEqualTo(McpServer.ENDPOINT_DATA);
    }

    @Test
    void aBranchThatIsNotOpenIsRefused() {
        JsonNode result = start(Map.of("branch", "merged-last-week"));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asText()).contains("No open Branch named");
    }

    private JsonNode start(Map<String, Object> args) {
        return tools.callTool(session, Set.of(QuviRole.SL_EDITOR), McpEvalCatalog.TOOL_START_EVAL_RUN, args);
    }

    private static AgentDrivenEvalRunService.Started started(Long versionId) {
        return new AgentDrivenEvalRunService.Started(40L, versionId, List.of(new AgentDrivenEvalRunService.Case(1, "q", EvalSplit.TRAIN)),
                List.of(), List.of());
    }
}
