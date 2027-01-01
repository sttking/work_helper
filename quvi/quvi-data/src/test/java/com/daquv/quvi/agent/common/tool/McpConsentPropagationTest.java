package com.daquv.quvi.agent.common.tool;

import static org.mockito.Mockito.mock;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.exception.agent.UserActionRequiredException;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.mcp.oauth.McpConsentRequiredException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-08-10 q-play 계정 연결이 끊긴 상태로 휴가 일정을 물었더니, 재인증 안내가
 *  tool-result 문자열로만 전달돼 모델이 그걸 무시하고 남은 경로로 "8월 휴가 일정 없음" 이라는 답을
 *  지어냈다(캘린더를 못 읽었다는 사실이 답에 전혀 실리지 않음).
 *
 *  <p>잠그는 것: 계정 DbSource 요구는 tool-result 로 되돌아가지 않고 턴을 끝낸다 — 모델의 재량에 맡기지
 *  않는다. 안내 문구(인증 링크 포함)는 errorAnswer 에 실려 그대로 finalAnswer 가 된다. 그 외 MCP 실패는
 *  종전대로 tool-result 로 돌아가 모델이 스스로 교정한다.
 *
 * Rule: MC-C4, MC-I6
 */
@ExtendWith(MockitoExtension.class)
class McpConsentPropagationTest {

    private static final String TOOL = "qplay__company_calendar_lookup";
    private static final String AUTHORIZE_URL =
            "https://quvi.example/v3/mcp/oauth/authorize?server=qplay&ticket=abc";

    @Mock private McpToolService mcpToolService;

    /** 루프 인프라 없이 handler 만 돌리기 위한 최소 state. */
    private static final class FakeState implements AgentDomainState {
        private final ToolCallingAgentContext ctx = new ToolCallingAgentContext();

        @Override
        public ToolCallingAgentContext agentContext() {
            return ctx;
        }

        @Override
        public Map<String, Object> toPersistedStateMap() {
            return Map.of();
        }
    }

    private void givenToolFailsWith(RuntimeException failure) {
        when(mcpToolService.callTool(anyString(), anyMap(), any())).thenThrow(failure);
    }

    private McpConsentRequiredException consentRequired() {
        return new McpConsentRequiredException("qplay", AUTHORIZE_URL);
    }

    @Test
    void consent_required_ends_the_turn_and_carries_the_link_to_the_answer() {
        // Given
        givenToolFailsWith(consentRequired());
        McpToolHandler<FakeState> handler = new McpToolHandler<>(mcpToolService);
        FakeState state = new FakeState();

        // When
        Throwable thrown = catchThrowable(() -> handler.execute(state, TOOL, Map.of()));

        // Then — 문자열로 돌려주면 모델이 무시할 수 있다. 던져야 턴이 끝난다.
        assertThat(thrown).isInstanceOf(UserActionRequiredException.class);
        // executor 가 errorAnswer 를 finalAnswer 로 승격하므로, 링크가 여기 없으면 사용자에게 도달할
        // 경로가 없다.
        assertThat(state.getErrorAnswer()).contains(AUTHORIZE_URL);
    }

    @Test
    void dispatcher_does_not_swallow_it() {
        // Given — ToolDispatcher 의 포괄 catch 가 한 번 더 삼키던 자리
        givenToolFailsWith(consentRequired());
        ToolDispatcher<FakeState> dispatcher = new ToolDispatcher<>(
                List.of(handlerFor(TOOL)), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);

        // When / Then
        assertThatThrownBy(() -> dispatcher.executeTool(new FakeState(), toolCall()))
                .isInstanceOf(UserActionRequiredException.class);
    }

    @Test
    void other_mcp_failures_still_come_back_as_tool_results() {
        // Given — 일반 실패는 모델이 다른 경로로 복구할 수 있다. 그 경계를 같이 무너뜨리지 않는다.
        givenToolFailsWith(new McpToolClient.McpClientException("upstream 503"));
        ToolDispatcher<FakeState> dispatcher = new ToolDispatcher<>(List.of(handlerFor(TOOL)), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);

        // When
        String result = dispatcher.executeTool(new FakeState(), toolCall());

        // Then
        assertThat(result).contains("MCP_TOOL_ERROR").contains("upstream 503");
    }

    private McpToolHandler<FakeState> handlerFor(String toolName) {
        when(mcpToolService.contains(toolName)).thenReturn(true);
        return new McpToolHandler<>(mcpToolService);
    }

    private static ToolCall toolCall() {
        return ToolCall.builder().id("call-1").name(TOOL).arguments(Map.of()).build();
    }
}
