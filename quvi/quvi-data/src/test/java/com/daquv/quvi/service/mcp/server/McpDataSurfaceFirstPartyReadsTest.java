package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 데이터 표면의 조회(직접 도구)는 부른 쪽이 밖의 agent 일 때만 남는다. quvi-data 자신의
 * Orchestrator 가 chat 대화를 대신해 부른 조회는 그 chat 대화가 들고 있어, 여기도 남기면 같은 조회가 두 벌이 된다. Tool Policy
 * 거절은 부른 쪽과 상관없이 남는다 — 막힌 시도는 어느 대화도 들고 있지 않다.
 *
 * Rule: AU-I2, AU-I3, AU-I9
 */
class McpDataSurfaceFirstPartyReadsTest {

    private static final String USER = "u1";

    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final McpSession session = new McpSession("s1", McpSurface.DATA, USER, 1L, System.currentTimeMillis());
    private final ToolPolicyService policy = mock(ToolPolicyService.class);
    private final SettingService settings = mock(SettingService.class);
    private McpDataPlaneService service;

    @BeforeEach
    void setUp() {
        ToolHandler<ExecuteSqlState> schema = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ExecuteSqlState state, String toolName, Map<String, Object> arguments) {
                return "{\"success\":true}";
            }
        };
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildDataToolSurface(any(), any(), any())).thenReturn(new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(schema), auditLogService, ToolCallGate.ALLOW_ALL)));
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(QuviRuntimeConfiguration.builder().build());
        when(settings.universeIdOf(USER)).thenReturn(null);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        service = new McpDataPlaneService(configProvider, factory, settings, mock(SlVersionService.class), policy, JsonMappers.DEFAULT, null, auditLogService, InquiryPurposeGate.OPEN);
    }

    @Test
    void anOutsideAgentsReadIsRecorded() {
        service.callTool(session, USER, "GetTableSchema", Map.of("tables", List.of("ORDERS")), true, USER);

        verify(auditLogService).recordAs(eq(USER), eq("tool.GetTableSchema"), any(), eq(true), any(), any());
    }

    @Test
    void theLineCarriesTheUniverseThePersonStoodInWhenTheyRead() {
        when(settings.universeIdOf(USER)).thenReturn(7L);

        service.callTool(session, USER, "ExecuteSql", Map.of("sql", "SELECT 1"), true, USER);

        verify(auditLogService).recordAs(eq(USER), eq("tool.ExecuteSql"), any(), eq(true), any(), any(), eq(7L));
    }

    @Test
    void theOrchestratorsReadForAChatConversationIsNotRecordedAgain() {
        service.callTool(session, USER, "GetTableSchema", Map.of("tables", List.of("ORDERS")), false, USER);

        verify(auditLogService, never()).recordAs(any(), any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void aToolPolicyRefusalIsRecordedWhoeverCalled() {
        when(policy.forSurface(anyString()))
                .thenReturn((user, tool) -> ToolCallGate.Decision.deny("not permitted", "policy: MakeDataResponse"));

        service.callTool(session, USER, "MakeDataResponse", Map.of("text", "q"), false, USER);

        verify(auditLogService).recordAs(eq(USER), eq("tool.MakeDataResponse"), eq("quvi-data"), eq(false),
                eq("policy: MakeDataResponse"), eq("text=q"));
    }
}
