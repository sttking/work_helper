package com.daquv.quvi.entity;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agent.NodeOrder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — NodeType ↔ AgentType 매트릭스의 단일 진실은 NodeType 의
 * {@code allowedModes} enum 이다. 모든 NodeType 은 최소 하나의 AgentType 에 속하고,
 * 표시 순서는 그 소속 node 와 정확히 같은 집합을 싣는다. UTILITY 에는 agent 가 된 node(tool 루프·custom context)가 없다.
 *
 * Rule: NR-A2, PL-I1, PL-I2, PL-I2b
 */
class NodeTypeMatrixTest {

    @Test
    void everyNodeTypeBelongsToAtLeastOneAgentType() {
        List<NodeType> orphans = Arrays.stream(NodeType.values())
                .filter(nt -> nt.getAllowedModes().isEmpty())
                .toList();

        assertThat(orphans)
                .as("빈 allowedModes 는 무의미하다. 어느 AgentType 에도 속하지 않는 NodeType 은 "
                        + "어떤 실행기도 조립하지 않는다:\n" + orphans)
                .isEmpty();
    }

    @Test
    void noUtilityNodeIsAnAgent() {
        List<NodeType> agents = Arrays.stream(NodeType.values())
                .filter(nt -> nt.allowedIn(AgentType.UTILITY))
                .filter(nt -> nt.isToolCalling() || CustomContextNodes.consumes(nt))
                .toList();

        assertThat(agents)
                .as("tool 루프를 돌거나 custom context 를 받는 node 는 agent 다 — 정립된 agent 에 넣거나 자기 type 을 세운다:\n"
                        + agents)
                .isEmpty();
    }

    @Test
    void tuiNodeOrderCoversEveryNodeOfItsAgentType() throws ReflectiveOperationException {
        Map<AgentType, List<NodeType>> nodeOrder = readNodeOrder();

        List<String> violations = new ArrayList<>();
        nodeOrder.forEach((pt, ordered) -> {
            for (NodeType nt : NodeType.values()) {
                if (nt.allowedIn(pt) && !ordered.contains(nt)) {
                    violations.add(pt + " 의 " + nt + " 가 NODE_ORDER 에 없다");
                }
            }
            for (NodeType listed : ordered) {
                if (!listed.allowedIn(pt)) {
                    violations.add(pt + " 의 NODE_ORDER 에 소속 아닌 " + listed + " 가 있다");
                }
            }
        });

        assertThat(violations)
                .as("PipelineNodeOrder.NODE_ORDER 는 실행 순서의 표시 미러다. node 가 빠지면 "
                        + "화면에서 조용히 뒤로 밀려 운영자가 순서를 오해한다:\n"
                        + String.join("\n", violations))
                .isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static Map<AgentType, List<NodeType>> readNodeOrder()
            throws ReflectiveOperationException {
        Field f = NodeOrder.class.getDeclaredField("NODE_ORDER");
        f.setAccessible(true);
        return (Map<AgentType, List<NodeType>>) f.get(null);
    }
}
