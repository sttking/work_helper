package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP 표면이 dispatcher 에 닿기 전에 끊은 호출(stale pin, versionId·도구 표면을 정하다 난 실패)도 그
 * 도구의 막힌 줄로 남는다. 이 표면들의 호출은 dispatcher 만 남기므로, 여기서 남기지 않으면 막힌 시도는 어디에도 없다.
 *
 * Rule: AU-I2, AU-I3
 */
class McpPreDispatchRefusalAuditTest {

    private static final Long UNIVERSE_ID = 901L;
    private static final String USER = "qv_demo";

    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
    private final ComponentFactory componentFactory = mock(ComponentFactory.class);
    private final SlVersionService slVersionService = mock(SlVersionService.class);
    private final ToolPolicyService toolPolicyService = mock(ToolPolicyService.class);
    private final SettingService settingService = mock(SettingService.class);

    @BeforeEach
    void setUp() {
        when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);
    }

    @Test
    void aWriteRefusedForAStalePinIsRecordedAsBlockedWithThePin() {
        McpSession session = botSession();
        session.pinBranch(500L, "mcp-qv_demo-20261109-v0001", false);
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(ofAnotherUniverse(500L)));
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("tableName", "ORDERS");
        args.put("password", "hunter2");

        JsonNode result = botService().callTool(session, "EditTable", args);

        assertThat(result.path("isError").asBoolean()).isTrue();

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).recordAs(eq(USER), eq("tool.EditTable"), eq("table ORDERS"), eq(false),
                eq("stale pin: branch 'mcp-qv_demo-20261109-v0001' (versionId=500)"), summary.capture());
        assertThat(summary.getValue()).contains("tableName=ORDERS").doesNotContain("hunter2");
    }

    @Test
    void aCallRefusedBecauseTheUniverseChangedIsRecordedAsBlocked() {
        McpSession session = botSession();
        session.pinBranch(500L, "mcp-qv_demo-20261109-v0001", false);
        when(settingService.universeIdOf(USER)).thenReturn(902L);

        JsonNode result = botService().callTool(session, "EditTable", Map.of("tableName", "ORDERS"));

        assertThat(result.path("isError").asBoolean()).isTrue();

        verify(auditLogService).recordAs(eq(USER), eq("tool.EditTable"), eq("table ORDERS"), eq(false),
                eq("universe changed: session universeId=901, current universeId=902"), any());
    }

    @Test
    void aBotCallWhoseToolSurfaceCouldNotBeBuiltIsRecordedAsBlocked() {
        McpSession session = botSession();
        session.pinBranch(100L, "main", true);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenThrow(new IllegalArgumentException("no LLM is configured"));

        JsonNode result = botService().callTool(session, "GetTableSchema", Map.of("tables", List.of("ORDERS")));

        assertThat(result.path("isError").asBoolean()).isTrue();

        verify(auditLogService).recordAs(eq(USER), eq("tool.GetTableSchema"), eq("table ORDERS"), eq(false),
                eq("no LLM is configured"), any());
    }

    @Test
    void anOutsideAgentsDataCallWhoseToolSurfaceCouldNotBeBuiltIsRecordedAsBlocked() {
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenThrow(new IllegalArgumentException("no LLM is configured"));

        JsonNode result = dataService().callTool(dataSession(), USER, "ExecuteSql",
                Map.of("sql", "select 1"), true, USER);

        assertThat(result.path("isError").asBoolean()).isTrue();

        verify(auditLogService).recordAs(eq(USER), eq("tool.ExecuteSql"), any(), eq(false),
                startsWith("no LLM is configured"), eq("sql=select 1"));
    }

    @Test
    void theOrchestratorsDataReadThatFailedBeforeDispatchIsLeftToTheChatConversation() {
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenThrow(new IllegalArgumentException("no LLM is configured"));

        dataService().callTool(dataSession(), USER, "ExecuteSql", Map.of("sql", "select 1"), false, USER);

        verify(auditLogService, never()).recordAs(any(), any(), any(), anyBoolean(), any(), any());
    }

    private McpServerToolService botService() {
        return new McpServerToolService(configProvider, componentFactory, mock(BranchContextService.class),
                slVersionService, toolPolicyService, auditLogService, settingService,
                mock(McpToolRegistry.class), mock(DbSourceService.class));
    }

    private McpDataPlaneService dataService() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(null);
        return new McpDataPlaneService(configProvider, componentFactory, settings, null, toolPolicyService, JsonMappers.DEFAULT, null, auditLogService, InquiryPurposeGate.OPEN);
    }

    private static McpSession botSession() {
        return new McpSession("mcp-sess-1", McpSurface.BOT, USER, UNIVERSE_ID, System.currentTimeMillis());
    }

    private static McpSession dataSession() {
        return new McpSession("mcp-sess-2", McpSurface.DATA, USER, UNIVERSE_ID, System.currentTimeMillis());
    }

    // 머지·닫힌 Branch 는 main 으로 옮겨 끊지 않는다 — pin 이 끊기는 것은 다른 Universe 의 Version 일 때다
    private static LayerVersion ofAnotherUniverse(Long versionId) {
        LayerVersion v = LayerVersion.builder()
                .branchName("mcp-qv_demo-20261109-v0001")
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE_ID + 1)
                .build();
        return LayerVersionFixtures.withId(versionId, v);
    }
}
