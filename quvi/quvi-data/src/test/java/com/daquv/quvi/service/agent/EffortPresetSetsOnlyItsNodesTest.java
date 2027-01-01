package com.daquv.quvi.service.agent;

import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 한 질문의 Effort Preset 은 version 이 켰을 때만 서고, 요청이 고른 것 → 묻는 사람의 계정 기본값 → version 의
 * 기본값 순으로 정해진다. 그
 * Effort Preset 은 그 단계를 정한 node 의 생각 수준만 node 설정 위에 얹는다 — 정하지 않은 node 와 생각 수준 밖의 항목은 node 설정
 * 그대로이고, 사람 없이 도는 turn 의 node 조정은 그 위에서 이긴다. 모르는 단계 이름은 요청에서도 node 설정에서도 받지 않는다.
 *
 * Rule: PL-I15, UNI-C7
 */
class EffortPresetSetsOnlyItsNodesTest {

    private static Setting setting(Boolean enabled, String defaultPreset) {
        return Setting.builder().effortPresetEnabled(enabled).effortPresetDefault(defaultPreset).build();
    }

    @Test
    void offMeansNoPreset_evenWhenTheRequestPicksOne() {
        assertThat(EffortPresets.resolve(setting(null, "high"), "low")).isNull();
        assertThat(EffortPresets.resolve(setting(false, "high"), "low")).isNull();
    }

    @Test
    void onTheRequestWins_elseTheVersionDefault_elseNone() {
        assertThat(EffortPresets.resolve(setting(true, "medium"), "low")).isEqualTo("low");
        assertThat(EffortPresets.resolve(setting(true, "medium"), null)).isEqualTo("medium");
        assertThat(EffortPresets.resolve(setting(true, null), null)).isNull();
    }

    @Test
    void theAccountDefault_comesAfterTheRequest_andBeforeTheVersionDefault() {
        assertThat(EffortPresets.resolve(setting(true, "medium"), "low", "high")).isEqualTo("low");
        assertThat(EffortPresets.resolve(setting(true, "medium"), null, "high")).isEqualTo("high");
        assertThat(EffortPresets.resolve(setting(true, "medium"), null, null)).isEqualTo("medium");
        assertThat(EffortPresets.resolve(setting(false, "medium"), null, "high")).as("version 이 끈 단계").isNull();
        assertThat(EffortPresets.resolve(setting(true, "medium"), null, "max")).as("모르는 계정 기본값").isEqualTo("medium");
    }

    @Test
    void anUnknownRequestedPreset_isRefused() {
        assertThat(EffortPresets.requireKnown(" HIGH ")).isEqualTo("high");
        assertThat(EffortPresets.requireKnown("")).isNull();
        assertThatThrownBy(() -> EffortPresets.requireKnown("max")).isInstanceOf(BusinessException.class);
    }

    @Test
    void aPreset_setsOnlyTheNodesThatDefinedIt_andKeepsTheirOtherItems() {
        NodeOverride agent = new NodeOverride();
        agent.setEffort("low");
        agent.setModelName("node-model");
        agent.setPresetEfforts(Map.of("high", "medium"));
        NodeOverride label = new NodeOverride();
        label.setEffort("none");
        List<AgentStepConfig> steps = List.of(
                AgentStepConfig.builder().nodeType(NodeType.SQL_AGENT).nodeOverride(agent).build(),
                AgentStepConfig.builder().nodeType(NodeType.LABEL).nodeOverride(label).build());

        List<AgentStepConfig> high = EffortPresets.applyTo(steps, "high");

        assertThat(high.get(0).getNodeOverride().getEffort()).isEqualTo("medium");
        assertThat(high.get(0).getNodeOverride().getModelName()).isEqualTo("node-model");
        assertThat(high.get(1).getNodeOverride().getEffort()).as("이 단계를 정하지 않은 node").isEqualTo("none");
        assertThat(EffortPresets.applyTo(steps, "low").get(0).getNodeOverride().getEffort())
                .as("이 node 가 정하지 않은 단계").isEqualTo("low");
        assertThat(EffortPresets.applyTo(steps, null)).isSameAs(steps);
    }

    @Test
    void anUnattendedTurnsNodeOverride_winsOverThePreset() {
        NodeOverride orchestrator = new NodeOverride();
        orchestrator.setPresetEfforts(Map.of("high", "high"));
        NodeOverride turn = new NodeOverride();
        turn.setEffort("low");
        List<AgentStepConfig> steps = EffortPresets.applyTo(List.of(AgentStepConfig.builder()
                .nodeType(NodeType.ORCHESTRATOR).nodeOverride(orchestrator).build()), "high");

        List<AgentStepConfig> turned = new TurnNodeOverrides(Map.of(NodeType.ORCHESTRATOR, turn)).applyTo(steps);

        assertThat(turned.get(0).getNodeOverride().getEffort()).isEqualTo("low");
    }

    @Test
    void aNodesPresetEfforts_acceptOnlyKnownPresetsAndLevels() {
        NodeOverride ok = new NodeOverride();
        ok.setPresetEfforts(Map.of("none", "none", "high", "medium"));
        NodeOverride badPreset = new NodeOverride();
        badPreset.setPresetEfforts(Map.of("max", "high"));
        NodeOverride badLevel = new NodeOverride();
        badLevel.setPresetEfforts(Map.of("high", "max"));

        assertThat(NodeOverrideChoices.presetEffortsRefusal(ok)).isNull();
        assertThat(NodeOverrideChoices.presetEffortsRefusal(badPreset)).contains("max");
        assertThat(NodeOverrideChoices.presetEffortsRefusal(badLevel)).contains("max");
    }

    @Test
    void presetEffortsSurviveTheStoredJsonAndLayering() {
        NodeOverride stored = new NodeOverride();
        stored.setPresetEfforts(Map.of("high", "medium"));

        NodeOverride read = NodeOverrideJson.parse(NodeOverrideJson.serialize(stored));

        assertThat(read.getPresetEfforts()).containsEntry("high", "medium");
        assertThat(new NodeOverride().onTopOf(read).getPresetEfforts()).containsEntry("high", "medium");
        assertThat(read.hasAnyNodeOverride()).isTrue();
    }
}
