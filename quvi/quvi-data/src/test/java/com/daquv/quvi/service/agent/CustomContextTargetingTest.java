package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — node 목록이 "이 node 를 겨눈 custom memory/skill" 로 세는 것은 그 항목이 실제로 실리는 node 와
 * 같다. 고른 node 중 주입 자리가 있는 node 에만 실리므로, 자리 없는 node 를 겨눈 것으로 세면 고칠 것 없는 node 에
 * "자리 없음" 경고가 선다. node 를 하나도 고르지 않은 항목은 어디도 겨누지 않는다. 걷은 답 작성 node 를 고른 저장분은
 * ORCHESTRATOR 로 읽혀 그 node 를 겨눈다.
 *
 * Rule: ACC-I21
 */
class CustomContextTargetingTest {

    @Test
    void anItemPickingEveryNode_targetsExactlyTheConsumingNodesOfItsAgents() {
        for (AgentType pt : AgentType.values()) {
            CustomContextScope scope = new CustomContextScope(Set.of(pt), EnumSet.allOf(NodeType.class));
            for (NodeType node : NodeType.values()) {
                assertThat(NodeContextViewService.targets(node, scope))
                        .as("%s / %s", pt, node)
                        .isEqualTo(CustomContextNodes.consumes(node) && CustomContextNodes.agentsReadBy(node).contains(pt));
            }
        }
    }

    @Test
    void anItemWithNoNodes_targetsNothing() {
        CustomContextScope scope = CustomContextScope.of(Set.of(AgentType.NL2SQL));

        for (NodeType node : NodeType.values()) {
            assertThat(NodeContextViewService.targets(node, scope)).as("%s", node).isFalse();
        }
    }

    @Test
    void aChosenNodeTargetsOnlyThatNode() {
        CustomContextScope scope = new CustomContextScope(Set.of(AgentType.NL2SQL),
                EnumSet.of(NodeType.SQL_AGENT));

        assertThat(NodeContextViewService.targets(NodeType.SQL_AGENT, scope)).isTrue();
        assertThat(NodeContextViewService.targets(NodeType.SCHEMA_LINKING, scope)).isFalse();
    }

    @Test
    void anItemPickingTheAnswerWriter_alsoTargetsTheOrchestrator() {
        CustomContextScope scope = new CustomContextScope(Set.of(AgentType.NL2SQL),
                CustomContextNodes.parse("RESPONDENT"));

        assertThat(NodeContextViewService.targets(NodeType.ORCHESTRATOR, scope)).isTrue();
        assertThat(NodeContextViewService.targets(NodeType.SQL_AGENT, scope)).isFalse();
    }
}
