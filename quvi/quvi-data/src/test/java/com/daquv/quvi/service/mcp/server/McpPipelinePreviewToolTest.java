package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.PipelineController;
import com.daquv.quvi.dto.pipeline.PipelinePreviewView;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.pipeline.PipelineService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the preview the Pipelines screen presses gives the System Admin the sample records, while the tool
 * is listed for the app alone and the text a model could read holds none of them; nobody else is given it, and a source
 * key never comes through it.
 *
 * Rule: DP-C4, MSF-SC23
 */
class McpPipelinePreviewToolTest {

    private static final String USER = "user1";
    private static final Map<String, Object> DEFINITION = Map.of("sourceKind", "HTTP",
            "definition", Map.of("streams", List.of(Map.of("table", "rates"))));

    private final PipelineService pipelines = mock(PipelineService.class);

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theScreenGetsTheSampleAndAModelsTextDoesNot() {
        signIn(QuviRole.SYSTEM_ADMIN);
        when(pipelines.preview(eq(USER), any())).thenReturn(new PipelinePreviewView("rates", 1,
                List.of("{\"rate\":1.25}"), List.of(), List.of()));
        McpScreenToolService tools = tools();

        JsonNode result = tools.callTool(USER, McpPipelinePreviewTool.NAME, Map.of("definition", DEFINITION), USER);

        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        assertThat(result.path("structuredContent").path("data").path("sample").path(0).asText())
                .isEqualTo("{\"rate\":1.25}");
        assertThat(result.path("content").toString()).contains("rates").doesNotContain("1.25");
        assertThat(tools.listTools(USER).path("tools").path(0).path("_meta").path("ui").path("visibility").toString())
                .isEqualTo("[\"app\"]");
    }

    @Test
    void aPersonWhoIsNotSystemAdminIsNeitherListedNorServed() {
        signIn(QuviRole.SL_EDITOR);
        McpScreenToolService tools = tools();

        assertThat(tools.listTools(USER).path("tools")).isEmpty();
        assertThat(tools.callTool(USER, McpPipelinePreviewTool.NAME, Map.of("definition", DEFINITION), USER)
                .path("isError").asBoolean()).isTrue();
        verifyNoInteractions(pipelines);
    }

    @Test
    void aSourceKeyInTheCallIsRefused() {
        signIn(QuviRole.SYSTEM_ADMIN);

        JsonNode result = tools().callTool(USER, McpPipelinePreviewTool.NAME,
                Map.of("definition", Map.of("sourceKind", "HTTP", "sourceKey", "typed")), USER);

        assertThat(result.path("isError").asBoolean()).isTrue();
        verifyNoInteractions(pipelines);
    }

    private McpScreenToolService tools() {
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        return new McpScreenToolService(List.of(new McpPipelinePreviewTool(new PipelineController(pipelines))), policy,
                mock(AuditLogService.class));
    }

    private static void signIn(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createUser(USER), Set.of(role));
    }
}
