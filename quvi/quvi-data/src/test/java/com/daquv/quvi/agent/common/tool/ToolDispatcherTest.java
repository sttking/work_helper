package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolHandler;
import static org.mockito.Mockito.mock;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.agent.common.AgentState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `ToolDispatcher` 의 tool dispatch 정책:
 *          (1) **first-match-wins**: handler list 순회, 첫 `canHandle(name)=true` 가 호출됨,
 *          (2) **unknown tool → error JSON** (silent skip 안 함 — LLM 이 미등록 tool 호출 시
 *              명확한 에러 응답을 받아 retry 신호로 사용),
 *          (3) **handler exception → error JSON wrap** (예외가 agent loop 까지 전파되어
 *              fail-fast 되지 않게. tool 단위 실패는 LLM 에 메시지로 돌려주고 loop 계속),
 *          (4) **first match 후 나머지 handler `canHandle` 호출 안 함** (성능 + side-effect 차단).
 *          본 dispatch 가 모든 agent 의 tool 호출 entry point.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
@ExtendWith(MockitoExtension.class)
public class ToolDispatcherTest {

    @Mock
    private ToolHandler handler1;

    @Mock
    private ToolHandler handler2;

    private ToolDispatcher toolHandler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        toolHandler = new ToolDispatcher(List.of(handler1, handler2), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);
        agentState = new AgentState();
        agentState.setWorkflowId("wf-1");
    }

    @Test
    public void testExecuteTool_CorrectHandlerRouting() throws Exception {
        // Given
        when(handler1.canHandle("TestTool.action")).thenReturn(true);
        when(handler1.execute(any(), eq("TestTool.action"), any())).thenReturn("success response");

        ToolCall toolCall = ToolCall.builder()
                .id("tc-1").name("TestTool.action")
                .arguments(Map.of("key", "value")).build();

        // When
        String result = toolHandler.executeTool(agentState, toolCall);

        // Then
        assertThat(result).isEqualTo("success response");
        verify(handler1).execute(any(), eq("TestTool.action"), any());
        verify(handler2, never()).execute(any(), anyString(), any());
    }

    @Test
    public void testExecuteTool_UnknownTool_ReturnsErrorJson() {
        // Given
        when(handler1.canHandle("Unknown.tool")).thenReturn(false);
        when(handler2.canHandle("Unknown.tool")).thenReturn(false);

        ToolCall toolCall = ToolCall.builder()
                .id("tc-1").name("Unknown.tool")
                .arguments(Map.of()).build();

        // When
        String result = toolHandler.executeTool(agentState, toolCall);

        // Then
        assertThat(result).contains("error");
        assertThat(result).contains("Unknown tool");
    }

    @Test
    public void testExecuteTool_HandlerException_ReturnsErrorJson() throws Exception {
        // Given
        when(handler1.canHandle("TestTool.fail")).thenReturn(true);
        when(handler1.execute(any(), eq("TestTool.fail"), any()))
                .thenThrow(new RuntimeException("handler error"));

        ToolCall toolCall = ToolCall.builder()
                .id("tc-1").name("TestTool.fail")
                .arguments(Map.of()).build();

        // When
        String result = toolHandler.executeTool(agentState, toolCall);

        // Then
        assertThat(result).contains("error");
        assertThat(result).contains("handler error");
    }

    @Test
    public void testExecuteTool_FirstMatchingHandlerUsed() throws Exception {
        // Given
        when(handler1.canHandle("SharedTool.action")).thenReturn(true);
        when(handler1.execute(any(), eq("SharedTool.action"), any())).thenReturn("from handler1");

        ToolCall toolCall = ToolCall.builder()
                .id("tc-1").name("SharedTool.action")
                .arguments(Map.of()).build();

        // When
        String result = toolHandler.executeTool(agentState, toolCall);

        // Then
        assertThat(result).isEqualTo("from handler1");
        verify(handler2, never()).canHandle(anyString());
    }
}
