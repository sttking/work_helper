package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.tool.ToolResponseTuner;
import com.daquv.quvi.entity.GuardrailEvent;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Document;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Mode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — quvi 안의 agent 가 dispatcher 로 부르는 도구 호출은 MCP 표면의 호출과 같은 Guardrail 을 지난다. Enforce 의
 * Block 은 도구가 돌기 전에 거절하고, Mask 는 도구가 받는 인자와 모델이 읽는 결과 양쪽에서 걸린 자리를 가리고, 결과를 거두면 도구가
 * 이미 돌았다고 알린다. 도구가 던진 예외는 Guardrail 을 지나도 dispatcher 의 실패 응답 그대로다.
 *

 */
// 탐지기의 정규식 벽시계 예산 때문에 GuardrailServiceTest 와 같이 혼자 돈다.
@Isolated
class AgentToolCallsPassTheGuardrailTest {

    private static final String RRN = "900101-1234567";

    private final GuardrailPolicyService policy = mock(GuardrailPolicyService.class);
    private final GuardrailScope scope = mock(GuardrailScope.class);
    private final GuardrailEventRepository events = mock(GuardrailEventRepository.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final GuardrailService guardrail = new GuardrailService(policy, scope, events, audit, mapper);
    private final AtomicReference<Map<String, Object>> received = new AtomicReference<>();

    @BeforeEach
    void callersStandInNoUniverse() {
        when(scope.universeOfActor(any())).thenReturn(null);
    }

    private void enforce(GuardrailRule.Direction direction, GuardrailRule.Action action) {
        GuardrailRule rule = new GuardrailRule(direction, GuardrailRule.Detector.PII, action, true, List.of(), List.of(),
                null, null, List.of(), null, List.of());
        when(policy.current(null)).thenReturn(new Document(Mode.ENFORCE, Map.of("pii", rule)));
    }

    private String call(ToolHandler<AgentDomainState> handler) {
        ToolDispatcher<AgentDomainState> dispatcher = new ToolDispatcher<>(List.of(handler), audit,
                ToolCallGate.ALLOW_ALL, guardrail.forAgent("orchestrator"), ToolResponseTuner.NONE);
        ToolCall call = new ToolCall();
        call.setName("WriteFile");
        call.setArguments(Map.of("content", "고객 " + RRN));
        return dispatcher.executeTool(new FakeState(), call);
    }

    private ToolHandler<AgentDomainState> echoing() {
        return handler((state, tool, arguments) -> {
            received.set(arguments);
            return ToolResponse.success(Map.of("written", "고객 " + RRN));
        });
    }

    @Test
    void anInboundBlockRefusesBeforeTheToolRuns() {
        enforce(GuardrailRule.Direction.INBOUND, GuardrailRule.Action.BLOCK);

        String response = call(echoing());

        assertThat(received.get()).isNull();
        assertThat(ToolResponse.errorCode(response)).isEqualTo(ToolResponse.NOT_PERMITTED);
        assertThat(ToolResponse.errorReason(response)).contains("pii").doesNotContain("1234567");
        verify(audit).recordAs(eq("alice"), eq("tool.WriteFile"), any(), eq(false), anyString(), any());
        ArgumentCaptor<GuardrailEvent> saved = ArgumentCaptor.forClass(GuardrailEvent.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getSurface()).isEqualTo("orchestrator");
        assertThat(saved.getValue().getTool()).isEqualTo("WriteFile");
    }

    @Test
    void maskHidesTheSpanInTheArgumentsAndInTheResultTheModelReads() throws IOException {
        enforce(GuardrailRule.Direction.INBOUND, GuardrailRule.Action.MASK);
        String inboundOnly = call(echoing());
        assertThat(received.get().get("content").toString()).contains("[masked:RRN]").doesNotContain("1234567");
        assertThat(inboundOnly).contains("1234567");

        enforce(GuardrailRule.Direction.OUTBOUND, GuardrailRule.Action.MASK);
        String response = call(echoing());

        assertThat(ToolResponse.isError(response)).isFalse();
        assertThat(mapper.readTree(response).path("data").path("written").asText())
                .contains("[masked:RRN]").doesNotContain("1234567");
    }

    @Test
    void aHeldBackResultSaysTheToolAlreadyRan() {
        enforce(GuardrailRule.Direction.OUTBOUND, GuardrailRule.Action.BLOCK);

        String response = call(echoing());

        assertThat(received.get()).isNotNull();
        assertThat(ToolResponse.errorCode(response)).isEqualTo(ToolResponse.RESULT_WITHHELD);
        assertThat(response).doesNotContain("1234567");
        // 도구가 한 일은 제 줄로 남는다 — 거둔 일은 이벤트가 든다.
        verify(audit).recordAs(eq("alice"), eq("tool.WriteFile"), any(), eq(true), any(), any());
    }

    @Test
    void aToolFailureStaysTheDispatchersFailure() {
        enforce(GuardrailRule.Direction.OUTBOUND, GuardrailRule.Action.FLAG);

        String response = call(handler((state, tool, arguments) -> {
            throw new IOException("디스크가 찼습니다");
        }));

        assertThat(ToolResponse.errorCode(response)).isEqualTo(ToolResponse.INTERNAL_ERROR);
        assertThat(ToolResponse.errorReason(response)).endsWith("디스크가 찼습니다");
    }

    @FunctionalInterface
    private interface Body {
        String run(AgentDomainState state, String tool, Map<String, Object> arguments) throws Exception;
    }

    private static ToolHandler<AgentDomainState> handler(Body body) {
        return new ToolHandler<>() {
            @Override
            public String execute(AgentDomainState state, String toolName, Map<String, Object> arguments)
                    throws Exception {
                return body.run(state, toolName, arguments);
            }

            @Override
            public boolean canHandle(String toolName) {
                return "WriteFile".equals(toolName);
            }
        };
    }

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
}
