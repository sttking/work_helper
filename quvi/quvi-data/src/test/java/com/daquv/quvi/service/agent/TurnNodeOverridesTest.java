package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 사람 없이 도는 turn 의 node 조정은 항목 단위로 Agent 의 값 위에 얹힌다.
 *
 * <p>잠그는 주장: 준 항목은 Agent 의 값을 이기고 비운 항목은 Agent 의 값이 그대로 올라온다(LLM 항목과 실행 제어값 모두).
 * 목록에 없는 node 는 그대로이고, 얹은 뒤에도 원래 단계 목록(main 은 캐시된 사본이다)은 바뀌지 않는다.
 */
class TurnNodeOverridesTest {

    private static NodeOverride agentValue() {
        NodeOverride o = new NodeOverride();
        o.setModelName("pipeline-model");
        o.setEffort("high");
        o.setMaxIterations(30);
        o.setConcurrentToolExecution(true);
        return o;
    }

    private static AgentStepConfig step(NodeType type, NodeOverride override) {
        return AgentStepConfig.builder().nodeType(type).nodeAlias(type.name()).nodeOverride(override).build();
    }

    @Test
    void itemsTheTriggerGivesWinAndTheRestFallThroughToTheAgent() {
        NodeOverride trigger = new NodeOverride();
        trigger.setEffort("low");
        trigger.setMaxIterations(5);
        AgentStepConfig merged = new TurnNodeOverrides(Map.of(NodeType.ORCHESTRATOR, trigger))
                .applyTo(step(NodeType.ORCHESTRATOR, agentValue()));

        assertThat(merged.getNodeOverride().getEffort()).isEqualTo("low");
        assertThat(merged.getNodeOverride().getMaxIterations()).isEqualTo(5);
        assertThat(merged.getNodeOverride().getModelName()).isEqualTo("pipeline-model");
        assertThat(merged.getNodeOverride().getConcurrentToolExecution()).isTrue();
    }

    @Test
    void aNodeWithNoAgentOverrideTakesTheTriggersAsItIs() {
        NodeOverride trigger = new NodeOverride();
        trigger.setTemperature(0.0);
        AgentStepConfig merged = new TurnNodeOverrides(Map.of(NodeType.QUVI_BOT, trigger))
                .applyTo(step(NodeType.QUVI_BOT, null));

        assertThat(merged.getNodeOverride().getTemperature()).isEqualTo(0.0);
        assertThat(merged.getNodeOverride().getEffort()).isNull();
    }

    @Test
    void aNodeNotListedIsUntouchedAndTheOriginalListIsNotChanged() {
        NodeOverride trigger = new NodeOverride();
        trigger.setEffort("none");
        NodeOverride sql = agentValue();
        List<AgentStepConfig> original = List.of(step(NodeType.SQL_AGENT, sql), step(NodeType.QUVI_BOT, agentValue()));

        List<AgentStepConfig> merged = new TurnNodeOverrides(Map.of(NodeType.QUVI_BOT, trigger)).applyTo(original);

        assertThat(merged.get(0)).isSameAs(original.get(0));
        assertThat(merged.get(1).getNodeOverride().getEffort()).isEqualTo("none");
        assertThat(original.get(1).getNodeOverride().getEffort()).isEqualTo("high");
    }
}
