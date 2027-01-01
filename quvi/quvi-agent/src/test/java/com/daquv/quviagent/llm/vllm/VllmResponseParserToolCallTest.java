package com.daquv.quviagent.llm.vllm;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — Chat Completions 비stream 응답의 {@code tool_calls} 중 서버마다 다르게 오는 모양.
 * 인자 없는 tool 의 {@code arguments} 가 빈 문자열·null 로 와도 빈 인자로 실행되고, {@code function} 이 빠진
 * 항목은 파서 밖으로 예외를 내지 않고 버려진다. vllm 과 openrouter 가 이 파서를 같이 쓴다.
 */
class VllmResponseParserToolCallTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final VllmResponseParser parser = new VllmResponseParser(objectMapper);

    private List<ToolCall> parse(String toolCallsJson) throws Exception {
        String body = """
                {"choices":[{"finish_reason":"tool_calls","index":0,"message":{"role":"assistant",
                "tool_calls":%s}}]}
                """.formatted(toolCallsJson);
        return parser.parseStructured(objectMapper.readValue(body, VllmResponseDto.class), body).getToolCalls();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"\"", "null", "\"  \""})
    void blankOrNullArgumentsBecomeEmptyArguments(String arguments) throws Exception {
        List<ToolCall> toolCalls = parse("""
                [{"function":{"arguments":%s,"name":"ListTables"},"id":"call-a","type":"function"}]
                """.formatted(arguments));

        assertThat(toolCalls).singleElement().satisfies(tc -> {
            assertThat(tc.getName()).isEqualTo("ListTables");
            assertThat(tc.getArguments()).isEmpty();
        });
    }

    @Test
    void entryWithoutFunctionIsSkipped() throws Exception {
        List<ToolCall> toolCalls = parse("""
                [{"id":"call-a","type":"function"},
                 {"function":{"arguments":"{\\"sql\\":\\"SELECT 1\\"}","name":"ExecuteSql"},"id":"call-b","type":"function"}]
                """);

        assertThat(toolCalls).singleElement().satisfies(tc -> {
            assertThat(tc.getId()).isEqualTo("call-b");
            assertThat(tc.getArguments()).containsEntry("sql", "SELECT 1");
        });
    }
}
