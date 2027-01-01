package com.daquv.quviagent.llm.vllm;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.listAt;

/**
 * Purpose: incident — 2026-07-29 게이트웨이 경유 Gemini 3 의 thought_signature 유실로 2번째 턴 400
 *
 * <p>OpenAI 포맷 게이트웨이(LLMOps)가 Gemini 를 중계할 때 signature 를
 * {@code tool_calls[].extra_content.google.thought_signature} 로 내려주는데, 그때 게이트웨이를 받던 경로가
 * 이를 버려서 다음 턴 요청이 Vertex AI 에서 INVALID_ARGUMENT 로 거부됐다. Chat Completions 게이트웨이는 지금
 * {@code modelType=vllm} 으로 붙는다.
 *
 * Rule: LLM-A7, LLM-C3
 */
public class GatewayThoughtSignatureRoundTripTest {

    private static final String SIGNATURE = "AY89a19LXWAlQRoOdcP99BOdz3pY1uMHz281YN4R4peU5UCgwyUSppsTpm89WekqUdQ=";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final VllmResponseParser parser = new VllmResponseParser(objectMapper);
    private final VllmRequestBuilder builder = new VllmRequestBuilder(objectMapper);

    private LlmConfig config() {
        return LlmConfig.builder().url("https://qap.daquv.com/v1").modelName("google/gemini-3-flash-preview")
                .modelType("vllm").temperature(0.1).maxTokens(1024).build();
    }

    @Test
    void parsesExtraContentFromToolCallAndEchoesItBackOnNextTurn() throws Exception {
        // Given: 게이트웨이 응답 (2026-07-29 실제 바디 축약)
        String body = """
                {"choices":[{"finish_reason":"tool_calls","index":0,"message":{"role":"assistant",
                "tool_calls":[{"extra_content":{"google":{"thought_signature":"%s"}},
                "function":{"arguments":"{\\"sql\\":\\"SELECT 1\\"}","name":"ExecuteSql"},
                "id":"3esgawnw","type":"function"}]}}]}
                """.formatted(SIGNATURE);

        // When
        LlmResponse response = parser.parseStructured(
                objectMapper.readValue(body, VllmResponseDto.class), body);

        // Then: signature 가 ToolCall 에 보존된다
        ToolCall parsed = response.getToolCalls().get(0);
        assertThat(parsed.getExtraContent())
                .extracting(m -> ((Map<?, ?>) m.get("google")).get("thought_signature"))
                .isEqualTo(SIGNATURE);

        // When: 그 tool call 을 히스토리에 실어 다음 턴 요청을 조립하면
        Map<String, Object> request = builder.buildStructuredRequest(config(), LlmRequest.builder()
                .messages(List.of(LlmMessage.builder()
                        .role("assistant").toolCalls(List.of(parsed)).build()))
                .build());

        // Then: extra_content 가 그대로 실려 나간다
        List<Map<String, Object>> messages = listAt(request, "messages");
        List<Map<String, Object>> toolCalls = listAt(messages.get(0), "tool_calls");
        assertThat(toolCalls.get(0).get("extra_content")).isEqualTo(parsed.getExtraContent());
    }

    @Test
    void omitsExtraContentKeyEntirelyWhenResponseHadNone() throws Exception {
        // Given: extra_content 없는 tool call (OpenAI 본가·vLLM 등)
        ToolCall plain = ToolCall.builder().id("call_1").name("ExecuteSql")
                .arguments(Map.of("sql", "SELECT 1")).build();

        // When
        Map<String, Object> request = builder.buildStructuredRequest(config(), LlmRequest.builder()
                .messages(List.of(LlmMessage.builder()
                        .role("assistant").toolCalls(List.of(plain)).build()))
                .build());

        // Then: 키 자체가 없어야 한다 — null 을 실어 보내면 OpenAI 가 요청을 거부한다
        List<Map<String, Object>> messages = listAt(request, "messages");
        List<Map<String, Object>> toolCalls = listAt(messages.get(0), "tool_calls");
        assertThat(toolCalls.get(0)).doesNotContainKey("extra_content");
    }
}
