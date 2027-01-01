package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — agent tool 의 Audit Log 줄은 대상에 고친 항목의 이름이 앉고 발화의 좌표는 요청 요약에
 * 남는다. 조회 tool 은 대화가 격발한 것이면 남지 않고, 대화가 없는 표면({@code recordingReads})이면 남는다.
 *
 * Rule: AU-I9
 */
class ToolDispatcherAuditRowTest {

    private final AuditLogService auditLogService = mock(AuditLogService.class);

    private final ToolHandler<AgentState> echo = new ToolHandler<>() {
        @Override
        public boolean canHandle(String toolName) {
            return true;
        }

        @Override
        public String execute(AgentState state, String toolName, Map<String, Object> arguments) {
            return "{\"success\":true}";
        }
    };

    private final ToolDispatcher<AgentState> handler =
            new ToolDispatcher<>(List.of(echo), auditLogService, ToolCallGate.ALLOW_ALL);

    @Test
    void editRowNamesTheItemAndKeepsTheWorkflowInTheSummary() {
        handler.executeTool(state(), call("EditExpression", Map.of("name", "net", "newExpr", "SUM(t.amt)")));

        ArgumentCaptor<String> target = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).recordAs(eq("op-1"), eq("tool.EditExpression"), target.capture(), eq(true),
                any(), summary.capture());
        assertThat(target.getValue()).isEqualTo("expression net");
        assertThat(summary.getValue()).startsWith("workflowId=wf-1 ").contains("newExpr=SUM(t.amt)");
    }

    @Test
    void readToolIsNotRecordedWhenTheConversationHoldsIt() {
        handler.executeTool(state(), call("GetTableSchema", Map.of("tables", List.of("ORDERS"))));

        verify(auditLogService, never()).recordAs(any(), any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void readToolIsRecordedOnASurfaceWithoutAConversation() {
        handler.recordingReads().executeTool(state(), call("GetTableSchema", Map.of("tables", List.of("ORDERS"))));

        verify(auditLogService).recordAs(eq("op-1"), eq("tool.GetTableSchema"), eq("table ORDERS"), eq(true),
                any(), any());
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setWorkflowId("wf-1");
        state.agentContext().setActingUserId("op-1");
        return state;
    }

    private static ToolCall call(String name, Map<String, Object> arguments) {
        return ToolCall.builder().name(name).arguments(arguments).build();
    }
}
