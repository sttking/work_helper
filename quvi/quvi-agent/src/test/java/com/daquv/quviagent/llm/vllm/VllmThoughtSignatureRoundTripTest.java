package com.daquv.quviagent.llm.vllm;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;

/**
 * Purpose: boundary — Vertex openapi endpoint 의 Gemini 3 비stream tool loop.
 * 비stream 응답의 {@code tool_calls[].extra_content}(thought signature)가 다음 요청의 같은 tool call 에
 * 그대로 실려 나간다 — 빠지면 Vertex 가 둘째 step 을 400 으로 거부한다. vertex 는 vllm 의 parser·builder 를 쓴다.
 *
 * Rule: LLM-C3
 */
class VllmThoughtSignatureRoundTripTest {

    private static final String SIGNATURE = "CiQBjz1rX2sig";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final VllmResponseParser parser = new VllmResponseParser(objectMapper);
    private final VllmRequestBuilder builder = new VllmRequestBuilder(objectMapper);

    private LlmConfig config() {
        return LlmConfig.builder().url("").modelName("google/gemini-3-flash-preview")
                .modelType("vertex").temperature(0.1).maxTokens(1024).build();
    }

    @Test
    void nonStreamToolCallSignatureIsSentBackOnNextStep() throws Exception {
        String body = """
                {"choices":[{"finish_reason":"tool_calls","index":0,"message":{"role":"assistant",
                "tool_calls":[{"extra_content":{"google":{"thought_signature":"%s"}},
                "function":{"arguments":"{\\"sql\\":\\"SELECT 1\\"}","name":"ExecuteSql"},
                "id":"call-a","type":"function"}]}}]}
                """.formatted(SIGNATURE);

        LlmResponse response = parser.parseStructured(objectMapper.readValue(body, VllmResponseDto.class), body);
        Map<String, Object> request = builder.buildStructuredRequest(config(), LlmRequest.builder()
                .messages(List.of(response.toAssistantMessage()))
                .build());

        List<Map<String, Object>> toolCalls = listAt(listAt(request, "messages").get(0), "tool_calls");
        assertThat(toolCalls.get(0).get("extra_content"))
                .isEqualTo(Map.of("google", Map.of("thought_signature", SIGNATURE)));
    }

    @Test
    void signatureSurvivesUnparseableArguments() throws Exception {
        String body = """
                {"choices":[{"finish_reason":"tool_calls","index":0,"message":{"role":"assistant",
                "tool_calls":[{"extra_content":{"google":{"thought_signature":"%s"}},
                "function":{"arguments":"{not json","name":"ExecuteSql"},
                "id":"call-a","type":"function"}]}}]}
                """.formatted(SIGNATURE);

        ToolCall parsed = parser.parseStructured(objectMapper.readValue(body, VllmResponseDto.class), body)
                .getToolCalls().get(0);

        assertThat(parsed.getArguments()).containsKey(ToolCall.PARSE_ERROR_KEY);
        assertThat(parsed.getExtraContent()).containsKey("google");
    }
}
