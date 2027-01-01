package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.BranchWriteTools;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SettingBundle;

/**
 * Purpose: invariant — a Context-bundle screen tool takes its screen's setting areas by an area argument: a call with
 * area goes to the setting area and never to the tool's own work, a call without area is the tool's own work, and an
 * area call is not held back for a Branch before dispatch (the area decides whether it writes on the Branch). The tools
 * that take areas are exactly the screen tools of the hosted pairs. An edit tool loaded only for its areas, for a person
 * whose roles put its Suggest pair in its place, never does its own write: a call without area goes to the Suggest pair,
 * or is refused where no Suggest pair stands.
 *
 * Rule: UX-C3
 */
class SettingAreaMountTest {

    @Test
    void aCallWithAreaGoesToTheAreaAndOneWithoutToTheTool() throws Exception {
        SettingAreaMount mount = new SettingAreaMount(answering("host"), answering("area"));
        AgentState state = new AgentState();

        assertThat(mount.execute(state, "EditContext", new HashMap<>(Map.of("area", "agentNodes")))).isEqualTo("area");
        assertThat(mount.execute(state, "EditContext", new HashMap<>(Map.of("type", "prompt")))).isEqualTo("host");
        assertThat(mount.execute(state, "EditContext", new HashMap<>(Map.of("area", " ")))).isEqualTo("host");
    }

    @Test
    void anEditToolLoadedOnlyForItsAreasLeavesItsOwnWorkToTheSuggestPair() throws Exception {
        AgentState state = new AgentState();
        // Suggestion service 가 없는 Suggest 짝 — 그 거절 문구가 나오면 호출이 쓰기가 아니라 Suggest 짝에 닿은 것이다.
        SuggestEditHandler suggest = new SuggestEditHandler(null, null, List.of("SuggestEditTable"));
        SettingAreaMount mount = new SettingAreaMount(SettingAreaMount.suggesting(answering("host"), suggest),
                answering("area"));

        assertThat(mount.execute(state, "EditTable", new HashMap<>(Map.of("area", "driftWatch")))).isEqualTo("area");
        assertThat(mount.execute(state, "EditTable", new HashMap<>(Map.of("tableName", "orders"))))
                .contains("Suggestions are not available here.");

        SettingAreaMount noPair = new SettingAreaMount(SettingAreaMount.suggesting(answering("host"), null),
                answering("area"));
        assertThat(ToolResponse.errorCode(noPair.execute(state, "EditTable",
                new HashMap<>(Map.of("tableName", "orders"))))).isEqualTo(ToolResponse.NOT_AUTHORIZED);
    }

    @Test
    void anAreaCallIsNotHeldForABranchBeforeDispatch() {
        assertThat(BranchWriteTools.needsBranchBeforeDispatch("EditTable", Map.of("tableName", "orders"))).isTrue();
        assertThat(BranchWriteTools.needsBranchBeforeDispatch("EditTable", Map.of("area", "driftWatch"))).isFalse();
        assertThat(BranchWriteTools.writes("EditTable", Map.of("area", "driftWatch"))).isFalse();
    }

    @Test
    void theAreaHostsAreTheHostedPairs() {
        Set<ToolName> hosted = new HashSet<>();
        for (SettingBundle b : SettingBundle.values()) {
            if (b.hosted()) {
                hosted.add(b.read());
                hosted.add(b.edit());
            }
        }
        assertThat(BranchWriteTools.AREA_HOSTS).containsExactlyInAnyOrderElementsOf(hosted);
    }

    private static ToolHandler<ToolState> answering(String answer) {
        return new ToolHandler<>() {
            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                return answer;
            }

            @Override
            public boolean canHandle(String toolName) {
                return true;
            }
        };
    }
}
