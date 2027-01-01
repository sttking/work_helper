package com.daquv.quviagent.store;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.gpt.ResponsesOutputItems;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.types.Content;

/**
 * 모델 메시지의 {@code rawProviderContent} 의 저장 모양 — provider 가 다음 요청에 되돌려 받는 원본(gpt output item·gemini
 * content). 빠지면 그 메시지가 보낸 것과 달라져 그 자리부터 prompt cache 가 떨어지고 모델은 그 추론을 다시 한다. gemini 원본은
 * 경로(HTTP·SDK)와 무관하게 REST 모양 Map 으로 꺼낸다. {@code kind} 를 모르는 저장분은 원본 없이 읽는다. quvi-data 의
 * {@code StoredMessages.ProviderContent} 와 같다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ProviderContent(String kind, String model, List<Map<String, Object>> items, Map<String, Object> content) {

    static final String GPT_RESPONSES = "gpt.responses";
    static final String GEMINI_CONTENT = "gemini.content";
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    @SuppressWarnings("unchecked")
    static ProviderContent of(Object raw) {
        if (raw instanceof ResponsesOutputItems gpt) {
            return new ProviderContent(GPT_RESPONSES, gpt.model(), gpt.items(), null);
        }
        if (raw instanceof Map<?, ?> gemini) {
            return new ProviderContent(GEMINI_CONTENT, null, null, (Map<String, Object>) gemini);
        }
        if (raw instanceof Content gemini) {
            try {
                return new ProviderContent(GEMINI_CONTENT, null, null, MAPPER.readValue(gemini.toJson(), MAP));
            } catch (IOException e) {
                return null;
            }
        }
        return null;
    }

    Object restore() {
        if (GPT_RESPONSES.equals(kind) && items != null) {
            return new ResponsesOutputItems(items, model);
        }
        if (GEMINI_CONTENT.equals(kind) && content != null) {
            return content;
        }
        return null;
    }
}
