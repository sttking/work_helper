package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Tool Policy 가 막은 호출은 tool 을 실행하지 않고 Audit Log 에 거절로 남는다.
 * 정책이 없는 tool 은 기본값("모두 허용")이면 지금처럼 불린다. 이름을 올린 사람은 고른 역할이 없어도 통과하고,
 * 행위자를 모르면 정책이 걸린 tool 은 막힌다. MCP 표면에서 부른 tool 은 표면 정책(`<표면>:<tool>`)이 있으면 그것으로,
 * 없으면 tool 이름의 정책으로 잰다 — 표면 정책은 그 표면 밖(quvi 안의 agent)의 호출에 걸리지 않는다.
 *
 * Rule: AR-I13, MSF-ID8
 */
class ToolPolicyGateTest extends BaseIntegrationTest {

    // 실제 tool 이름을 쓰지 않는다 — 정책은 bean 이 잠깐 들고 있어서, 같은 JVM 의 다른 test 가 같은 이름을 부르면 걸린다.
    private static final String TOOL = "ToolPolicyGateTestProbe";

    @Autowired private ToolPolicyService toolPolicyService;
    @Autowired private AuditLogService auditLogService;
    @Autowired private UserRepository userRepository;

    private final AtomicInteger executed = new AtomicInteger();

    // DB 는 rollback 되지만 bean 이 들고 있는 정책은 남는다 — 다음 test 가 보지 않게 걷는다.
    @AfterEach
    void clearPolicy() {
        toolPolicyService.remove(TOOL);
        toolPolicyService.remove(SURFACE + ToolPolicyService.SURFACE_SEPARATOR + TOOL);
    }

    private static final String SURFACE = "quvi-data";

    @Test
    void surfacePolicyGovernsOnlyThatSurface_andToolPolicyIsTheFallback() {
        String person = user("tp-surface");
        toolPolicyService.put(SURFACE + ToolPolicyService.SURFACE_SEPARATOR + TOOL,
                new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(), null));

        // 밖의 agent 가 그 표면에서 부르면 막힌다 — quvi 안의 agent 가 같은 이름을 부르면 그 정책은 걸리지 않는다.
        assertThat(toolPolicyService.forSurface(SURFACE).check(person, TOOL).allowed()).isFalse();
        assertThat(toolPolicyService.check(person, TOOL).allowed()).isTrue();

        // 표면 정책이 없으면 tool 이름의 정책이 표면에도 걸린다.
        toolPolicyService.remove(SURFACE + ToolPolicyService.SURFACE_SEPARATOR + TOOL);
        toolPolicyService.put(TOOL, new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(), null));
        assertThat(toolPolicyService.forSurface(SURFACE).check(person, TOOL).allowed()).isFalse();
    }

    @Test
    void withoutPolicyTheToolRunsAsBefore() {
        String result = dispatcher().executeTool(stateOf(user("tp-customer")), call());

        assertThat(ToolResponse.isError(result)).isFalse();
        assertThat(executed).hasValue(1);
    }

    @Test
    void deniedCallDoesNotRunAndIsAudited() {
        toolPolicyService.put(TOOL, new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(), "Universe Admin 만"));

        // Audit Log 은 test rollback 밖에서 쓰인다 — 다른 test 의 줄과 섞이지 않게 이 test 만의 사람을 쓴다.
        String result = dispatcher().executeTool(stateOf(user("tp-denied")), call());

        assertThat(result).contains(ToolResponse.NOT_PERMITTED).contains("Universe Admin 만");
        assertThat(executed).hasValue(0);
        List<AuditLog> rows = auditLogService.search(
                new AuditLogCondition("tp-denied", null, null, null, null, null, "tool."), 0, 10).rows();
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.getAction()).isEqualTo("tool." + TOOL);
            assertThat(r.isAllowed()).isFalse();
        });
    }

    @Test
    void listedPersonPassesAndUnknownActorIsDenied() {
        toolPolicyService.put(TOOL, new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of("tp-listed"), null));

        dispatcher().executeTool(stateOf(user("tp-listed")), call());
        assertThat(executed).hasValue(1);

        dispatcher().executeTool(stateOf(null), call());
        assertThat(executed).hasValue(1);
    }

    private ToolDispatcher<AgentDomainState> dispatcher() {
        ToolHandler<AgentDomainState> handler = new ToolHandler<>() {
            @Override
            public String execute(AgentDomainState state, String toolName, Map<String, Object> arguments) {
                executed.incrementAndGet();
                return "{}";
            }

            @Override
            public boolean canHandle(String toolName) {
                return TOOL.equals(toolName);
            }
        };
        return new ToolDispatcher<>(List.of(handler), auditLogService, toolPolicyService);
    }

    private String user(String id) {
        userRepository.save(new User(id, "pw", id, false));
        return id;
    }

    private static ToolCall call() {
        ToolCall call = new ToolCall();
        call.setName(TOOL);
        call.setArguments(Map.of());
        return call;
    }

    private static AgentDomainState stateOf(String actingUserId) {
        ToolCallingAgentContext ctx = new ToolCallingAgentContext();
        ctx.setActingUserId(actingUserId);
        return new AgentDomainState() {
            @Override
            public ToolCallingAgentContext agentContext() {
                return ctx;
            }

            @Override
            public Map<String, Object> toPersistedStateMap() {
                return Map.of();
            }
        };
    }
}
