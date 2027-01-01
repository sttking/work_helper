package com.daquv.quviagent.llm;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ResponseFormatDto;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/** OpenAI 호환 provider 들의 요청 body 를 같은 입력으로 떠서 비교하기 위한 입력과 정규화. */
public final class OpenAiWireFixture {

    private static final ObjectMapper SORTED = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private OpenAiWireFixture() {
    }

    public static LlmConfig config(String effortLevel) {
        return LlmConfig.builder().url("http://llm/v1/chat/completions").modelName("m").modelType("x")
                .temperature(0.2).maxTokens(1024).effortLevel(effortLevel).build();
    }

    /** system · user · tool_call(extra_content 포함) · tool 결과 · tools · tool_choice · parallel · response_format 전부. */
    public static LlmRequest richRequest() {
        ToolCall call = ToolCall.builder().id("c1").name("ExecuteSql")
                .arguments(Map.of("sql", "SELECT 1"))
                .extraContent(Map.of("google", Map.of("thought_signature", "sig")))
                .build();
        return LlmRequest.builder()
                .systemPrompt("sys")
                .messages(List.of(
                        LlmMessage.user("q"),
                        LlmMessage.assistantWithToolCalls(List.of(call), "thinking out loud"),
                        LlmMessage.toolResult("c1", "rows")))
                .tools(List.of(ToolDefinition.builder().name("ExecuteSql").description("run")
                        .parameters(Map.of("type", "object")).build()))
                .toolChoice(new ToolChoice.Required())
                .parallelToolCalls(false)
                .responseFormat(ResponseFormatDto.builder().name("out").schema(Map.of("type", "object")).build())
                .build();
    }

    public static String canonical(Map<String, Object> body) throws Exception {
        return SORTED.writerWithDefaultPrettyPrinter().writeValueAsString(SORTED.readTree(SORTED.writeValueAsString(body)));
    }

    /** {@code src/test/resources/llm/openai-wire/<name>.json} 을 같은 정규형으로. */
    public static String golden(String name) throws Exception {
        try (var in = OpenAiWireFixture.class.getResourceAsStream("/llm/openai-wire/" + name + ".json")) {
            return SORTED.writerWithDefaultPrettyPrinter().writeValueAsString(SORTED.readTree(in));
        }
    }
}
