package com.daquv.quviagent.llm.gemini;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.GeminiResponseDto;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Purpose: refactor-safety — Gemini 비stream 응답 JSON → 답 text·종료 사유. */
class GeminiResponseParserTest {

    private static final String MULTI_PART_ANSWER = """
            {"candidates":[{"content":{"role":"model","parts":[
            {"text":"생각","thought":true},
            {"text":"첫째 줄\\n"},
            {"text":"둘째 줄"}
            ]},"finishReason":"STOP"}]}
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GeminiResponseParser parser = new GeminiResponseParser(objectMapper);

    @Test
    void structuredAnswerJoinsEveryNonThoughtTextPart() throws Exception {
        LlmResponse response = parser.parseStructuredHttp(dto(MULTI_PART_ANSWER), MULTI_PART_ANSWER);

        assertThat(response.getContent()).isEqualTo("첫째 줄\n둘째 줄");
        assertThat(response.getThinking()).isEqualTo("생각");
    }

    @Test
    void structuredToolCallWithNonObjectArgsIsKeptWithParseErrorMarker() throws Exception {
        String body = """
                {"candidates":[{"content":{"role":"model","parts":[
                {"functionCall":{"name":"ExecuteSql","args":"SELECT 1"}},
                {"functionCall":null},
                {"functionCall":{"id":"fc-b","name":"ExecuteSql","args":{"sql":"SELECT 2"}}}
                ]},"finishReason":"STOP"}]}
                """;

        LlmResponse response = parser.parseStructuredHttp(dto(body), body);

        assertThat(response.getToolCalls()).extracting(ToolCall::getId).containsExactly("ExecuteSql", "fc-b");
        assertThat(response.getToolCalls().get(0).getArguments())
                .containsKey(ToolCall.PARSE_ERROR_KEY)
                .containsEntry(ToolCall.RAW_ARGS_KEY, "SELECT 1");
        assertThat(response.getToolCalls().get(1).getArguments()).containsEntry("sql", "SELECT 2");
    }

    @Test
    void brokenToolCallEndingIsNotReportedAsToolCalls() throws Exception {
        for (String raw : new String[] {"MALFORMED_FUNCTION_CALL", "UNEXPECTED_TOOL_CALL", "TOO_MANY_TOOL_CALLS",
                "MISSING_THOUGHT_SIGNATURE", "MALFORMED_RESPONSE"}) {
            assertThat(finishOf(raw)).as(raw).isEqualTo(FinishReason.OTHER);
        }
    }

    @Test
    void contentBlockEndingsMapToContentFilter() throws Exception {
        for (String raw : new String[] {"LANGUAGE", "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT", "IMAGE_RECITATION"}) {
            assertThat(finishOf(raw)).as(raw).isEqualTo(FinishReason.CONTENT_FILTER);
        }
    }

    private FinishReason finishOf(String raw) throws Exception {
        String body = """
                {"candidates":[{"content":{"role":"model","parts":[{"text":"x"}]},"finishReason":"%s"}]}
                """.formatted(raw);
        return parser.parseStructuredHttp(dto(body), body).getFinishReason();
    }

    private GeminiResponseDto dto(String body) throws Exception {
        return objectMapper.readValue(body, GeminiResponseDto.class);
    }
}
