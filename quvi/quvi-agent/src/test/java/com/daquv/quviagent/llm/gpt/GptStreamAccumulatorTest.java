package com.daquv.quviagent.llm.gpt;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.LlmConnectionException;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.daquv.quviagent.llm.common.SseEventParser;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Purpose: boundary — OpenAI Responses API SSE stream → {@link StreamChunk} 흐름과 최종 {@link LlmResponse}
 *
 * Rule: LLM-C6, LLM-C7, LLM-I8
 */
class GptStreamAccumulatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<StreamChunk> chunks = new ArrayList<>();

    /** SSE 본문을 줄 단위로 흘려 넣는다 — 실제 경로처럼 {@link SseEventParser} 를 거친다. */
    private LlmResponse stream(String sse) {
        GptStreamAccumulator acc = new GptStreamAccumulator(objectMapper,
                new GptResponseParser(objectMapper), chunks::add);
        SseEventParser parser = new SseEventParser(event -> acc.feed(event.getData()));
        sse.lines().forEach(parser::feedLine);
        parser.finish();
        return acc.finish();
    }

    private String chunkText(StreamChunk.ChunkType type) {
        StringBuilder sb = new StringBuilder();
        chunks.stream().filter(c -> c.getType() == type).forEach(c -> sb.append(c.getContent()));
        return sb.toString();
    }

    @Test
    void textReasoningAndUsage() {
        LlmResponse response = stream("""
                event: response.created
                data: {"type":"response.created","response":{"id":"resp_1","status":"in_progress","output":[]},"sequence_number":0}

                event: response.output_item.added
                data: {"type":"response.output_item.added","output_index":0,"item":{"id":"rs_1","type":"reasoning","summary":[]},"sequence_number":1}

                event: response.reasoning_summary_text.delta
                data: {"type":"response.reasoning_summary_text.delta","item_id":"rs_1","output_index":0,"summary_index":0,"delta":"Thinking","sequence_number":2}

                event: response.reasoning_summary_text.delta
                data: {"type":"response.reasoning_summary_text.delta","item_id":"rs_1","output_index":0,"summary_index":1,"delta":"More","sequence_number":3}

                event: response.output_text.delta
                data: {"type":"response.output_text.delta","item_id":"msg_1","output_index":1,"content_index":0,"delta":"Hello","sequence_number":4}

                event: response.output_text.delta
                data: {"type":"response.output_text.delta","item_id":"msg_1","output_index":1,"content_index":0,"delta":", world","sequence_number":5}

                event: response.completed
                data: {"type":"response.completed","response":{"id":"resp_1","status":"completed","output":[{"id":"rs_1","type":"reasoning","summary":[{"type":"summary_text","text":"Thinking"},{"type":"summary_text","text":"More"}],"encrypted_content":"enc"},{"id":"msg_1","type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":"Hello, world","annotations":[]}]}],"usage":{"input_tokens":10,"output_tokens":5,"total_tokens":15,"input_tokens_details":{"cached_tokens":0},"output_tokens_details":{"reasoning_tokens":3}}},"sequence_number":6}

                """);

        assertThat(response.getContent()).isEqualTo("Hello, world");
        assertThat(response.getThinking()).isEqualTo("Thinking\n\nMore");
        assertThat(response.getFinishReason()).isEqualTo(FinishReason.STOP);
        assertThat(response.getUsage().getInputTokens()).isEqualTo(10);
        assertThat(response.getUsage().getReasoningTokens()).isEqualTo(3);
        assertThat(response.getRawProviderContent()).isInstanceOf(ResponsesOutputItems.class);

        assertThat(chunkText(StreamChunk.ChunkType.TEXT)).isEqualTo("Hello, world");
        assertThat(chunkText(StreamChunk.ChunkType.REASONING)).isEqualTo(response.getThinking());
        assertThat(chunks.get(chunks.size() - 1).getType()).isEqualTo(StreamChunk.ChunkType.DONE);
    }

    @Test
    void functionCallArgumentsStreamAndTheCallComesFromTheFinalItem() {
        LlmResponse response = stream("""
                data: {"type":"response.output_item.added","output_index":0,"item":{"id":"fc_1","type":"function_call","call_id":"call_1","name":"ExecuteSql","arguments":""}}

                data: {"type":"response.function_call_arguments.delta","item_id":"fc_1","output_index":0,"delta":"{\\"sql\\":"}

                data: {"type":"response.function_call_arguments.delta","item_id":"fc_1","output_index":0,"delta":"\\"SELECT 1\\"}"}

                data: {"type":"response.function_call_arguments.done","item_id":"fc_1","output_index":0,"arguments":"{\\"sql\\":\\"SELECT 1\\"}"}

                data: {"type":"response.output_item.done","output_index":0,"item":{"id":"fc_1","type":"function_call","call_id":"call_1","name":"ExecuteSql","arguments":"{\\"sql\\":\\"SELECT 1\\"}","status":"completed"}}

                data: {"type":"response.completed","response":{"status":"completed","output":[]}}

                """);

        assertThat(response.getFinishReason()).isEqualTo(FinishReason.TOOL_CALLS);
        assertThat(response.getToolCalls()).hasSize(1);
        assertThat(response.getToolCalls().get(0).getId()).isEqualTo("call_1");
        assertThat(response.getToolCalls().get(0).getArguments()).containsEntry("sql", "SELECT 1");

        List<StreamChunk> partials = chunks.stream()
                .filter(c -> c.getType() == StreamChunk.ChunkType.TOOL_USE_PARTIAL).toList();
        assertThat(partials).hasSize(2);
        assertThat(partials.get(0).getMeta()).containsEntry("name", "ExecuteSql").containsEntry("id", "call_1");
    }

    @Test
    void incompleteEndsWithItsReason() {
        LlmResponse response = stream("""
                data: {"type":"response.output_text.delta","item_id":"msg_1","output_index":0,"delta":"par"}

                data: {"type":"response.incomplete","response":{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"par"}]}]}}

                """);

        assertThat(response.getFinishReason()).isEqualTo(FinishReason.LENGTH);
        assertThat(response.getContent()).isEqualTo("par");
    }

    @Test
    void failedEventRaisesInsteadOfReturningWhatArrived() {
        assertThatThrownBy(() -> stream("""
                data: {"type":"response.output_text.delta","item_id":"msg_1","output_index":0,"delta":"Hel"}

                data: {"type":"response.failed","response":{"status":"failed","error":{"code":"server_error","message":"The model failed to generate a response."},"output":[]}}

                """)).isInstanceOf(LlmException.class).hasMessageContaining("server_error");
        assertThat(chunks).noneMatch(c -> c.getType() == StreamChunk.ChunkType.DONE);
    }

    @Test
    void errorEventRaisesAndOverflowKeepsItsType() {
        assertThatThrownBy(() -> stream("""
                data: {"type":"error","code":"context_length_exceeded","message":"Your input exceeds the context window of this model.","param":null}

                """)).isInstanceOf(ContextOverflowException.class);
    }

    @Test
    void streamCutBeforeATerminalEventFailsAsRetryableConnectionError() {
        Throwable failure = catchThrowable(() -> stream("""
                data: {"type":"response.output_text.delta","item_id":"msg_1","output_index":0,"delta":"Hel"}

                """));

        assertThat(failure).isInstanceOf(LlmConnectionException.class);
        assertThat(LlmRetryPolicy.keyOf(failure)).isEqualTo("connection");
        assertThat(chunks).noneMatch(c -> c.getType() == StreamChunk.ChunkType.DONE);
    }
}
