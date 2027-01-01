package com.daquv.quviagent.llm;

import com.daquv.quviagent.llm.claude.ClaudeClient;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.vllm.VllmClient;

/**
 * 모델이 생각 수준(effort)을 읽는가 — 요청 조립이 그 모델에 수준을 싣는지로 정한다. 싣지 않는다고 아는 모델만 false 이고,
 * 나머지는 true 다: 실어 보내는 provider 의 모델이 실제로 따르는지는 호출 전에 알 수 없다.
 */
public final class EffortReach {

    private EffortReach() {
    }

    public static boolean readsEffort(LlmConfig llmConfig) {
        if (llmConfig == null || llmConfig.getModelType() == null) {
            return true;
        }
        String type = llmConfig.getModelType();
        if ("claude".equalsIgnoreCase(type)) {
            return ClaudeClient.readsEffort(llmConfig.getModelName());
        }
        if ("vllm".equalsIgnoreCase(type)) {
            return VllmClient.readsEffort(llmConfig);
        }
        return true;
    }
}
