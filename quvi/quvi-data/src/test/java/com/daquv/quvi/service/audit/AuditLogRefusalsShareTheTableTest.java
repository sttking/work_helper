package com.daquv.quvi.service.audit;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.dto.tool.ToolCall;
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
 * Purpose: invariant — 통과한 조작과 막힌 조작이 같은 표에 같은 모양으로 남는다.
 *
 * <p>잠그는 주장 셋:
 * <ul>
 *   <li><b>막힌 도구 호출도 남는다</b> — 핸들러가 던졌든 실패 봉투로 돌려줬든. 성공만 남긴 기록은
 *       "일어난 일" 에만 답하고 "막힌 일" 에는 답하지 못한다. 심사가 묻는 쪽은 대개 후자다.</li>
 *   <li><b>조회는 이 표에 안 남는다</b> — 질문과 그 SQL 과 결과는 대화가 이미 들고 있다.</li>
 *   <li><b>모르는 도구는 남는다</b> — 기본값이 "안 남긴다" 면 새로 붙는 것이 조용히 빠진다.</li>
 *   <li><b>다른 표면이 남기는 호출은 한 번만 남는다</b> — chat 의 Orchestrator 가 데이터 표면을 부르면 그 표면이 남긴다.</li>
 * </ul>
 *
 * Rule: AU-A1, AU-C3, AU-I2, AU-I7
 */
class AuditLogRefusalsShareTheTableTest {

    private static final class FakeState implements AgentDomainState {
        private final ToolCallingAgentContext ctx = new ToolCallingAgentContext();

        FakeState() {
            ctx.setActingUserId("alice");
        }

        @Override
        public ToolCallingAgentContext agentContext() {
            return ctx;
        }

        @Override
        public Map<String, Object> toPersistedStateMap() {
            return Map.of();
        }
    }

    private static ToolHandler<AgentDomainState> handler(String name, boolean fails) {
        return new ToolHandler<>() {
            @Override
            public String execute(AgentDomainState state, String toolName, Map<String, Object> arguments)
                    throws Exception {
                if (fails) {
                    throw new IllegalStateException("권한이 없습니다");
                }
                return "{}";
            }

            @Override
            public boolean canHandle(String toolName) {
                return name.equals(toolName);
            }
        };
    }

    private static ToolHandler<AgentDomainState> refusing(String name) {
        return new ToolHandler<>() {
            @Override
            public String execute(AgentDomainState state, String toolName, Map<String, Object> arguments) {
                return ToolResponse.error(ToolResponse.PROTECTED_RID, "제품이 소유한 행입니다");
            }

            @Override
            public boolean canHandle(String toolName) {
                return name.equals(toolName);
            }
        };
    }

    private static ToolCall call(String name) {
        ToolCall toolCall = new ToolCall();
        toolCall.setName(name);
        toolCall.setArguments(Map.of("password", "hunter2"));
        return toolCall;
    }

    @Test
    void 막힌_도구_호출도_같은_표에_남는다() {
        AuditLogService audit = mock(AuditLogService.class);
        new ToolDispatcher<AgentDomainState>(List.of(handler("EditTable", true)), audit, ToolCallGate.ALLOW_ALL)
                .executeTool(new FakeState(), call("EditTable"));

        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(eq("alice"), eq("tool.EditTable"), any(), eq(false),
                reason.capture(), any());
        assertThat(reason.getValue()).contains("권한이 없습니다");
    }

    @Test
    void 핸들러가_실패_봉투로_거절한_호출도_막힘으로_남는다() {
        AuditLogService audit = mock(AuditLogService.class);
        new ToolDispatcher<AgentDomainState>(List.of(refusing("EditContext")), audit, ToolCallGate.ALLOW_ALL)
                .executeTool(new FakeState(), call("EditContext"));

        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(eq("alice"), eq("tool.EditContext"), any(), eq(false),
                reason.capture(), any());
        assertThat(reason.getValue()).isEqualTo("PROTECTED_RID: 제품이 소유한 행입니다");
    }

    @Test
    void 통과한_도구_호출은_허용으로_남고_비밀값은_안_남는다() {
        AuditLogService audit = mock(AuditLogService.class);
        new ToolDispatcher<AgentDomainState>(List.of(handler("EditTable", false)), audit, ToolCallGate.ALLOW_ALL)
                .executeTool(new FakeState(), call("EditTable"));

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(eq("alice"), eq("tool.EditTable"), any(), eq(true), any(),
                summary.capture());
        assertThat(summary.getValue()).doesNotContain("hunter2");
    }

    @Test
    void 조회_도구는_이_표에_안_남는다() {
        AuditLogService audit = mock(AuditLogService.class);
        new ToolDispatcher<AgentDomainState>(List.of(handler("ExecuteSql", false)), audit, ToolCallGate.ALLOW_ALL)
                .executeTool(new FakeState(), call("ExecuteSql"));

        verify(audit, never()).recordAs(any(), any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void 다른_표면이_남기는_호출은_여기서_한_번_더_남지_않는다() {
        AuditLogService audit = mock(AuditLogService.class);
        ToolHandler<AgentDomainState> surface = new ToolHandler<>() {
            @Override
            public String execute(AgentDomainState state, String toolName, Map<String, Object> arguments) {
                return "{}";
            }

            @Override
            public boolean canHandle(String toolName) {
                return "SendNotification".equals(toolName);
            }

            @Override
            public boolean recordedElsewhere(String toolName, String response) {
                return true;
            }
        };
        new ToolDispatcher<AgentDomainState>(List.of(surface), audit, ToolCallGate.ALLOW_ALL)
                .executeTool(new FakeState(), call("SendNotification"));

        verify(audit, never()).recordAs(any(), any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void 모르는_도구는_남는다() {
        AuditLogService audit = mock(AuditLogService.class);
        new ToolDispatcher<AgentDomainState>(List.of(handler("remote__doSomething", false)), audit, ToolCallGate.ALLOW_ALL)
                .executeTool(new FakeState(), call("remote__doSomething"));

        verify(audit).recordAs(eq("alice"), eq("tool.remote__doSomething"), any(), eq(true), any(), any());
    }
}
