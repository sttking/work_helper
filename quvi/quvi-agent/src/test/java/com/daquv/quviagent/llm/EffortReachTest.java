package com.daquv.quviagent.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.llm.config.LlmConfig;
import org.junit.jupiter.api.Test;

/**
 * invariant: 요청에 생각 수준이 실리지 않는 모델은 생각 수준을 읽지 않는 모델로 판정되고, 실리는 모델은 읽는 모델로 판정된다 —
 * 채팅 칩은 이 판정으로 생각 수준 묶음을 세운다.
 */
class EffortReachTest {

    private static boolean reads(String type, String model) {
        return EffortReach.readsEffort(LlmConfig.builder().modelType(type).url("http://model").modelName(model).build());
    }

    @Test
    void claudeReadsEffortOnlyOnAdaptiveGenerations() {
        assertThat(reads("claude", "claude-opus-4-5")).isFalse();
        assertThat(reads("claude", "claude-sonnet-4-6")).isFalse();
        assertThat(reads("claude", "claude-opus-4-7")).isTrue();
        assertThat(reads("claude", "claude-sonnet-5")).isTrue();
        assertThat(reads("claude", "claude-fable-5-1")).isTrue();
    }

    @Test
    void vllmAlwaysThinkingCheckpointDoesNotReadEffort() {
        assertThat(reads("vllm", "Qwen3-235B-A22B-Thinking-2507")).isFalse();
        assertThat(reads("vllm", "Qwen3.8-32B")).isTrue();
        assertThat(reads("vllm", "gpt-oss-120b")).isTrue();
        assertThat(reads("vllm", "some-unknown-model")).isTrue();
    }

    @Test
    void providersThatAlwaysCarryEffortRead() {
        assertThat(reads("gemini", "gemini-3-flash")).isTrue();
        assertThat(reads("gpt", "gpt-6")).isTrue();
        assertThat(reads("openrouter", "anthropic/claude-opus-4-5")).isTrue();
        assertThat(EffortReach.readsEffort(null)).isTrue();
    }
}
