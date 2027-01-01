package com.daquv.quvi.service.agent;

import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Effort Preset — 고정 네 단계(none·low·medium·high) 중 그 질문이 도는 단계와, 그 단계가 node 마다 거는 생각 수준.
 * 단계는 요청이 고른 것, 없으면 version 의 기본값이다. version 이 끄면 어느 것도 걸리지 않는다.
 */
public final class EffortPresets {

    private EffortPresets() {
    }

    /** 요청이 실어 온 이름 — 비었으면 null, 모르는 이름이면 거절. 그대로 두면 그 질문은 단계 없이 돌고 부른 쪽은 걸린 줄 안다. */
    public static String requireKnown(String requested) {
        String name = normalized(requested);
        if (requested != null && !requested.isBlank() && name == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "effortPreset must be one of " + String.join(", ", NodeOverrideChoices.EFFORT_PRESETS) + ": " + requested);
        }
        return name;
    }

    /** 계정 기본값 없이 — {@link #resolve(Setting, String, String)} 의 셋째 자리가 빈 것. */
    public static String resolve(Setting setting, String requested) {
        return resolve(setting, requested, null);
    }

    /**
     * 그 질문이 도는 Effort Preset. 꺼져 있으면 null, 켜져 있으면 요청의 것 → 계정 기본값 → version 기본값 순이고, 모두 없으면
     * null 이다.
     *
     * @param setting 그 질문이 도는 version 의 값을 실은 설정
     * @param accountDefault 묻는 사람의 계정 기본값. 사람이 묻지 않은 turn(Eval Run·Trigger·확인 실행)은 null 을 넘긴다
     */
    public static String resolve(Setting setting, String requested, String accountDefault) {
        if (setting == null || !Boolean.TRUE.equals(setting.getEffortPresetEnabled())) return null;
        String picked = normalized(requested);
        if (picked != null) return picked;
        String mine = normalized(accountDefault);
        return mine != null ? mine : normalized(setting.getEffortPresetDefault());
    }

    /** 이 node 가 그 Effort Preset 에서 쓰는 생각 수준. node 가 그 단계를 정하지 않았으면 null — node 의 effort 를 따른다. */
    public static String effortOf(NodeOverride override, String preset) {
        if (override == null || preset == null || override.getPresetEfforts() == null) return null;
        return override.getPresetEfforts().get(preset);
    }

    /** node 마다 그 Effort Preset 의 생각 수준을 node 의 effort 자리에 얹는다. 그 단계를 정하지 않은 node 는 그대로다. */
    public static List<AgentStepConfig> applyTo(List<AgentStepConfig> steps, String preset) {
        if (steps == null || preset == null) return steps;
        return steps.stream().map(step -> {
            String effort = effortOf(step.getNodeOverride(), preset);
            if (effort == null) return step;
            NodeOverride mine = new NodeOverride();
            mine.setEffort(effort);
            return step.toBuilder().nodeOverride(mine.onTopOf(step.getNodeOverride())).build();
        }).toList();
    }

    /** {@code steps} 에서 그 node 가 그 Effort Preset 에 쓰는 생각 수준 — node 가 없거나 정하지 않았으면 null. */
    public static String effortOf(List<AgentStepConfig> steps, NodeType nodeType, String preset) {
        if (steps == null || preset == null) return null;
        return steps.stream().filter(s -> s.getNodeType() == nodeType).findFirst()
                .map(s -> effortOf(s.getNodeOverride(), preset)).orElse(null);
    }

    /** {@code steps} 의 node 가운데 하나라도 생각 수준을 정한 Effort Preset — 네 단계의 차례로. 비면 어느 단계를 골라도 아무 node 도 바뀌지 않는다. */
    public static List<String> definedBy(List<AgentStepConfig> steps) {
        if (steps == null) return List.of();
        return NodeOverrideChoices.EFFORT_PRESETS.stream()
                .filter(preset -> steps.stream().anyMatch(s -> effortOf(s.getNodeOverride(), preset) != null))
                .toList();
    }

    /**
     * 질문에 답하는 node(NL2SQL·Orchestrator)마다 실제로 건 생각 수준. {@code steps} 는 단계와 turn 의 node 조정을 이미 얹은
     * 것이다. 단계가 없으면 빈 목록이다.
     *
     * @param versionEffort version 의 LLM 설정 effort — node 가 effort 를 정하지 않았을 때 그 node 가 도는 값. 빈 값은 모델 기본값
     */
    public static List<NodeEffort> nodeEfforts(List<AgentStepConfig> steps, String preset, String versionEffort) {
        if (steps == null || preset == null) return List.of();
        String fallback = versionEffort == null || versionEffort.isBlank() ? null : versionEffort;
        return steps.stream()
                .filter(s -> s.getNodeType() != null && (s.getNodeType().allowedIn(AgentType.NL2SQL)
                        || s.getNodeType().allowedIn(AgentType.ORCHESTRATOR)))
                .map(s -> {
                    NodeOverride override = s.getNodeOverride();
                    String own = override == null ? null : override.getEffort();
                    String effort = own != null ? own : fallback;
                    // 사람 없이 도는 turn 의 node 조정이 단계 위에서 이겼으면 단계가 건 것이 아니다.
                    String level = effortOf(override, preset);
                    return new NodeEffort(s.getNodeType().name(), effort, level != null && Objects.equals(level, own));
                })
                .toList();
    }

    private static String normalized(String name) {
        if (name == null || name.isBlank()) return null;
        String lower = name.strip().toLowerCase(Locale.ROOT);
        return NodeOverrideChoices.EFFORT_PRESETS.contains(lower) ? lower : null;
    }
}
