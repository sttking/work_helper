package com.daquv.quviagent.llm.gpt;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — OpenAI Responses API response 객체 → {@link LlmResponse}
 *
 * Rule: LLM-C6, LLM-I8
 */
class GptResponseParserTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GptResponseParser parser = new GptResponseParser(objectMapper);

    private LlmResponse parse(String body) throws Exception {
        return parser.parse(objectMapper.readTree(body), body);
    }

    @Test
    void textWithReasoningSummaryAndUsage() throws Exception {
        LlmResponse response = parse("""
                {"status":"completed","output":[
                  {"type":"reasoning","id":"rs_1","summary":[
                    {"type":"summary_text","text":"first"},{"type":"summary_text","text":"second"}]},
                  {"type":"message","role":"assistant","content":[{"type":"output_text","text":"Paris."}]}],
                 "usage":{"input_tokens":100,"output_tokens":20,"total_tokens":120,
                   "input_tokens_details":{"cached_tokens":64,"cache_write_tokens":0},
                   "output_tokens_details":{"reasoning_tokens":12}}}
                """);

        assertThat(response.getContent()).isEqualTo("Paris.");
        assertThat(response.getFinishReason()).isEqualTo(FinishReason.STOP);
        assertThat(response.getThinking()).isEqualTo("first\n\nsecond");
        assertThat(response.getUsage().getInputTokens()).isEqualTo(100);
        assertThat(response.getUsage().getOutputTokens()).isEqualTo(20);
        assertThat(response.getUsage().getTotalTokens()).isEqualTo(120);
        assertThat(response.getUsage().getCachedInputTokens()).isEqualTo(64);
        assertThat(response.getUsage().getCacheWriteTokens()).isNull();
        assertThat(response.getUsage().getReasoningTokens()).isEqualTo(12);
        assertThat(response.getRawProviderContent()).isInstanceOf(ResponsesOutputItems.class);
    }

    @Test
    void functionCallsBecomeToolCallsKeyedByCallId() throws Exception {
        LlmResponse response = parse("""
                {"status":"completed","output":[
                  {"type":"function_call","id":"fc_1","call_id":"call_1","name":"ExecuteSql",
                   "arguments":"{\\"sql\\":\\"SELECT 1\\"}","status":"completed"},
                  {"type":"function_call","id":"fc_2","call_id":"call_2","name":"ExecuteSql",
                   "arguments":"{not json","status":"completed"}]}
                """);

        assertThat(response.getFinishReason()).isEqualTo(FinishReason.TOOL_CALLS);
        assertThat(response.getToolCalls()).extracting(ToolCall::getId).containsExactly("call_1", "call_2");
        assertThat(response.getToolCalls().get(0).getArguments()).containsEntry("sql", "SELECT 1");
        assertThat(response.getToolCalls().get(1).getArguments()).containsKey(ToolCall.PARSE_ERROR_KEY);
    }

    @Test
    void refusalIsTheAnswerNotAnEmptyStop() throws Exception {
        LlmResponse response = parse("""
                {"status":"completed","output":[{"type":"message","role":"assistant",
                  "content":[{"type":"refusal","refusal":"I can't help with that."}]}]}
                """);

        assertThat(response.getContent()).isEqualTo("I can't help with that.");
        assertThat(response.getFinishReason()).isEqualTo(FinishReason.CONTENT_FILTER);
    }

    @Test
    void incompleteMapsItsReason() throws Exception {
        assertThat(parse("""
                {"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[]}
                """).getFinishReason()).isEqualTo(FinishReason.LENGTH);
        assertThat(parse("""
                {"status":"incomplete","incomplete_details":{"reason":"content_filter"},"output":[
                  {"type":"message","role":"assistant","content":[{"type":"output_text","text":"par"}]}]}
                """).getFinishReason()).isEqualTo(FinishReason.CONTENT_FILTER);
    }

    @Test
    void aFunctionCallCutOffByTheLimitIsNotReturnedForExecution() throws Exception {
        LlmResponse response = parse("""
                {"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[
                  {"type":"function_call","call_id":"call_1","name":"ExecuteSql",
                   "arguments":"{\\"sql\\":\\"SEL","status":"incomplete"}]}
                """);

        assertThat(response.hasToolCalls()).isFalse();
        assertThat(response.getFinishReason()).isEqualTo(FinishReason.LENGTH);
    }

    @Test
    void aCompletedCallBesideOneCutOffByTheLimitRunsButKeepsTheLengthEndReason() throws Exception {
        LlmResponse response = parse("""
                {"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[
                  {"type":"function_call","call_id":"call_1","name":"ExecuteSql",
                   "arguments":"{\\"sql\\":\\"SELECT 1\\"}","status":"completed"},
                  {"type":"function_call","call_id":"call_2","name":"ExecuteSql",
                   "arguments":"{\\"sql\\":\\"SEL","status":"incomplete"}]}
                """);

        assertThat(response.getToolCalls()).extracting(ToolCall::getId).containsExactly("call_1");
        assertThat(response.getFinishReason()).isEqualTo(FinishReason.LENGTH);
    }

    @Test
    void failedStatusRaises() {
        assertThatThrownBy(() -> parse("""
                {"status":"failed","error":{"code":"server_error","message":"The model failed."},"output":[]}
                """)).isInstanceOf(LlmException.class).hasMessageContaining("server_error");
    }

    @Test
    void contextOverflowFailureRaisesTheOverflowType() {
        assertThatThrownBy(() -> parse("""
                {"status":"failed","error":{"code":"context_length_exceeded",
                  "message":"Your input exceeds the context window of this model."},"output":[]}
                """)).isInstanceOf(ContextOverflowException.class);
    }
}
