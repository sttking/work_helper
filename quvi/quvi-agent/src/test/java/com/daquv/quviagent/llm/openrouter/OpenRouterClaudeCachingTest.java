package com.daquv.quviagent.llm.openrouter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.CarriedPrefix;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: boundary — openrouter 로 Anthropic 모델을 부르는 요청은 claude 와 같은 캐시 표시를 싣는다: system 끝의 breakpoint,
 * 다음 요청이 대화 끝까지 품는 요청의 자동 breakpoint, 앞 turn 교환까지만 품는 요청의 마지막 assistant 메시지 breakpoint.
 * 다른 계열 모델의 body 는 그대로다.
 *
 * Rule: LLM-I16
 */
class OpenRouterClaudeCachingTest {

    private final OpenRouterRequestBuilder builder = new OpenRouterRequestBuilder(new ObjectMapper());

    private static LlmConfig config(String model) {
        return LlmConfig.builder().url("https://openrouter.ai/api/v1/chat/completions").modelName(model)
                .modelType("openrouter").temperature(0.1).maxTokens(1024).build();
    }

    private static LlmRequest withTools() {
        LlmRequest r = LlmRequest.of("규칙", "질문");
        r.setTools(List.of(ToolDefinition.builder().name("AskData").description("d")
                .parameters(Map.of("type", "object")).build()));
        return r;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> messagesOf(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("messages");
    }

    private static Map<String, Object> systemOf(Map<String, Object> body) {
        return messagesOf(body).get(0);
    }

    @Test
    void anAnthropicModelGetsTheSystemBreakpoint_andTheAutomaticOneOnToolLoops() throws Exception {
        Map<String, Object> loop = builder.buildStructuredRequest(config("anthropic/claude-sonnet-5-5"), withTools());
        Map<String, Object> oneShot = builder.buildStructuredRequest(config("anthropic/claude-sonnet-5-5"),
                LlmRequest.of("규칙", "질문"));

        assertThat(systemOf(loop).get("content")).isEqualTo(List.of(Map.of("type", "text", "text", "규칙",
                "cache_control", Map.of("type", "ephemeral"))));
        assertThat(loop).containsEntry("cache_control", Map.of("type", "ephemeral"));
        assertThat(oneShot).doesNotContainKey("cache_control");
        assertThat(systemOf(oneShot).get("content")).isInstanceOf(List.class);
    }

    @Test
    void aOneShotCallCarriedWholeGetsTheAutomaticBreakpoint_oneCarryingTheEarlierTurnsMarksTheLastAssistant()
            throws Exception {
        LlmRequest whole = LlmRequest.of("규칙", "질문");
        whole.setCarriedPrefix(CarriedPrefix.WHOLE);
        LlmRequest earlier = LlmRequest.builder().systemPrompt("규칙").messages(List.of(
                LlmMessage.user("앞 질문"), LlmMessage.assistant("앞 라벨"), LlmMessage.user("이번 질문")))
                .carriedPrefix(CarriedPrefix.EARLIER_TURNS).build();

        Map<String, Object> wholeBody = builder.buildStructuredRequest(config("anthropic/claude-sonnet-5-5"), whole);
        Map<String, Object> earlierBody = builder.buildStructuredRequest(config("anthropic/claude-sonnet-5-5"), earlier);

        assertThat(wholeBody).containsEntry("cache_control", Map.of("type", "ephemeral"));
        assertThat(earlierBody).doesNotContainKey("cache_control");
        List<Map<String, Object>> messages = messagesOf(earlierBody);
        assertThat(messages.get(2).get("content")).isEqualTo(List.of(Map.of("type", "text", "text", "앞 라벨",
                "cache_control", Map.of("type", "ephemeral"))));
        assertThat(messages.get(3).get("content")).isEqualTo("이번 질문");
    }

    @Test
    void anotherFamilysBodyIsLeftAsItWas() throws Exception {
        Map<String, Object> body = builder.buildStructuredRequest(config("google/gemini-3-pro"), withTools());

        assertThat(systemOf(body).get("content")).isEqualTo("규칙");
        assertThat(body).doesNotContainKey("cache_control");
    }
}
