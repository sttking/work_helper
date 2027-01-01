package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 대화가 없는 MCP 표면의 tool 호출은 조회까지 Audit Log 에 남는다. Data Endpoint 호출은
 * 그 endpoint 를 대상으로 남아야 한다 — 공통 입구가 MCP 경로를 빼므로 이 자리가 아니면 어디에도 없다. quvi-data 자신의
 * Orchestrator 가 부른 조회(목록·호출)는 chat 대화가 결과를 들어 남지 않고, 등록·갱신·삭제는 누가 불렀든 남는다.
 *
 * Rule: AU-C3, AU-I9, MSF-IR4
 */
class McpDataEndpointAuditTest {

    private static final ObjectMapper M = new ObjectMapper();
    private static final String OPERATOR = "op";

    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final McpDataEndpointService endpointService = mock(McpDataEndpointService.class);
    private final McpDataEndpointToolService service = new McpDataEndpointToolService(endpointService, M, auditLogService,
            allowAll(), null, null);
    private final McpSession session =
            new McpSession("s-1", McpSurface.DATA, null, null, System.currentTimeMillis());

    @Test
    void deletingAnEndpointIsRecordedWithTheEndpointAsTarget() {
        when(endpointService.delete(any(), anyMap())).thenReturn(McpToolSupport.toolResult(M, "{}", false));

        service.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT, Map.of("endpointId", "endpoint-7"), true, OPERATOR);

        verify(auditLogService).recordAs(eq(OPERATOR), eq("tool." + McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT),
                eq("endpoint endpoint-7"), eq(true), isNull(), isNull());
    }

    @Test
    void listingEndpointsIsRecordedToo() {
        when(endpointService.list(OPERATOR)).thenReturn(McpToolSupport.toolResult(M, "{}", false));

        service.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, Map.of(), true, OPERATOR);

        verify(auditLogService).recordAs(eq(OPERATOR), eq("tool." + McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS), any(),
                eq(true), isNull(), isNull());
    }

    // quvi-data 자신의 Orchestrator 가 부른 조회는 chat 대화가 결과를 든다 — 여기도 남기면 두 벌이다.
    @Test
    void theOrchestratorsListingIsNotRecordedAgain() {
        when(endpointService.list(OPERATOR)).thenReturn(McpToolSupport.toolResult(M, "{}", false));

        service.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, Map.of(), false, OPERATOR);

        verify(auditLogService, never()).recordAs(any(), any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void theOrchestratorsDeletionIsStillRecorded() {
        when(endpointService.delete(any(), anyMap())).thenReturn(McpToolSupport.toolResult(M, "{}", false));

        service.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT, Map.of("endpointId", "endpoint-7"),
                false, OPERATOR);

        verify(auditLogService).recordAs(eq(OPERATOR), eq("tool." + McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT),
                eq("endpoint endpoint-7"), eq(true), isNull(), isNull());
    }

    @Test
    void aDeletionThatThrowsLeavesABlockedLineWhoeverCalled() {
        when(endpointService.delete(any(), anyMap())).thenThrow(new IllegalArgumentException("endpoint not found"));

        service.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT, Map.of("endpointId", "endpoint-7"),
                false, OPERATOR);

        verify(auditLogService).recordAs(eq(OPERATOR), eq("tool." + McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT),
                eq("endpoint endpoint-7"), eq(false), eq("endpoint not found"), isNull());
    }

    @Test
    void anOutsideAgentsListingThatThrowsLeavesABlockedLine() {
        when(endpointService.list(OPERATOR)).thenThrow(new IllegalArgumentException("bad filter"));

        service.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, Map.of(), true, OPERATOR);

        verify(auditLogService).recordAs(eq(OPERATOR), eq("tool." + McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS), any(),
                eq(false), eq("bad filter"), isNull());
    }

    @Test
    void theOrchestratorsListingThatThrowsIsNotRecorded() {
        when(endpointService.list(OPERATOR)).thenThrow(new IllegalArgumentException("bad filter"));

        service.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, Map.of(), false, OPERATOR);

        verify(auditLogService, never()).recordAs(any(), any(), any(), anyBoolean(), any(), any());
    }

    // 막힌 줄의 Reason 은 왜인지를 말한다 — Tool Policy 거절과 도구 실패가 같은 두 낱말이면 둘을 가를 수 없다.
    @Test
    void aToolPolicyRefusalCarriesTheRefusalAsReason() {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.forSurface(McpSurface.DATA.getServerName()))
                .thenReturn((userId, toolName) -> ToolCallGate.Decision.deny("not for you", "Tool Policy: Universe 밖"));
        McpDataEndpointToolService refusing = new McpDataEndpointToolService(endpointService, M, auditLogService,
                policies, null, null);

        refusing.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT,
                Map.of("endpointId", "endpoint-7"), true, OPERATOR);

        verify(auditLogService).recordAs(eq(OPERATOR), eq("tool." + McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT),
                eq("endpoint endpoint-7"), eq(false), eq("Tool Policy: Universe 밖"), isNull());
    }

    @Test
    void aToolErrorResultCarriesItsMessageAsReason() {
        when(endpointService.delete(any(), anyMap())).thenReturn(McpToolSupport.toolResult(M, "unknown endpointId", true));

        service.callTool(session, OPERATOR, McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT, Map.of("endpointId", "endpoint-7"),
                true, OPERATOR);

        verify(auditLogService).recordAs(eq(OPERATOR), eq("tool." + McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT),
                eq("endpoint endpoint-7"), eq(false), eq("unknown endpointId"), isNull());
    }

    private static ToolPolicyService allowAll() {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        return policies;
    }
}
