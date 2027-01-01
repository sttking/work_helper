package com.daquv.quvi.dto.eval;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.service.agent.NodeEffort;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * run 실행 시점의 조건 — 그 run 이 시작될 때 못 박아 둔 스냅샷에서 복원한다.
 *
 * <p>{@code llmModelName} 은 그 실행의 <b>기준</b> 모델이다. node·개인 조정이 걸린 배포에서는
 * 실효 모델이 이와 다를 수 있다. 스냅샷이 없는 옛 run 은 전 필드가 null 이다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalRunConditionDto {
    private String llmModelName;
    private String llmModelType;
    /** 평가 임계·상한을 한 줄로 옮긴 값. 두 run 의 조건이 같은지 견주는 용도이므로 형식은 계약이 아니다. */
    private String evalSettingsDigest;
    /** 결과 비교 전역값(tolerance·순서 무시·추가 열·allowWiderRange·codeLabelEquivalent) — 케이스가 값을 정하지 않았을 때 그 run 이 쓴 값. */
    private Map<String, Object> compare;
    /** 시간·도구 호출 전역 상한. */
    private Map<String, Object> limits;
    /** 그 run 이 돈 Effort Preset. 단계 없이 돌았거나 기록 전의 run 이면 null. */
    private String effortPreset;
    /** 그 단계로 질문에 답하는 node 마다 건 생각 수준. 단계 없이 돌았거나 기록 전의 run 이면 null. */
    private List<NodeEffort> nodeEfforts;
    /** 실행 방식 — 서버가 돈 run 은 {@code sequential}·{@code continuous}, 밖의 agent 가 돈 Eval Run 은 {@link #MODE_AGENT_DRIVEN}. */
    private String mode;
    /** 밖의 agent 가 돈 run 의 client — 이름·version 은 MCP 의 자기 소개, 모델·effort 는 그 client 가 밝힌 값. 서버가 돈 run 은 null. */
    private Client client;

    public static final String MODE_AGENT_DRIVEN = "agentDriven";

    public boolean agentDriven() {
        return MODE_AGENT_DRIVEN.equals(mode);
    }

    public record Client(String name, String version, String model, String effort) {
    }
}
