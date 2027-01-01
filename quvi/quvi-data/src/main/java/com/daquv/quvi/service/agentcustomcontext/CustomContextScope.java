package com.daquv.quvi.service.agentcustomcontext;

import java.util.EnumSet;
import java.util.Set;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;

/**
 * custom context 항목이 실리는 자리 — 어느 agent({@code agentTypes})의 어느 node({@code nodes})인가.
 *
 * <p>계약: {@code agentTypes} 와 {@code nodes} 는 등록·수정에서 비어 있지 않다(빈 집합의 거부는 쓰는 쪽 소관).
 * 빈 {@code nodes} 는 어디에도 실리지 않는다 — "node 전부" 가 아니다. 옛 빈 값은 기동 이행이 채운다. 두 값은 저장 자리가 같고(Universe 의 이름 키 또는 개인 행) 늘 함께 읽힌다.
 */
public record CustomContextScope(Set<AgentType> agentTypes, Set<NodeType> nodes) {

    public CustomContextScope {
        if (agentTypes == null || agentTypes.isEmpty()) {
            agentTypes = CustomContextAgentTypes.defaults();
        } else {
            // 받는 node 가 없는 type 은 다른 type 과 함께 읽힐 때 버린다 — 은퇴한 ANALYTICS 가 BOT 과 함께 UTILITY 로도 읽힌다.
            // 그것만 남으면 그대로 둔다: 기본값으로 떨어뜨리면 어디에도 안 실릴 항목이 NL2SQL 에 실린다. 쓰기는 거부한다.
            Set<AgentType> loadable = EnumSet.noneOf(AgentType.class);
            agentTypes.stream().filter(CustomContextAgentTypes::loadable).forEach(loadable::add);
            agentTypes = loadable.isEmpty() ? EnumSet.copyOf(agentTypes) : loadable;
        }
        nodes = nodes == null || nodes.isEmpty() ? CustomContextNodes.none() : EnumSet.copyOf(nodes);
    }

    public static CustomContextScope of(Set<AgentType> agentTypes) {
        return new CustomContextScope(agentTypes, null);
    }

    public static CustomContextScope defaults() {
        return new CustomContextScope(null, null);
    }

    public boolean includes(AgentType agentType) {
        return agentTypes.contains(agentType);
    }

    /**
     * 실제로 실리는 node — 고른 node 중 주입 자리를 선언하고, 그 prompt 가 이 agent 들의 항목을 읽는 것
     * ({@link CustomContextNodes#agentsReadBy}). 자기 agent 밖의 항목을 읽는 node(NL2SQL 항목을 읽는 ORCHESTRATOR)도 든다.
     */
    public Set<NodeType> effectiveNodes() {
        Set<NodeType> out = CustomContextNodes.none();
        for (NodeType node : nodes) {
            if (CustomContextNodes.consumes(node)
                    && CustomContextNodes.agentsReadBy(node).stream().anyMatch(agentTypes::contains)) {
                out.add(node);
            }
        }
        return out;
    }

    /** skill 을 당길 수 있는 node 가 하나라도 있는가 — 없으면 그 skill 은 영영 load 되지 않는다. */
    public boolean canPull() {
        return effectiveNodes().stream().anyMatch(NodeType::isToolCalling);
    }

    /** 같은 node 에 둘 다 실리는 경우가 하나라도 있는가 — memory 는 node 마다 하나라 이것이 경쟁의 정의다. */
    public boolean overlaps(CustomContextScope other) {
        if (other == null) {
            return false;
        }
        // 자기 agent 의 node 만 보면 NL2SQL 항목이 고른 ORCHESTRATOR 를 못 본다 — 실행이 그 자리에서 읽는 agent 로 판정한다.
        // 실행마다 따로 본다: 두 agent 에 있는 node 라도 한 실행에는 그 실행의 agent 항목만 싣는다.
        for (NodeType node : nodes) {
            if (!other.nodes.contains(node) || !CustomContextNodes.consumes(node)) {
                continue;
            }
            for (AgentType run : AgentType.values()) {
                Set<AgentType> readers = CustomContextNodes.agentsReadBy(node, run);
                if (readers.stream().anyMatch(agentTypes::contains)
                        && readers.stream().anyMatch(other.agentTypes::contains)) {
                    return true;
                }
            }
        }
        return false;
    }

    public CustomContextScope withAgentTypes(Set<AgentType> types) {
        return new CustomContextScope(types, nodes);
    }

    public CustomContextScope withNodes(Set<NodeType> newNodes) {
        return new CustomContextScope(agentTypes, newNodes);
    }

    /**
     * {@code nodes} 가 비어 있으면 그 agent 들의 받는 node 전부를 값으로 적어 넣은 것 — 등록·수정은 빈 값을 거부하므로,
     * 이 값이 없던 시절의 저장분(기동 이행·옛 snapshot·export)을 채울 때만 쓴다. 실리는 자리는 그대로다.
     */
    public CustomContextScope filled() {
        return nodes.isEmpty() ? withNodes(CustomContextNodes.consuming(agentTypes)) : this;
    }
}
