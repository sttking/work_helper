package com.daquv.quviagent.llm.config;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

import com.daquv.quviagent.llm.config.LlmCredentialsLoader.LlmCredentials;
import com.daquv.quviagent.support.JsonMappers;

/**
 * 시험이 등록한 공급자의 자격을 쓰는 법 — 공급자 종류별 항목을 모은 JSON({@code {"credentials":{"vllm":{...}}}})에서 그 설정의 공급자
 * 항목을 꺼내 등록한 자격처럼 준다. 파일은 만들지도 읽지도 않는다.
 */
public final class RegisteredCredentials {

    private RegisteredCredentials() {
    }

    public static LlmConfig config(LlmSettings setting, String entriesJson) {
        return LlmConfigFactory.createLLMConfig(setting, of(entriesJson, setting.getLlmModelType()), null);
    }

    /** @return 그 종류의 항목이 없으면 null — 등록한 자격이 없는 공급자다 */
    public static LlmCredentials of(String entriesJson, String modelType) {
        return LlmCredentialsLoader.fromEntry(entry(entriesJson, modelType), modelType);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> entry(String entriesJson, String modelType) {
        try {
            Map<String, Object> root = JsonMappers.DEFAULT.readValue(entriesJson, Map.class);
            Object credentials = root.get("credentials");
            if (!(credentials instanceof Map<?, ?> byKind)) {
                return null;
            }
            String kind = modelType == null ? "" : modelType.toLowerCase(Locale.ROOT).strip();
            kind = switch (kind) {
                case "gpt" -> "openai";
                case "vertex-endpoint" -> "vertex";
                default -> kind;
            };
            return byKind.get(kind) instanceof Map<?, ?> e ? (Map<String, Object>) e : null;
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
