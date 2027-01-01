package com.daquv.quviagent.llm.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * provider 모델 목록 응답({@code GET …/models}) → {@link ModelInfo} 목록 파서.
 *
 * <p>목록 endpoint 는 사실상 두 형태뿐이라 여기 모아둔다 — OpenAI 계열({@code data[].id}:
 * vllm·gpt·openrouter·claude)과 Google Generative Language({@code models[].name} =
 * {@code "models/{id}"} 접두어)다.
 *
 * <p><b>id 와 함께 입력 토큰 한도도 뽑는다</b> — 같은 응답이 이미 한도를 실어 보내므로
 * (vLLM {@code max_model_len}, OpenRouter {@code context_length}, Gemini {@code inputTokenLimit})
 * ⛔ id 만 챙기고 버리지 말 것: 그러면 context window 조회가 같은 URL 을 또 GET 한다.
 * 한도를 주지 않는 목록(OpenAI·Anthropic)은 {@code contextWindow == null} 이다.
 *
 * <p>문법상 목록이 아닌 응답(파싱 실패·필드 부재)은 예외를 던지지 않고 빈 목록을 반환한다 —
 * "비었음" 의 해석(연결은 됐지만 서빙 모델이 없음)은 호출 측이 한다. 진단 경로(연결 테스트)는
 * 실패를 삼키면 안 되므로 HTTP 예외는 호출 측까지 그대로 올라간다(파싱 단계만 관용).
 */
public final class ModelListParser {

    /** OpenAI 호환 목록에서 입력 토큰 한도가 실려오는 키 — 서버마다 이름이 다르고 겹치지 않는다. */
    private static final String[] OPENAI_STYLE_WINDOW_FIELDS = {"max_model_len", "context_length"};

    private ModelListParser() {}

    /**
     * OpenAI 호환 목록 파싱: {@code {"data":[{"id":"…","max_model_len":32768}, …]}}.
     * vLLM/gpt/openrouter/Anthropic Models API 가 모두 이 모양이다. 한도 키는 서버별로
     * {@code max_model_len}(vLLM) 또는 {@code context_length}(OpenRouter) — 없으면 null.
     */
    public static List<ModelInfo> openAiStyle(ObjectMapper objectMapper, String responseBody) {
        return extract(objectMapper, responseBody, "data", "id", false, OPENAI_STYLE_WINDOW_FIELDS);
    }

    /**
     * Google Generative Language 목록 파싱:
     * {@code {"models":[{"name":"models/gemini-2.5-flash","inputTokenLimit":1048576}, …]}}.
     * {@code name} 의 {@code models/} 접두어를 떼어 설정({@code llm_model_name})과 같은 축으로 맞춘다.
     */
    public static List<ModelInfo> geminiStyle(ObjectMapper objectMapper, String responseBody) {
        return extract(objectMapper, responseBody, "models", "name", true, new String[] {"inputTokenLimit"});
    }

    /** Gemini 를 중계하는 gateway 의 OpenAI 꼴 목록 — {@code data[].id} 에 {@code models/} 접두어가 붙어 오기도 한다. */
    public static List<ModelInfo> geminiGatewayStyle(ObjectMapper objectMapper, String responseBody) {
        return extract(objectMapper, responseBody, "data", "id", true, OPENAI_STYLE_WINDOW_FIELDS);
    }

    /**
     * Google Generative Language {@code models.get} 단건 응답 — 목록에 모델이 없는 gateway 가 단건으로는 알려 주는 경우다.
     * 모델 항목이 아니면 empty.
     */
    public static Optional<ModelInfo> geminiModel(ObjectMapper objectMapper, String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode entry = objectMapper.readTree(responseBody);
            String id = entry.path("name").asText(null);
            if (id == null || id.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(model(entry, id.startsWith("models/") ? id.substring("models/".length()) : id,
                    new String[] {"inputTokenLimit"}));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static List<ModelInfo> extract(ObjectMapper objectMapper, String responseBody,
            String arrayField, String idField, boolean stripModelsPrefix, String[] windowFields) {
        List<ModelInfo> models = new ArrayList<>();
        if (responseBody == null || responseBody.isBlank()) {
            return models;
        }
        try {
            JsonNode array = objectMapper.readTree(responseBody).path(arrayField);
            if (!array.isArray()) {
                return models;
            }
            for (JsonNode entry : array) {
                String id = entry.path(idField).asText(null);
                if (id == null || id.isBlank()) {
                    continue;
                }
                if (stripModelsPrefix && id.startsWith("models/")) {
                    id = id.substring("models/".length());
                }
                models.add(model(entry, id, windowFields));
            }
        } catch (Exception e) {
            // 목록 형태가 아니면 빈 목록 — 호출 측이 "목록 조회 불가" 로 처리한다(throw 하지 않음).
            return List.of();
        }
        return models;
    }

    private static ModelInfo model(JsonNode entry, String id, String[] windowFields) {
        String root = entry.path("root").isTextual() ? entry.path("root").asText() : null;
        String ownedBy = entry.path("owned_by").isTextual() ? entry.path("owned_by").asText() : null;
        int output = entry.path("outputTokenLimit").asInt(0);
        return new ModelInfo(id, contextWindow(entry, windowFields), root, ownedBy, output > 0 ? output : null);
    }

    /** 후보 키 중 처음으로 양수를 주는 값. 0/음수/부재는 신뢰하지 않고 null(호출 측 fallback). */
    private static Integer contextWindow(JsonNode entry, String[] windowFields) {
        for (String field : windowFields) {
            int value = entry.path(field).asInt(0);
            if (value > 0) {
                return value;
            }
        }
        return null;
    }
}
