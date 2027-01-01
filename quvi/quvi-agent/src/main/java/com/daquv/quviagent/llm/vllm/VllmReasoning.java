package com.daquv.quviagent.llm.vllm;

import java.util.Optional;

import com.daquv.quviagent.llm.config.EffortLevel;
import com.daquv.quviagent.llm.config.LlmConfig;

/** vllm 뒤 모델의 출력이 추론으로 시작하는지 — 요청을 만드는 {@link VllmReasoningFamily} 와 같은 판정에서 읽는다. */
public final class VllmReasoning {

    private VllmReasoning() {}

    /**
     * 이 설정으로 보낸 요청의 출력이 추론 안에서 시작하는가. 모르면 비어 있다 — 수준을 정하지 않았고 모델 기본이 켬인지 아는 계열도
     * 아닌 경우, 그리고 vllm 이 아닌 provider.
     */
    public static Optional<Boolean> startsInReasoning(LlmConfig config) {
        if (config == null || !"vllm".equalsIgnoreCase(config.getModelType())) {
            return Optional.empty();
        }
        EffortLevel effort = EffortLevel.fromString(config.getEffortLevel());
        return VllmReasoningFamily.of(config).startsInReasoning(effort, config.getThinkingBudget());
    }
}
