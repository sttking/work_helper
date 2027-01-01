package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — a tool an operator hides on the data surface is refused there for everyone, a person listed by
 * name included, while the same name inside quvi-data's own agent keeps running; showing it again brings back the conditions
 * it had. Only a tool quvi offers on an MCP surface can be hidden — the data surface's candidates, and on the operator
 * surface the tools the agent's Node can carry; a tool only another node carries is neither listed nor hideable there.
 * A path that uses the same capability without going through the surface (a report's write) is judged by who may call,
 * as if the tool were shown again — hiding binds the surface only.
 *
 * Rule: MSF-ID13
 */
class McpSurfaceHiddenToolTest extends BaseIntegrationTest {

    // 게이트 판정은 probe 이름으로 본다 — 정책은 bean 이 잠깐 들고 있어서 실제 tool 이름을 걸면 같은 JVM 의 다른 test 에 샌다.
    private static final String PROBE = "McpSurfaceHiddenToolTestProbe";
    private static final String SURFACE = "quvi-data";
    private static final String SURFACE_PROBE = SURFACE + ToolPolicyService.SURFACE_SEPARATOR + PROBE;
    private static final String CANDIDATE = SURFACE + ToolPolicyService.SURFACE_SEPARATOR + "RetrieveCodeMapping";
    private static final String BOT_TOOL = "quvi" + ToolPolicyService.SURFACE_SEPARATOR + "ListContexts";
    private static final String ORCHESTRATOR_ONLY = "quvi" + ToolPolicyService.SURFACE_SEPARATOR + "OpenInCanvas";

    @Autowired private ToolPolicyService toolPolicyService;
    @Autowired private McpGatewayService gatewayService;
    @Autowired private UserRepository userRepository;
    @Autowired private ObjectMapper objectMapper;

    @AfterEach
    void clearPolicy() {
        toolPolicyService.remove(PROBE);
        toolPolicyService.remove(SURFACE_PROBE);
        toolPolicyService.remove(CANDIDATE);
        toolPolicyService.remove(BOT_TOOL);
    }

    @Test
    void hiddenToolIsRefusedOnTheSurfaceForEveryone_butNotInsideQuvi() {
        String listed = user("hid-listed");
        toolPolicyService.put(SURFACE_PROBE,
                new ToolPolicyService.Policy(List.of(), List.of(), List.of(listed), null, true));

        ToolCallGate surface = toolPolicyService.forSurface(SURFACE);
        assertThat(surface.check(listed, PROBE).allowed()).isFalse();
        assertThat(surface.check(user("hid-other"), PROBE).allowed()).isFalse();
        assertThat(surface.check(null, PROBE).allowed()).isFalse();
        // quvi 안의 agent 는 이름의 정책을 보고, 표면 정책은 걸리지 않는다.
        assertThat(toolPolicyService.check(listed, PROBE).allowed()).isTrue();
    }

    @Test
    void hidingOnTheSurfaceDoesNotCloseTheSameCapabilityOffTheSurface() {
        String listed = user("hid-off-listed");
        toolPolicyService.put(SURFACE_PROBE,
                new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(listed), null, true));

        ToolCallGate callers = toolPolicyService.forSurfaceCallers(SURFACE);
        assertThat(toolPolicyService.forSurface(SURFACE).check(listed, PROBE).allowed()).isFalse();
        // 숨긴 동안에도 걸려 있던 조건은 그대로 잰다 — 이름이 오른 사람만.
        assertThat(callers.check(listed, PROBE).allowed()).isTrue();
        assertThat(callers.check(user("hid-off-other"), PROBE).allowed()).isFalse();
    }

    @Test
    void offTheSurfaceAHideOnlyPolicyFallsBackToTheToolNamePolicy() {
        String admin = user("hid-off-admin");
        toolPolicyService.put(PROBE,
                new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(admin), null));
        toolPolicyService.put(SURFACE_PROBE, new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, true));

        // 숨기느라 생긴 조건 없는 정책은 다시 내면 걷힌다 — 그때 걸릴 tool 이름의 정책으로 잰다.
        ToolCallGate callers = toolPolicyService.forSurfaceCallers(SURFACE);
        assertThat(callers.check(admin, PROBE).allowed()).isTrue();
        assertThat(callers.check(user("hid-off-nobody"), PROBE).allowed()).isFalse();

        // 숨기기 전에도 있던 조건 없는 정책은 남는다 — "누구나" 다.
        toolPolicyService.put(SURFACE_PROBE,
                new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, true, true));
        assertThat(toolPolicyService.forSurfaceCallers(SURFACE).check(user("hid-off-anyone"), PROBE).allowed())
                .isTrue();
    }

    @Test
    void hiddenRefusalUsesTheDenyMessageWhenOneIsSet() {
        toolPolicyService.put(SURFACE_PROBE,
                new ToolPolicyService.Policy(List.of(), List.of(), List.of(), "Use AskData instead.", true));

        assertThat(toolPolicyService.forSurface(SURFACE).check(user("hid-msg"), PROBE).message())
                .isEqualTo("Use AskData instead.");
    }

    @Test
    void showingAgainBringsBackTheConditionsItHad() {
        String admin = user("hid-admin");
        toolPolicyService.put(SURFACE_PROBE,
                new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(admin), null, true));
        toolPolicyService.put(SURFACE_PROBE,
                new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(admin), null, false));

        ToolCallGate surface = toolPolicyService.forSurface(SURFACE);
        assertThat(surface.check(admin, PROBE).allowed()).isTrue();
        assertThat(surface.check(user("hid-nobody"), PROBE).allowed()).isFalse();
    }

    @Test
    void whetherThePolicyPredatesTheHideIsKeptOnlyWhileHidden() {
        toolPolicyService.put(SURFACE_PROBE,
                new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, true, true));
        assertThat(toolPolicyService.read().policyOf(SURFACE_PROBE).keepOnShow()).isTrue();

        toolPolicyService.put(SURFACE_PROBE,
                new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, false, true));
        assertThat(toolPolicyService.read().policyOf(SURFACE_PROBE).keepOnShow()).isFalse();
        // 조건 없는 표면 정책은 "누구나" 다 — tool 이름의 정책이 막아도 표면에서는 열린다.
        toolPolicyService.put(PROBE, new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(), null));
        assertThat(toolPolicyService.forSurface(SURFACE).check(user("hid-anyone"), PROBE).allowed()).isTrue();
    }

    @Test
    void onlyToolsQuviOffersOnASurfaceCanBeHidden() {
        ToolPolicyService.Policy hidden = new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, true);

        // 표면이 없는 이름 정책, 그 표면이 내지 않는 tool — 숨길 수 없다.
        assertThatThrownBy(() -> gatewayService.put("RetrieveCodeMapping", hidden)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> gatewayService.put(SURFACE + ":ListContexts", hidden)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> gatewayService.put(SURFACE + ":SuggestAddExpression", hidden))
                .isInstanceOf(BusinessException.class);
        // Orchestrator 만 싣는 도구는 운영자 표면이 내지 않는다 — 줄도 서지 않는다.
        assertThatThrownBy(() -> gatewayService.put(ORCHESTRATOR_ONLY, hidden)).isInstanceOf(BusinessException.class);
        assertThat(gatewayService.toolPolicies().tools()).noneMatch(t -> t.name().equalsIgnoreCase(ORCHESTRATOR_ONLY));

        // 운영자 표면은 operator tools 를 모두 내고, 내지 않을 것은 여기서 숨긴다
        assertThat(gatewayService.put(BOT_TOOL, hidden).tools().stream()
                .filter(t -> t.name().equalsIgnoreCase(BOT_TOOL)).findFirst().orElseThrow().exposable()).isTrue();

        McpGatewayService.ToolPolicies saved = gatewayService.put(CANDIDATE, hidden);
        McpGatewayService.ToolRow row = saved.tools().stream()
                .filter(t -> t.name().equalsIgnoreCase(CANDIDATE)).findFirst().orElseThrow();
        assertThat(row.exposable()).isTrue();
        assertThat(row.policy().hidden()).isTrue();
    }

    @Test
    void policyStoredBeforeTheFlagExistedReadsAsShown() throws Exception {
        ToolPolicyService.Policy old = objectMapper.readValue(
                "{\"roles\":[\"SYSTEM_ADMIN\"],\"universeIds\":[],\"users\":[],\"denyMessage\":null}",
                ToolPolicyService.Policy.class);
        ToolPolicyService.Policy now = objectMapper.readValue(
                "{\"roles\":[],\"universeIds\":[],\"users\":[],\"denyMessage\":null,\"hidden\":true}",
                ToolPolicyService.Policy.class);

        assertThat(old.hidden()).isFalse();
        assertThat(now.hidden()).isTrue();
        // 이 칸이 생기기 전에 숨긴 정책은 숨기느라 생긴 것으로 읽는다 — 다시 낼 때 종전처럼 걷힌다.
        assertThat(now.keepOnShow()).isFalse();
    }

    private String user(String id) {
        userRepository.save(new User(id, "pw", id, false));
        return id;
    }
}
