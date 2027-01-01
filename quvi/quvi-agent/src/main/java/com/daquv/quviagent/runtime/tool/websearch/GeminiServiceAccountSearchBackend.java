package com.daquv.quviagent.runtime.tool.websearch;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 서비스 계정으로 인증한 Gemini 언어모델 연결 위에서 {@code googleSearch} 를 켠다. 그 연결엔 고정 키도 적힌 주소도 없어
 * 키·주소로 부르는 {@link GeminiGoogleSearchBackend} 를 쓰지 못한다 — 언어모델 호출과 같은 SDK client(Vertex AI)로 보낸다.
 */
public class GeminiServiceAccountSearchBackend implements WebSearchBackend {

    /** googleSearch 를 켠 generateContent 한 번 → 응답 JSON. 실패는 RuntimeException 으로 던진다. */
    @FunctionalInterface
    public interface Call {
        String generate(String model, String query, int maxTokens);
    }

    private final Call call;
    private final String model;
    private final int maxTokens;

    public GeminiServiceAccountSearchBackend(Call call, String model, int maxTokens) {
        this.call = call;
        this.model = model;
        this.maxTokens = maxTokens;
    }

    @Override
    public Result search(String query) throws WebSearchException {
        String raw;
        try {
            raw = call.generate(model, query, maxTokens);
        } catch (RuntimeException e) {
            throw new WebSearchException(e.getMessage(), e);
        }
        JsonNode root;
        try {
            root = JsonMappers.DEFAULT.readTree(raw);
        } catch (Exception e) {
            throw new WebSearchException("Unreadable response from the search backend", e);
        }
        return GeminiGoogleSearchBackend.parse(root);
    }
}
