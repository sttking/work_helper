package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: boundary — ToolDispatcher 는 호출이 읽는 version 과 함께 모든 결과(핸들러 응답·관문 거절·핸들러 예외)를 tuner 에 건다.
 * tuner 가 없는 dispatcher 는 결과를 그대로 낸다.
 *
 * Rule: CTX-C13
 */
class ToolDispatcherTuningTest {

    private static final String TOOL = "ToolDispatcherTuningProbe";

    private final List<String> seen = new ArrayList<>();

    private final ToolResponseTuner recording = (versionId, tool, response) -> {
        seen.add(versionId + ":" + tool);
        return response + "|tuned";
    };

    private static ToolHandler<AgentDomainState> handler(String response, boolean throwing) {
        return new ToolHandler<>() {
            @Override
            public String execute(AgentDomainState state, String toolName, Map<String, Object> arguments) {
                if (throwing) throw new IllegalStateException("boom");
                return response;
            }

            @Override
            public boolean canHandle(String toolName) {
                return TOOL.equals(toolName);
            }
        };
    }

    private static ToolCall call() {
        ToolCall call = new ToolCall();
        call.setName(TOOL);
        call.setArguments(Map.of());
        return call;
    }

    private static AgentDomainState state(Long versionId) {
        ToolCallingAgentContext ctx = new ToolCallingAgentContext();
        return new AgentDomainState() {
            @Override
            public ToolCallingAgentContext agentContext() {
                return ctx;
            }

            @Override
            public Long getVersionId() {
                return versionId;
            }

            @Override
            public Map<String, Object> toPersistedStateMap() {
                return Map.of();
            }
        };
    }

    @Test
    void handlerResponseIsTunedWithTheVersionTheCallReads() {
        var dispatcher = new ToolDispatcher<AgentDomainState>(List.of(handler("ok", false)),
                mock(AuditLogService.class), ToolCallGate.ALLOW_ALL, ToolCallGuard.NONE, recording);

        assertThat(dispatcher.executeTool(state(7L), call())).isEqualTo("ok|tuned");
        assertThat(seen).containsExactly("7:" + TOOL);
    }

    @Test
    void gateRefusalAndHandlerExceptionAreTunedToo() {
        var refused = new ToolDispatcher<AgentDomainState>(List.of(handler("ok", false)),
                mock(AuditLogService.class), (user, tool) -> ToolCallGate.Decision.deny("no", "r"), ToolCallGuard.NONE, recording);
        var failing = new ToolDispatcher<AgentDomainState>(List.of(handler("ok", true)),
                mock(AuditLogService.class), ToolCallGate.ALLOW_ALL, ToolCallGuard.NONE, recording);

        assertThat(refused.executeTool(state(7L), call())).contains(ToolResponse.NOT_PERMITTED).endsWith("|tuned");
        assertThat(failing.executeTool(state(7L), call())).contains(ToolResponse.INTERNAL_ERROR).endsWith("|tuned");
    }

    @Test
    void withoutATunerTheResponseIsExactlyWhatTheHandlerReturned() {
        var dispatcher = new ToolDispatcher<AgentDomainState>(List.of(handler("ok", false)),
                mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);

        assertThat(dispatcher.executeTool(state(7L), call())).isEqualTo("ok");
    }
}
