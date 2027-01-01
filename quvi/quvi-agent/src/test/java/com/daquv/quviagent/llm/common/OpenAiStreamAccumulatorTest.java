package com.daquv.quviagent.llm.common;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Purpose: boundary — OpenAI/vLLM SSE delta 누적 contract */
public class OpenAiStreamAccumulatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    public void textDeltasAccumulate() {
        List<StreamChunk> chunks = new ArrayList<>();
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "vllm", chunks::add);

        acc.feed("{\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"\"}}]}");
        acc.feed("{\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}");
        acc.feed("{\"choices\":[{\"delta\":{\"content\":\", world\"}}]}");
        acc.feed("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2,\"total_tokens\":5}}");

        LlmResponse response = acc.finish(true);

        assertThat(response.getContent()).isEqualTo("Hello, world");
        assertThat(response.getFinishReason()).isEqualTo(FinishReason.STOP);
        assertThat(response.getUsage()).isNotNull();
        assertThat(response.getUsage().getInputTokens()).isEqualTo(3);
        assertThat(response.getUsage().getOutputTokens()).isEqualTo(2);

        long textChunks = chunks.stream().filter(c -> c.getType() == StreamChunk.ChunkType.TEXT).count();
        assertThat(textChunks).isEqualTo(2);
        assertThat(chunks.get(chunks.size() - 1).getType()).isEqualTo(StreamChunk.ChunkType.DONE);
    }

    @Test
    public void reasoningContentCapturedSeparately() {
        List<StreamChunk> chunks = new ArrayList<>();
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "vllm", chunks::add);

        acc.feed("{\"choices\":[{\"delta\":{\"reasoning_content\":\"thinking...\"}}]}");
        acc.feed("{\"choices\":[{\"delta\":{\"content\":\"answer\"}}]}");

        LlmResponse response = acc.finish(true);

        assertThat(response.getContent()).isEqualTo("answer");
        assertThat(response.getThinking()).isEqualTo("thinking...");
        assertThat(chunks.stream().anyMatch(c -> c.getType() == StreamChunk.ChunkType.REASONING)).isTrue();
    }

    @Test
    public void toolCallArgumentsConcatenated() {
        List<StreamChunk> chunks = new ArrayList<>();
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "gpt", chunks::add);

        acc.feed("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"function\":{\"name\":\"get_weather\",\"arguments\":\"\"}}]}}]}");
        acc.feed("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"city\\\":\"}}]}}]}");
        acc.feed("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"Seoul\\\"}\"}}]}}]}");
        acc.feed("{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}");

        LlmResponse response = acc.finish(true);

        assertThat(response.hasToolCalls()).isTrue();
        assertThat(response.getToolCalls()).hasSize(1);
        ToolCall call = response.getToolCalls().get(0);
        assertThat(call.getId()).isEqualTo("call_1");
        assertThat(call.getName()).isEqualTo("get_weather");
        assertThat(call.getArguments()).containsEntry("city", "Seoul");

        // 첫 프레임은 arguments="" (비어있음) 이므로 delta emit 되지 않음. 나머지 2 프레임만 emit.
        long toolChunks = chunks.stream()
                .filter(c -> c.getType() == StreamChunk.ChunkType.TOOL_USE_PARTIAL).count();
        assertThat(toolChunks).isEqualTo(2);
    }

    @Test
    public void ignoresMalformedJsonAndContinues() {
        List<StreamChunk> chunks = new ArrayList<>();
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "vllm", chunks::add);

        acc.feed("{broken");
        acc.feed("{\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}");

        LlmResponse response = acc.finish(true);
        assertThat(response.getContent()).isEqualTo("ok");
    }

    @Test
    public void streamCutOffWithoutFinishReasonOrDoneFailsAsRetryableConnectionError() {
        List<StreamChunk> chunks = new ArrayList<>();
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "vllm", chunks::add);

        acc.feed("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"function\":"
                + "{\"name\":\"ExecuteSql\",\"arguments\":\"{\\\"sql\\\": \\\"SELECT\"}}]}}]}");

        Throwable failure = catchThrowable(() -> acc.finish(false));

        assertThat(failure).isInstanceOf(LlmConnectionException.class);
        assertThat(LlmRetryPolicy.keyOf(failure)).isEqualTo("connection");
        assertThat(chunks).noneMatch(c -> c.getType() == StreamChunk.ChunkType.DONE);
    }

    @Test
    public void doneWithoutFinishReasonIsANormalEnd() {
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "openrouter", c -> { });

        acc.feed("{\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}");

        LlmResponse response = acc.finish(true);
        assertThat(response.getContent()).isEqualTo("ok");
    }

    @Test
    public void finishReasonWithoutDoneIsANormalEnd() {
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "vllm", c -> { });

        acc.feed("{\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"length\"}]}");

        assertThat(acc.finish(false).getFinishReason()).isEqualTo(FinishReason.LENGTH);
    }

    @Test
    public void errorFrameWithHttpStatusFailsAsThatStatus() {
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "vllm", c -> { });
        acc.feed("{\"choices\":[{\"delta\":{\"content\":\"part\"}}]}");

        Throwable failure = catchThrowable(() -> acc.feed(
                "{\"error\":{\"message\":\"engine dead\",\"type\":\"InternalServerError\",\"code\":503}}"));

        assertThat(failure).isInstanceOf(LlmHttpException.class).hasMessageContaining("engine dead");
        assertThat(((LlmHttpException) failure).getStatusCode()).isEqualTo(503);
        assertThat(LlmRetryPolicy.keyOf(failure)).isEqualTo("503");
    }

    @Test
    public void errorFrameWithoutHttpStatusFailsWithoutRetry() {
        OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "openrouter", c -> { });

        Throwable failure = catchThrowable(() -> acc.feed("{\"choices\":[{\"delta\":{\"content\":\"\"},"
                + "\"finish_reason\":\"error\"}],\"error\":{\"code\":\"server_error\","
                + "\"message\":\"Provider disconnected\"}}"));

        assertThat(failure).isInstanceOf(LlmException.class).hasMessageContaining("Provider disconnected");
        assertThat(LlmRetryPolicy.keyOf(failure)).isNull();
    }
}
