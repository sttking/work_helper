package com.daquv.quviagent.llm.gemini;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.LlmConnectionException;
import com.daquv.quviagent.llm.common.LlmRateLimitException;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Purpose: boundary — Gemini SSE 스트림(thinking/tool) 누적 contract */
public class GeminiStreamAccumulatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    public void textPartsAccumulate() {
        List<StreamChunk> chunks = new ArrayList<>();
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, chunks::add);

        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Hello\"}]}}]}");
        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\" world\"}]},\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":5,\"candidatesTokenCount\":2,\"totalTokenCount\":7}}");

        LlmResponse response = acc.finish();
        assertThat(response.getContent()).isEqualTo("Hello world");
        assertThat(response.getUsage()).isNotNull();
        assertThat(response.getUsage().getInputTokens()).isEqualTo(5);
        assertThat(response.getUsage().getOutputTokens()).isEqualTo(2);
    }

    @Test
    public void thoughtPartsGoToReasoning() {
        List<StreamChunk> chunks = new ArrayList<>();
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, chunks::add);

        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"reasoning\",\"thought\":true}]}}]}");
        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"final answer\"}]},\"finishReason\":\"STOP\"}]}");

        LlmResponse response = acc.finish();
        assertThat(response.getThinking()).isEqualTo("reasoning");
        assertThat(response.getContent()).isEqualTo("final answer");
    }

    @Test
    public void functionCallCaptured() {
        List<StreamChunk> chunks = new ArrayList<>();
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, chunks::add);

        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"search\",\"args\":{\"q\":\"hi\"}}}]},\"finishReason\":\"STOP\"}]}");

        LlmResponse response = acc.finish();
        assertThat(response.hasToolCalls()).isTrue();
        assertThat(response.getToolCalls().get(0).getName()).isEqualTo("search");
        assertThat(response.getToolCalls().get(0).getArguments()).containsEntry("q", "hi");
    }

    /**
     * Purpose: incident — 2026-07-07 Vertex thought_signature 400: HTTP 스트림 경로가 functionCall
     * 의 thoughtSignature 를 rawProviderContent Map 에 보존해 다음 turn 요청에 재전송되도록 잠근다.
     * (프록시가 API_KEY 요청을 Vertex 로 변환하면서 thought_signature 엄격 검증이 켜져 노출된 회귀)
     */
    @Test
    @SuppressWarnings("unchecked")
    public void httpWireFunctionCallPreservesThoughtSignatureInMap() {
        List<StreamChunk> chunks = new ArrayList<>();
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(
                objectMapper, chunks::add, GeminiStreamAccumulator.RawContentFormat.HTTP_MAP);

        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"getTestStatus\",\"args\":{\"filter\":\"failed\"}},\"thoughtSignature\":\"c2ln\"}]},\"finishReason\":\"STOP\"}]}");

        LlmResponse response = acc.finish();

        Object raw = response.getRawProviderContent();
        assertThat(raw).isInstanceOf(Map.class);
        Map<String, Object> content = (Map<String, Object>) raw;
        assertThat(content).containsEntry("role", "model");

        List<Map<String, Object>> parts = (List<Map<String, Object>>) content.get("parts");
        Map<String, Object> fcPart = parts.stream()
                .filter(p -> p.containsKey("functionCall"))
                .findFirst().orElseThrow();
        // 핵심 회귀 잠금: functionCall 파트에 thoughtSignature 가 base64 문자열로 보존되어야 한다
        assertThat(fcPart).containsEntry("thoughtSignature", "c2ln");
        Map<String, Object> fc = (Map<String, Object>) fcPart.get("functionCall");
        assertThat(fc).containsEntry("name", "getTestStatus");
    }

    /** SDK 경로는 기존대로 SDK Content 를 보존한다 (HTTP_MAP 전환이 SDK 경로를 건드리지 않음). */
    @Test
    public void sdkWireFunctionCallPreservesSdkContent() {
        List<StreamChunk> chunks = new ArrayList<>();
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(
                objectMapper, chunks::add, GeminiStreamAccumulator.RawContentFormat.SDK_CONTENT);

        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"search\",\"args\":{\"q\":\"hi\"}},\"thoughtSignature\":\"c2ln\"}]},\"finishReason\":\"STOP\"}]}");

        LlmResponse response = acc.finish();
        assertThat(response.getRawProviderContent()).isInstanceOf(com.google.genai.types.Content.class);
    }

    /** 빈 STOP 으로 돌려주면 호출 측이 "할 말 없음" 으로 보고 넘어가 429·quota 원인이 사라진다. */
    @Test
    public void errorFrameThrowsByStatus() {
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, c -> { });
        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Hel\"}]}}]}");

        assertThatThrownBy(() -> acc.feedHttpFrame(
                "{\"error\":{\"code\":429,\"message\":\"Resource exhausted\",\"status\":\"RESOURCE_EXHAUSTED\"}}"))
                .isInstanceOf(LlmRateLimitException.class)
                .hasMessageContaining("Resource exhausted");
    }

    @Test
    public void streamEndingWithoutFinishReasonFailsAsRetryableConnectionError() {
        List<StreamChunk> chunks = new ArrayList<>();
        GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, chunks::add);
        acc.feedHttpFrame("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"truncated\"}]}}]}");

        Throwable failure = catchThrowable(acc::finish);

        assertThat(failure).isInstanceOf(LlmConnectionException.class).hasMessageContaining("finishReason");
        assertThat(LlmRetryPolicy.keyOf(failure)).isEqualTo("connection");
        assertThat(chunks).noneMatch(c -> c.getType() == StreamChunk.ChunkType.DONE);
    }
}
