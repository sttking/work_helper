package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;

import java.util.List;
import java.util.Map;

/**
 * 사람 없이 도는 turn(Conversation Trigger)이 node 별로 얹는 조정. 이 묶음이 있는 turn 은 실행 계정의 개인 조정을 받지 않는다 —
 * 비어 있어도 같다. 그래서 마지막으로 저장한 운영자가 바뀌어도 배치의 모델이 바뀌지 않는다.
 *
 * <p>함정: 여기 있는 node 만 얹힌다. 그 turn 이 도구로 부르는 데이터 질의(AskData)의 NL2SQL node 는 이 묶음의 대상이 아니라
 * Agent 의 값을 그대로 따른다.
 */
public record TurnNodeOverrides(Map<NodeType, NodeOverride> byNode) {

    public static final TurnNodeOverrides NONE = new TurnNodeOverrides(Map.of());

    public TurnNodeOverrides {
        byNode = byNode == null ? Map.of() : Map.copyOf(byNode);
    }

    public AgentStepConfig applyTo(AgentStepConfig step) {
        NodeOverride mine = byNode.get(step.getNodeType());
        if (mine == null) return step;
        return step.toBuilder().nodeOverride(mine.onTopOf(step.getNodeOverride())).build();
    }

    public List<AgentStepConfig> applyTo(List<AgentStepConfig> steps) {
        if (steps == null || byNode.isEmpty()) return steps;
        return steps.stream().map(this::applyTo).toList();
    }
}
