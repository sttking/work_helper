package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ComponentFactory.NotCarried;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a tools/call on the operator surface for an operator tool the person's surface does not carry fails
 * the call with the reason, never as an unknown tool: a tool this server has no definition of for the Universe says it is
 * not available, a tool the person's role does not carry says that instead, and the two answers differ. A Tool Policy
 * refusal still wins over both. Each refusal is recorded as a refused call.
 *
 * Rule: MSF-C2
 */
class McpCallToAToolNotOnTheSurfaceTest {

    private static final Long UNIVERSE_ID = 901L;
    private static final Long MAIN_ID = 100L;
    private static final String USER = "user1";

    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
    private final ComponentFactory componentFactory = mock(ComponentFactory.class);
    private final SlVersionService slVersionService = mock(SlVersionService.class);
    private final ToolPolicyService toolPolicyService = mock(ToolPolicyService.class);
    private final SettingService settingService = mock(SettingService.class);
    private final QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().userId(USER).build();

    @BeforeEach
    void anEmptySurface() {
        when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any())).thenReturn(config);
        when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(
                new ToolSurface<>(List.of(), new ToolDispatcher<>(List.of(), auditLogService, ToolCallGate.ALLOW_ALL)));
        when(componentFactory.whyNotCarried(config, "ReadResources"))
                .thenReturn(new NotCarried(NotCarried.Cause.WIRING, null));
        when(componentFactory.whyNotCarried(config, "GetLog"))
                .thenReturn(new NotCarried(NotCarried.Cause.ROLE, null));
        when(componentFactory.whyNotCarried(config, "AddExpression"))
                .thenReturn(new NotCarried(NotCarried.Cause.ROLE, "SuggestAddExpression"));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(LayerVersionFixtures.withId(MAIN_ID, "main")));
    }

    @Test
    void anUnavailableToolAndARoleHiddenToolAnswerDifferentReasons() {
        McpSession session = mainSession();

        String unavailable = errorOf(service().callTool(session, "ReadResources", Map.of()));
        String hidden = errorOf(service().callTool(session, "GetLog", Map.of()));

        assertThat(ToolResponse.errorCode(unavailable)).isEqualTo(ToolResponse.TOOL_NOT_AVAILABLE);
        assertThat(unavailable).contains("ReadResources is not available on this MCP server")
                .doesNotContain("Unknown tool", "Your role");
        assertThat(ToolResponse.errorCode(hidden)).isEqualTo(ToolResponse.NOT_PERMITTED);
        assertThat(hidden).contains("Your role does not carry GetLog").doesNotContain("Unknown tool", "Agent");
        verify(auditLogService).recordAs(eq(USER), eq("tool.ReadResources"), any(), eq(false),
                eq("tool definition is not available on this MCP surface"), any());
        verify(auditLogService).recordAs(eq(USER), eq("tool.GetLog"), any(), eq(false),
                eq("not given to this person's role"), any());
    }

    @Test
    void aRoleThatSuggestsNamesTheToolStandingInItsPlace() {
        String answer = errorOf(service().callTool(mainSession(), "AddExpression", Map.of()));

        assertThat(answer).contains("SuggestAddExpression");
    }

    @Test
    void aToolPolicyRefusalWinsOverTheUnavailableAnswer() {
        when(toolPolicyService.forSurface(anyString())).thenReturn((userId, tool) ->
                ToolCallGate.Decision.deny("ReadResources is hidden here", "hidden on this surface"));

        String answer = errorOf(service().callTool(mainSession(), "ReadResources", Map.of()));

        assertThat(ToolResponse.errorCode(answer)).isEqualTo(ToolResponse.NOT_PERMITTED);
        assertThat(answer).contains("ReadResources is hidden here").doesNotContain("not available on this MCP server");
    }

    private static String errorOf(JsonNode result) {
        assertThat(result.path("isError").asBoolean()).isTrue();
        return result.path("content").get(0).path("text").asText();
    }

    private McpServerToolService service() {
        return new McpServerToolService(configProvider, componentFactory, mock(BranchContextService.class),
                slVersionService, toolPolicyService, auditLogService, settingService,
                mock(McpToolRegistry.class), mock(DbSourceService.class));
    }

    private static McpSession mainSession() {
        McpSession session = new McpSession("mcp-sess-1", McpSurface.ONE, USER, UNIVERSE_ID,
                System.currentTimeMillis());
        session.pinBranch(MAIN_ID, "main", true);
        return session;
    }
}
