package com.daquv.quviagent.llm.vllm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * Purpose: invariant — 답변 본문 규칙이 열리는 때를 정하려면 호출의 출력이 추론으로 시작하는지 알아야 한다. 요청을 만드는 모델 계열의
 * 판정에서 읽고, 모르면(수준을 정하지 않았고 모델 기본도 모르면) 모른다고 말한다 — 틀리게 말하면 규칙이 추론 글에 걸리거나 본문이
 * 영영 열리지 않는다.
 *
 * Rule: DR-I11
 */
class VllmReasoningTest {

    private static LlmConfig vllm(String model, String effort, int budget) {
        return LlmConfig.builder().modelType("vllm").modelName(model).effortLevel(effort).thinkingBudget(budget).build();
    }

    @Test
    void aLevelThatTurnsReasoningOnOrOffDecides() {
        assertThat(VllmReasoning.startsInReasoning(vllm("Qwen/Qwen3.8-27B", "high", -1))).contains(true);
        assertThat(VllmReasoning.startsInReasoning(vllm("Qwen/Qwen3.8-27B", "none", -1))).contains(false);
        assertThat(VllmReasoning.startsInReasoning(vllm("Qwen/Qwen3.8-27B", null, 0))).contains(false);
        assertThat(VllmReasoning.startsInReasoning(vllm("Qwen/Qwen3.8-27B", null, 2048))).contains(true);
    }

    @Test
    void aModelThatAlwaysReasonsStartsInReasoningWhateverTheLevel() {
        assertThat(VllmReasoning.startsInReasoning(vllm("openai/gpt-oss-120b", "none", -1))).contains(true);
    }

    @Test
    void noLevelAndNoKnownDefaultIsUnknownNotFalse() {
        assertThat(VllmReasoning.startsInReasoning(vllm("Qwen/Qwen3.8-27B", null, -1))).isEmpty();
        assertThat(VllmReasoning.startsInReasoning(vllm("Qwen/Qwen4-30B", null, -1)))
                .as("a family whose default is on says so").contains(true);
    }

    @Test
    void aProviderThatIsNotVllmIsUnknown() {
        assertThat(VllmReasoning.startsInReasoning(
                LlmConfig.builder().modelType("gpt").modelName("gpt-5").effortLevel("high").build()))
                .isEqualTo(Optional.empty());
        assertThat(VllmReasoning.startsInReasoning(null)).isEmpty();
    }
}
