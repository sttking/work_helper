package com.daquv.quvi.service.agent;

import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.entity.NodeType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Effort Preset 으로 돈 turn 은 단계 이름과 함께 질문에 답하는 node 마다 실제로 건 생각 수준을 남긴다. 그 단계를
 * 정한 node 는 그 단계의 수준, 정하지 않은 node 는 자기 effort(없으면 비어 있다)이고, 단계가
 * 걸리지 않은 것으로 표시된다. 단계를 고르는 자리가 알리는 "정한 단계" 는 어느 node 라도 수준을 정한 단계뿐이다.
 *
 * Rule: PL-I15
 */
class EffortPresetRecordsWhatEachNodeRanOnTest {

    private static AgentStepConfig step(NodeType type, String effort, Map<String, String> presetEfforts) {
        NodeOverride override = new NodeOverride();
        override.setEffort(effort);
        override.setPresetEfforts(presetEfforts);
        return AgentStepConfig.builder().nodeType(type).nodeOverride(override).build();
    }

    private static QuviRuntimeConfiguration turn(List<AgentStepConfig> nl2sql, List<AgentStepConfig> orchestrator,
                                                 String preset) {
        return QuviRuntimeConfiguration.builder()
                .agentSteps(EffortPresets.applyTo(nl2sql, preset))
                .orchestratorAgentSteps(EffortPresets.applyTo(orchestrator, preset))
                .effortPreset(preset)
                .build();
    }

    @Test
    void aTurnOnAPreset_recordsTheLevelEachNodeRanOn() {
        QuviRuntimeConfiguration config = turn(
                List.of(step(NodeType.SQL_AGENT, "low", Map.of("high", "high")),
                        step(NodeType.LABEL, "none", null),
                        step(NodeType.SCHEMA_LINKING, null, null)),
                List.of(step(NodeType.ORCHESTRATOR, null, Map.of("low", "low"))),
                "high");

        assertThat(config.nodeEfforts()).containsExactlyInAnyOrder(
                new NodeEffort("SQL_AGENT", "high", true),
                new NodeEffort("LABEL", "none", false),
                new NodeEffort("SCHEMA_LINKING", null, false),
                new NodeEffort("ORCHESTRATOR", null, false));
    }

    @Test
    void aPresetNoNodeDefines_recordsEveryNodeOnItsOwnEffort() {
        QuviRuntimeConfiguration config = turn(
                List.of(step(NodeType.SQL_AGENT, "low", null)),
                List.of(step(NodeType.ORCHESTRATOR, null, null)),
                "medium");

        assertThat(config.nodeEfforts()).containsExactlyInAnyOrder(
                new NodeEffort("SQL_AGENT", "low", false),
                new NodeEffort("ORCHESTRATOR", null, false));
    }

    @Test
    void anUnattendedTurnsOverride_overThePreset_isNotThePresetsLevel() {
        List<AgentStepConfig> steps = EffortPresets.applyTo(
                List.of(step(NodeType.ORCHESTRATOR, null, Map.of("high", "high"))), "high");
        NodeOverride turnOverride = new NodeOverride();
        turnOverride.setEffort("low");
        List<AgentStepConfig> turned =
                new TurnNodeOverrides(Map.of(NodeType.ORCHESTRATOR, turnOverride)).applyTo(steps);

        assertThat(EffortPresets.nodeEfforts(turned, "high", null))
                .containsExactly(new NodeEffort("ORCHESTRATOR", "low", false));
    }

    @Test
    void aTurnOnNoPreset_recordsNothing() {
        QuviRuntimeConfiguration config = turn(
                List.of(step(NodeType.SQL_AGENT, "low", Map.of("high", "high"))), List.of(), null);

        assertThat(config.nodeEfforts()).isEmpty();
    }

    @Test
    void thePresetsDefined_areThoseAnyNodeSetsALevelFor_inTheFourPresetsOrder() {
        List<AgentStepConfig> steps = List.of(
                step(NodeType.SQL_AGENT, "low", Map.of("high", "high", "none", "none")),
                step(NodeType.CONTEXT_COMPACT, null, Map.of("low", "low")),
                step(NodeType.LABEL, "none", null));

        assertThat(EffortPresets.definedBy(steps)).containsExactly("none", "low", "high");
        assertThat(EffortPresets.definedBy(List.of(step(NodeType.SQL_AGENT, "low", null)))).isEmpty();
    }

    @Test
    void theRecordSurvivesItsStoredJson() {
        List<NodeEffort> efforts = List.of(new NodeEffort("SQL_AGENT", "high", true),
                new NodeEffort("LABEL", null, false));

        assertThat(NodeEffort.parse(NodeEffort.toJson(efforts))).isEqualTo(efforts);
        assertThat(NodeEffort.parse(null)).isNull();
    }
}
