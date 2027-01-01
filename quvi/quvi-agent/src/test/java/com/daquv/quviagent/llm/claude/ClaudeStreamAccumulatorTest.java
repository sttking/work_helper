package com.daquv.quviagent.llm.claude;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.LlmConnectionException;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.common.LlmRateLimitException;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Purpose: boundary — Claude SSE 스트림 프레임 누적 contract (error 이벤트·끊긴 stream 은 실패로 올라온다) */
public class ClaudeStreamAccumulatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    public void textDeltaEventsAccumulate() {
        List<StreamChunk> chunks = new ArrayList<>();
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, chunks::add);

        acc.feed("message_start",
                "{\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":10,\"output_tokens\":0}}}");
        acc.feed("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hello\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\", world\"}}");
        acc.feed("content_block_stop",
                "{\"type\":\"content_block_stop\",\"index\":0}");
        acc.feed("message_delta",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"input_tokens\":10,\"output_tokens\":5}}");
        acc.feed("message_stop", "{\"type\":\"message_stop\"}");

        LlmResponse response = acc.finish();
        assertThat(response.getContent()).isEqualTo("Hello, world");
        assertThat(response.getUsage()).isNotNull();
        assertThat(response.getUsage().getInputTokens()).isEqualTo(10);
        assertThat(response.getUsage().getOutputTokens()).isEqualTo(5);

        long textChunks = chunks.stream().filter(c -> c.getType() == StreamChunk.ChunkType.TEXT).count();
        assertThat(textChunks).isEqualTo(2);
    }

    @Test
    public void thinkingAndSignatureCaptured() {
        List<StreamChunk> chunks = new ArrayList<>();
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, chunks::add);

        acc.feed("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"pondering\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"sig123\"}}");
        acc.feed("content_block_stop",
                "{\"type\":\"content_block_stop\",\"index\":0}");
        acc.feed("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"text\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"text_delta\",\"text\":\"answer\"}}");
        acc.feed("message_stop", "{\"type\":\"message_stop\"}");

        LlmResponse response = acc.finish();
        assertThat(response.getThinking()).isEqualTo("pondering");
        assertThat(response.getThinkingSignature()).isEqualTo("sig123");
        assertThat(response.getContent()).isEqualTo("answer");
    }

    @Test
    public void aStreamedSignatureWithoutThinkingTextStaysOnTheToolCallTurn() {
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, c -> { });

        acc.feed("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"sig-omitted\"}}");
        acc.feed("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}");
        acc.feed("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"AskData\"}}");
        acc.feed("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":1}");
        acc.feed("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}");
        acc.feed("message_stop", "{\"type\":\"message_stop\"}");

        assertThat(acc.finish().toAssistantMessage().getThinkingSignature()).isEqualTo("sig-omitted");
    }

    @Test
    public void toolUseInputJsonDeltaAssembled() {
        List<StreamChunk> chunks = new ArrayList<>();
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, chunks::add);

        acc.feed("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"lookup\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"q\\\":\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"\\\"seoul\\\"}\"}}");
        acc.feed("message_delta",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}");

        LlmResponse response = acc.finish();
        assertThat(response.hasToolCalls()).isTrue();
        ToolCall tc = response.getToolCalls().get(0);
        assertThat(tc.getId()).isEqualTo("toolu_1");
        assertThat(tc.getName()).isEqualTo("lookup");
        assertThat(tc.getArguments()).containsEntry("q", "seoul");
    }

    @Test
    public void overloadedErrorEventRaisesRetryableHttpFailure() {
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, null);
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"half\"}}");

        assertThatThrownBy(() -> acc.feed("error",
                "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}"))
                .isInstanceOfSatisfying(LlmHttpException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(529);
                    assertThat(LlmRetryPolicy.keyOf(e)).isEqualTo("529");
                })
                .hasMessageContaining("overloaded_error");
    }

    @Test
    public void rateLimitErrorEventKeepsItsType() {
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, null);

        assertThatThrownBy(() -> acc.feed("error",
                "{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"slow down\"}}"))
                .isInstanceOf(LlmRateLimitException.class);
    }

    @Test
    public void refusalAndFullContextWindowStopReasonsReadAsContentFilterAndLength() {
        assertThat(streamedFinishOf("refusal")).isEqualTo(FinishReason.CONTENT_FILTER);
        assertThat(streamedFinishOf("model_context_window_exceeded")).isEqualTo(FinishReason.LENGTH);
    }

    private FinishReason streamedFinishOf(String stopReason) {
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, null);
        acc.feed("content_block_start",
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\"}}");
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"답\"}}");
        acc.feed("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"" + stopReason + "\"}}");
        acc.feed("message_stop", "{\"type\":\"message_stop\"}");
        LlmResponse response = acc.finish();
        assertThat(response.getContent()).isEqualTo("답");
        return response.getFinishReason();
    }

    @Test
    public void overflowErrorEventRaisesContextOverflow() {
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, null);

        assertThatThrownBy(() -> acc.feed("error",
                "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                        + "\"message\":\"prompt is too long: 250000 tokens > 200000 maximum\"}}"))
                .isInstanceOf(ContextOverflowException.class);
    }

    @Test
    public void streamEndedWithoutMessageStopFailsAsRetryableConnectionError() {
        ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, null);
        acc.feed("content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"cut off\"}}");

        Throwable failure = catchThrowable(acc::finish);

        assertThat(failure).isInstanceOf(LlmConnectionException.class);
        assertThat(LlmRetryPolicy.keyOf(failure)).isEqualTo("connection");
    }
}
