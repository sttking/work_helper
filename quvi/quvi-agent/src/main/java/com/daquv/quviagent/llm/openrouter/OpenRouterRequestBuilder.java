package com.daquv.quviagent.llm.openrouter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.CarriedPrefix;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.common.OpenAiChatRequestBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;

class OpenRouterRequestBuilder {

    private static final OpenAiChatRequestBuilder.Flavor FLAVOR = new OpenAiChatRequestBuilder.Flavor(
            "openrouter", "max_tokens", true);

    private final ObjectMapper objectMapper;

    OpenRouterRequestBuilder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    Map<String, Object> buildStructuredRequest(LlmConfig llmConfig, LlmRequest request) throws Exception {
        return buildStructuredRequest(llmConfig, request, false);
    }

    Map<String, Object> buildStructuredRequest(LlmConfig llmConfig, LlmRequest request, boolean stream) throws Exception {
        Map<String, Object> body = OpenAiChatRequestBuilder.build(objectMapper, llmConfig, request, stream, FLAVOR);
        if (isAnthropic(llmConfig.getModelName())) {
            askForCaching(body, request.effectiveCarriedPrefix());
        }
        return body;
    }

    // claude 와 같은 자리(LLM-I16) — Anthropic 은 요청해야만 캐시하고, OpenRouter 는 그 표시를 Anthropic 꼴로 넘긴다. 다른
    // 계열 모델에는 싣지 않는다: 그쪽은 provider 가 알아서 캐시하고, 받지 않는 칸을 싣지 않는다.
    @SuppressWarnings("unchecked")
    private static void askForCaching(Map<String, Object> body, CarriedPrefix carried) {
        List<Map<String, Object>> messages = (List<Map<String, Object>>) body.get("messages");
        for (Map<String, Object> msg : messages) {
            if ("system".equals(msg.get("role")) && msg.get("content") instanceof String text) {
                msg.put("content", List.of(markedText(text)));
                break;
            }
        }
        switch (carried) {
            case WHOLE -> body.put("cache_control", ephemeral());
            case EARLIER_TURNS -> markLastAssistant(messages);
            case NONE -> { }
        }
    }

    // 도구 호출만 담아 글이 없는 assistant 메시지에는 달 자리가 없다 — 그러면 달지 않는다.
    private static void markLastAssistant(List<Map<String, Object>> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            Map<String, Object> msg = messages.get(i);
            if ("assistant".equals(msg.get("role"))) {
                if (msg.get("content") instanceof String text && !text.isBlank()) {
                    msg.put("content", List.of(markedText(text)));
                }
                return;
            }
        }
    }

    private static Map<String, Object> markedText(String text) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("type", "text");
        block.put("text", text);
        block.put("cache_control", ephemeral());
        return block;
    }

    private static Map<String, Object> ephemeral() {
        Map<String, Object> cacheControl = new LinkedHashMap<>();
        cacheControl.put("type", "ephemeral");
        return cacheControl;
    }

    // anthropic/claude-sonnet-5-5, ~anthropic/claude-sonnet-latest
    static boolean isAnthropic(String modelName) {
        if (modelName == null) {
            return false;
        }
        String m = modelName.toLowerCase(Locale.ROOT);
        return m.startsWith("anthropic/") || m.startsWith("~anthropic/");
    }
}
