package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.report.ReportWorkflowTracker;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.workflow.WorkflowLogLifecycle;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 실패한 Data Endpoint 호출의 REPORT 턴도 node state 가 그 호출의 in/out(도구 이름·인자·실패 문구)이다.
 * 도구가 실패 결과를 돌려주든 작업이 던지든 같다 — LLM 이 없는 이 호출은 운영자 trace 가 무엇을 불렀는지 보일 곳이 여기뿐이다.
 * 공유받은 endpoint 를 부른 turn 과 Audit Log 줄은 부른 사람의 것이고 그 endpoint 의 소유자를 함께 적는다.
 * 쓰기 endpoint 의 호출도 그 사람의 REPORT 턴 하나이고, node state 는 그 실행의 값과 결과(applied·문장마다 바꾼 행 수)다.
 *
 * Rule: MSF-IR4, MSF-IR12
 */
class McpDataEndpointTraceTest {

    private static final ObjectMapper M = new ObjectMapper();
    private static final String USER = "user1";
    private static final Map<String, Object> ARGS = Map.of("question", "monthly sales", "sql", "SELECT 1");

    private final NodeService nodeService = mock(NodeService.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final WorkflowService workflowService = mock(WorkflowService.class);
    private final McpDataEndpointService endpointService = mock(McpDataEndpointService.class);
    private final McpDataEndpointToolService service = new McpDataEndpointToolService(endpointService, M,
            auditLogService, allowAll(),
            new ReportWorkflowTracker(workflowService, nodeService, mock(WorkflowLogLifecycle.class)),
            nodeService);
    private final McpSession session =
            new McpSession("s-1", McpSurface.DATA, null, null, System.currentTimeMillis());

    @Test
    void aCallThatThrowsLeavesTheCallsInputAndOutputAsNodeState() {
        when(endpointService.save(eq(USER), anyMap(), anyString()))
                .thenThrow(new IllegalStateException("saving the endpoint failed"));

        service.callTool(session, USER, McpDataEndpointCatalog.TOOL_CREATE_ENDPOINT, ARGS, true, USER);

        Map<String, Object> state = lastNodeState();
        assertThat(state).containsEntry("tool", McpDataEndpointCatalog.TOOL_CREATE_ENDPOINT)
                .containsEntry("arguments", ARGS)
                .containsEntry("isError", true);
        assertThat((String) state.get("result")).isNotBlank();
        assertThat((String) state.get("error")).contains("saving the endpoint failed");
    }

    @Test
    void aToolErrorResultLeavesTheCallsInputAndOutputAsNodeState() {
        when(endpointService.save(eq(USER), anyMap(), anyString()))
                .thenReturn(McpToolSupport.toolResult(M, "sql is required", true));

        service.callTool(session, USER, McpDataEndpointCatalog.TOOL_CREATE_ENDPOINT, ARGS, true, USER);

        assertThat(lastNodeState()).containsEntry("tool", McpDataEndpointCatalog.TOOL_CREATE_ENDPOINT)
                .containsEntry("arguments", ARGS)
                .containsEntry("result", "sql is required")
                .containsEntry("isError", true);
    }

    @Test
    void aCallOfAnEndpointSharedWithTheCallerNamesItsOwnerInTheTurnAndTheAuditLog() {
        Map<String, Object> call = Map.of("endpointId", "endpoint-7");
        when(endpointService.sharedOwnerOf(USER, "endpoint-7")).thenReturn("owner1");
        when(endpointService.run(eq(USER), anyMap(), anyString()))
                .thenReturn(McpToolSupport.toolResult(M, "the endpoint failed to run", true));

        service.callTool(session, USER, McpDataEndpointCatalog.TOOL_CALL_ENDPOINT, call, true, USER);

        assertThat(lastNodeState()).containsEntry("arguments", Map.of("endpointId", "endpoint-7",
                "endpointOwner", "owner1"));
        verify(auditLogService).recordAs(eq(USER), eq("tool." + McpDataEndpointCatalog.TOOL_CALL_ENDPOINT),
                eq("endpoint endpoint-7 of owner1"), eq(false), eq("the endpoint failed to run"), isNull());
    }

    @Test
    void aReadOfAnEndpointSharedWithTheCallerIsATurnAndAnAuditLineUnderItsOwnNameThatNamesTheOwner() {
        when(endpointService.sharedOwnerOf(USER, "endpoint-7")).thenReturn("owner1");
        when(endpointService.read(eq(USER), anyMap(), anyString()))
                .thenReturn(McpToolSupport.toolResult(M, "the endpoint failed to run", true));

        service.callTool(session, USER, McpDataEndpointCatalog.TOOL_READ_ENDPOINT, Map.of("endpointId", "endpoint-7"), true,
                USER);

        verify(workflowService).initializeWorkflow(anyString(), eq(USER), contains("ReadDataEndpoint endpointId=endpoint-7 owner=owner1"),
                eq(WorkflowType.REPORT));
        assertThat(lastNodeState()).containsEntry("tool", McpDataEndpointCatalog.TOOL_READ_ENDPOINT)
                .containsEntry("arguments", Map.of("endpointId", "endpoint-7", "endpointOwner", "owner1"));
        verify(auditLogService).recordAs(eq(USER), eq("tool." + McpDataEndpointCatalog.TOOL_READ_ENDPOINT),
                eq("endpoint endpoint-7 of owner1"), eq(false), eq("the endpoint failed to run"), isNull());
    }

    @Test
    void aCallOfAWriteEndpointIsTheCallersOwnTurnWithItsOutcomeAsNodeState() {
        Map<String, Object> call = Map.of("endpointId", "endpoint-7", "params", Map.of("status", "done"));
        when(endpointService.sharedOwnerOf(USER, "endpoint-7")).thenReturn("owner1");
        when(endpointService.run(eq(USER), anyMap(), anyString())).thenReturn(McpToolSupport.toolResult(M,
                M.valueToTree(new McpDataEndpointService.WriteOutcome("endpoint-7", true, "applied", List.of(3L))
                        .toMap()).toString(), false));

        service.callTool(session, USER, McpDataEndpointCatalog.TOOL_CALL_ENDPOINT, call, true, USER);

        verify(workflowService).initializeWorkflow(anyString(), eq(USER), contains("owner=owner1"),
                eq(WorkflowType.REPORT));
        Map<String, Object> state = completedNodeState();
        assertThat(state).containsEntry("tool", McpDataEndpointCatalog.TOOL_CALL_ENDPOINT)
                .containsEntry("isError", false);
        assertThat(state.get("arguments")).isEqualTo(Map.of("endpointId", "endpoint-7",
                "params", Map.of("status", "done"), "endpointOwner", "owner1"));
        assertThat((String) state.get("result")).contains("\"applied\":true").contains("\"rowsChanged\":3");
    }

    @Test
    void aWriteCallThatRolledBackClosesItsTurnAsFailedWithTheReason() {
        when(endpointService.run(eq(USER), anyMap(), anyString())).thenReturn(McpToolSupport.toolResult(M,
                M.valueToTree(new McpDataEndpointService.WriteOutcome("endpoint-7", false, "rolled back: deadlock",
                        List.of()).toMap()).toString(), true));

        service.callTool(session, USER, McpDataEndpointCatalog.TOOL_CALL_ENDPOINT, Map.of("endpointId", "endpoint-7"),
                true, USER);

        Map<String, Object> state = lastNodeState();
        assertThat(state).containsEntry("isError", true);
        assertThat((String) state.get("result")).contains("\"applied\":false").contains("rolled back: deadlock");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> completedNodeState() {
        ArgumentCaptor<String> nodeId = ArgumentCaptor.forClass(String.class);
        verify(nodeService).createNode(any(), nodeId.capture(), any());
        ArgumentCaptor<Map<String, Object>> state = ArgumentCaptor.forClass(Map.class);
        verify(nodeService).completeNode(eq(nodeId.getValue()), state.capture());
        return state.getValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> lastNodeState() {
        ArgumentCaptor<String> nodeId = ArgumentCaptor.forClass(String.class);
        verify(nodeService).createNode(any(), nodeId.capture(), any());
        ArgumentCaptor<Map<String, Object>> state = ArgumentCaptor.forClass(Map.class);
        verify(nodeService).replaceNodeState(eq(nodeId.getValue()), state.capture());
        return state.getValue();
    }

    private static ToolPolicyService allowAll() {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        return policies;
    }
}
