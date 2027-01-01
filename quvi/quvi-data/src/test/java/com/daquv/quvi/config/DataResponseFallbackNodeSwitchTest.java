package com.daquv.quvi.config;

import java.util.List;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.service.agent.AgentStepConfig;
import com.daquv.quvi.service.agent.NodeOverrideChoices;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — MakeDataResponse 가 거듭 실패할 때 모델이 직접 옮긴 숫자로 답하게 두는 선택은 SQL_AGENT node 의 칸이고,
 * node 가 켜지 않으면 꺼져 있다. 그 칸은 SQL_AGENT 의 편집 화면에만 선다.
 *

 */
class DataResponseFallbackNodeSwitchTest {

    private static AgentStepConfig step(NodeType type, Boolean fallback) {
        NodeOverride override = new NodeOverride();
        override.setDataResponseFallback(fallback);
        return AgentStepConfig.builder().nodeType(type).nodeOverride(override).build();
    }

    @Test
    void offUnlessTheNodeTurnsItOn() {
        assertThat(QuviRuntimeConfiguration.builder().build().dataResponseFallback()).isFalse();
        assertThat(QuviRuntimeConfiguration.builder()
                .agentSteps(List.of(step(NodeType.SQL_AGENT, null))).build().dataResponseFallback())
                .isFalse();
        assertThat(QuviRuntimeConfiguration.builder()
                .agentSteps(List.of(step(NodeType.SQL_AGENT, true))).build().dataResponseFallback())
                .isTrue();
    }

    @Test
    void onlyTheQueryAgentNodeIsRead() {
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder()
                .agentSteps(List.of(step(NodeType.ORCHESTRATOR, true))).build();

        assertThat(config.dataResponseFallback()).isFalse();
    }

    @Test
    void theEditorShowsTheSwitchOnTheQueryAgentOnly() {
        assertThat(NodeOverrideChoices.switchDefaults(NodeType.SQL_AGENT))
                .containsEntry("dataResponseFallback", false);
        assertThat(NodeOverrideChoices.switchDefaults(NodeType.QUVI_BOT))
                .doesNotContainKey("dataResponseFallback");
        assertThat(NodeOverrideChoices.switchDefaults(NodeType.ORCHESTRATOR))
                .doesNotContainKey("dataResponseFallback");
    }

    @Test
    void aSavedChoiceCountsAsAnOverride() {
        assertThat(step(NodeType.SQL_AGENT, true).getNodeOverride().hasAnyNodeOverride()).isTrue();
    }
}
