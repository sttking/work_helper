package com.daquv.quviagent.llm.gemini;

import java.util.HashMap;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.EffortLevel;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.google.genai.types.ThinkingConfig;

@Slf4j
class GeminiThinkingConfig {

    /**
     * Build SDK ThinkingConfig for Vertex AI SDK calls.
     */
    static ThinkingConfig buildSdkThinkingConfig(LlmConfig llmConfig) {
        ThinkingConfig.Builder builder = ThinkingConfig.builder();

        EffortLevel effort = EffortLevel.fromString(llmConfig.getEffortLevel());
        String thinkingLevel = effort != null ? effort.toGeminiThinkingLevel() : null;
        if (thinkingLevel != null) {
            builder.includeThoughts(true);
            builder.thinkingLevel(thinkingLevel);
            log.debug("Thinking level set: {}", thinkingLevel);
        } else if (llmConfig.getThinkingBudget() != 0 && !takesBudget(llmConfig)) {
            builder.includeThoughts(true);
            log.debug("Thinking budget is not available; thinking on at the model's own level");
        } else if (llmConfig.getThinkingBudget() > 0) {
            builder.includeThoughts(true);
            builder.thinkingBudget(llmConfig.getThinkingBudget());
            log.debug("Thinking budget set: {}", llmConfig.getThinkingBudget());
        } else if (llmConfig.getThinkingBudget() == 0) {
            String lowest = GeminiThinkingOff.levelFor(llmConfig);
            if (lowest != null) {
                builder.thinkingLevel(lowest);
                log.debug("Thinking off is not available; lowest level set: {}", lowest);
            } else {
                builder.thinkingBudget(0);
                log.debug("Thinking budget: 0 (disabled)");
            }
        } else {
            builder.includeThoughts(true);
            builder.thinkingBudget(-1);
            log.debug("Thinking budget: -1 (dynamic allocation)");
        }

        return builder.build();
    }

    /**
     * Build HTTP thinkingConfig map for API_KEY calls.
     */
    static void applyHttpThinkingConfig(LlmConfig llmConfig, Map<String, Object> generationConfig) {
        EffortLevel effort = EffortLevel.fromString(llmConfig.getEffortLevel());
        String thinkingLevel = effort != null ? effort.toGeminiThinkingLevel() : null;
        if (thinkingLevel != null) {
            Map<String, Object> thinkingConfig = new HashMap<>();
            thinkingConfig.put("includeThoughts", true);
            thinkingConfig.put("thinkingLevel", thinkingLevel);
            generationConfig.put("thinkingConfig", thinkingConfig);
            log.debug("Thinking level set: {}", thinkingLevel);
        } else if (llmConfig.getThinkingBudget() != 0 && !takesBudget(llmConfig)) {
            Map<String, Object> thinkingConfig = new HashMap<>();
            thinkingConfig.put("includeThoughts", true);
            generationConfig.put("thinkingConfig", thinkingConfig);
            log.debug("Thinking budget is not available; thinking on at the model's own level");
        } else if (llmConfig.getThinkingBudget() > 0) {
            Map<String, Object> thinkingConfig = new HashMap<>();
            thinkingConfig.put("includeThoughts", true);
            thinkingConfig.put("thinkingBudget", llmConfig.getThinkingBudget());
            generationConfig.put("thinkingConfig", thinkingConfig);
            log.debug("Thinking budget set: {}", llmConfig.getThinkingBudget());
        } else if (llmConfig.getThinkingBudget() == 0) {
            Map<String, Object> thinkingConfig = new HashMap<>();
            String lowest = GeminiThinkingOff.levelFor(llmConfig);
            if (lowest != null) {
                thinkingConfig.put("thinkingLevel", lowest);
                log.debug("Thinking off is not available; lowest level set: {}", lowest);
            } else {
                thinkingConfig.put("thinkingBudget", 0);
                log.debug("Thinking budget: 0 (disabled)");
            }
            generationConfig.put("thinkingConfig", thinkingConfig);
        } else {
            Map<String, Object> thinkingConfig = new HashMap<>();
            thinkingConfig.put("includeThoughts", true);
            thinkingConfig.put("thinkingBudget", -1);
            generationConfig.put("thinkingConfig", thinkingConfig);
            log.debug("Thinking budget: -1 (dynamic allocation)");
        }
    }

    // gemini 4 이상은 thinkingBudget 을 받지 않는다(Vertex 문서상 400). 예산을 단계로 옮기지 않는 이유: 숫자와 단계 사이에
    // 정해진 대응이 없어, 예산 없이 켜 두면 모델이 자기 수준으로 생각하는 쪽(vllm 의 "on, no level" 과 같은 뜻)을 택했다.
    private static boolean takesBudget(LlmConfig llmConfig) {
        Integer generation = GeminiThinkingOff.generation(llmConfig.getModelName());
        return generation == null || generation < 4;
    }
}
