package com.daquv.quviagent.llmsetting;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — 기동 로그가 알리는 등록은 주소에 적힌 모델과 등록한 이름이 다른 Gemini API key 연결뿐이다.
 *
 * Rule: LLM-I30
 */
class ModelWrittenInAddressTest {

    private static final Map<String, Object> KEY = Map.of("type", "api_key", "api_key", "k");

    @Test
    void onlyAGeminiAddressNamingAnotherModelIsReported() {
        String written = "https://gw.example/v1beta/models/gemini-a:generateContent";
        assertThat(LlmRegistryStartup.modelsWrittenInAddress(model("gemini", written, "gemini-b", KEY)))
                .containsExactly("gemini-a");
        assertThat(LlmRegistryStartup.modelsWrittenInAddress(model("gemini", written, "gemini-a", KEY))).isEmpty();
        assertThat(LlmRegistryStartup.modelsWrittenInAddress(model("gemini", "https://gw.example", "gemini-b", KEY)))
                .isEmpty();
        assertThat(LlmRegistryStartup.modelsWrittenInAddress(model("vllm", written, "gemini-b", KEY))).isEmpty();
        assertThat(LlmRegistryStartup.modelsWrittenInAddress(model("gemini", written, "gemini-b", null))).isEmpty();
    }

    private static RegisteredModel model(String type, String url, String name, Map<String, Object> credentials) {
        return new RegisteredModel("m", name, name, null, null,
                new RegisteredProvider("p", "provider", type, url, credentials, null, null));
    }
}
