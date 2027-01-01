package com.daquv.quviagent.llm.vllm;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.vertex.VertexClient;
import org.junit.jupiter.api.Test;
import com.daquv.quviagent.llm.common.LlmHttpTransport;

/**
 * Purpose: boundary — vLLM context-window 조회 지원 여부 contract
 * 응답 파싱·항목 선택은 {@code ModelListParser}/{@code ModelInfo} 로 이관돼 그쪽에서 잠근다.
 * 여기서는 VllmClient 를 상속하는 managed 계열(Vertex)이 자동 조회를 상속받지 않는지 검증한다 —
 * override 를 빠뜨리면 목록이 없는 endpoint 를 치고 그 실패가 진단 결과를 오염시킨다.
 *
 * Rule: LLM-I5
 */
public class VllmContextWindowTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    private VllmClient client(String modelName) {
        return new VllmClient(LlmConfig.builder().url("http://vllm:8000").modelName(modelName).modelType("vllm").temperature(0.1).maxTokens(1024).build(), TX);
    }

    @Test
    public void vertexShouldNotInheritVllmFetch() {
        // managed endpoint 에는 /v1/models 가 없음 — empty override 가 상속 누수를 막는다 (네트워크 호출 없이 즉시 empty)
        VertexClient vertex = new VertexClient(LlmConfig.builder()
                .url("https://endpoint.example.com").modelName("m").modelType("vertex").temperature(0.1).maxTokens(1024).build(), TX);
        assertThat(vertex.fetchContextWindow()).isEmpty();
        // supports 플래그도 동일한 상속 함정 — false override 누락 시 UI 가 "auto 동작" 으로 오안내
        assertThat(vertex.supportsContextWindowFetch()).isFalse();
    }

    @Test
    public void vllmShouldSupportContextWindowFetch() {
        assertThat(client("qwen").supportsContextWindowFetch()).isTrue();
    }
}
