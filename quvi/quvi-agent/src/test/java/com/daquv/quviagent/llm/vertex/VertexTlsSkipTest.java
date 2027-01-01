package com.daquv.quviagent.llm.vertex;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * Purpose: invariant — 검증 skip 플래그가 켜져도 managed {@code vertex}(공인 CA 주소)는 검증하고, 내부망
 * {@code vertex-endpoint} 만 플래그를 따라 검증을 건너뛴다.
 *
 * Rule: ET-I3
 */
class VertexTlsSkipTest {

    private static LlmConfig config(String modelType) {
        return LlmConfig.builder().modelType(modelType).build();
    }

    @Test
    void managedVertexVerifiesEvenWhenTheFlagIsOn() {
        assertThat(VertexClient.skipsTlsVerification(config("vertex"), true)).isFalse();
    }

    @Test
    void managedVertexVerifiesWhenTheFlagIsOff() {
        assertThat(VertexClient.skipsTlsVerification(config("vertex"), false)).isFalse();
    }

    @Test
    void vertexEndpointSkipsWhenTheFlagIsOn() {
        assertThat(VertexClient.skipsTlsVerification(config(VertexClient.MODEL_TYPE_ENDPOINT), true)).isTrue();
    }

    @Test
    void vertexEndpointVerifiesWhenTheFlagIsOff() {
        assertThat(VertexClient.skipsTlsVerification(config(VertexClient.MODEL_TYPE_ENDPOINT), false)).isFalse();
    }
}
