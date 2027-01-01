package com.daquv.quviagent.llm.common;

/**
 * OpenAI 계열 provider(gpt·vllm·gateway·vertex-endpoint·openrouter)는 운영자가 설정에 넣는 URL 형식이
 * 제각각이다(bare host / {@code …/v1} / 풀 엔드포인트). 여기서
 * 수렴시키지 않으면 provider 마다 조립 규칙이 갈린다 — {@code modelType=gpt} 에 bare
 * host 를 넣으면 node 가 404 난다. 여기 메서드는 전부 idempotent 하다.
 *
 * <p><b>왜 풀 정규화와 suffix-ensure 를 나눴나</b>: gateway/vertex-endpoint 의 base URL 은
 * {@code /v1} 이 어디 붙는지 우리가 알 수 없는 풀 경로다(dedicated endpoint DNS·게이트웨이
 * prefix). 풀 정규화의 마지막 else 분기가 이들을 {@code …/endpoints/{id}/v1/chat/completions}
 * 처럼 망가뜨린다.
 *
 * <p>⚠️ null/blank 는 <b>그대로 돌려준다</b> — 검증은 호출 측 책임이다.
 */
public final class OpenAiUrlNormalizer {

    private static final String CHAT_COMPLETIONS = "/chat/completions";
    private static final String RESPONSES = "/responses";

    private OpenAiUrlNormalizer() {}

    /**
     * 운영자가 무엇을 넣었든 {@code …/v1/chat/completions} 로 수렴시킨다 — 호스트만 넣는
     * vllm 경로용.
     */
    public static String chatCompletions(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        String base = stripTrailingSlashes(url.trim());
        if (base.endsWith(CHAT_COMPLETIONS)) {
            return base;
        }
        if (base.endsWith("/v1" + RESPONSES)) {
            return base.substring(0, base.length() - RESPONSES.length()) + CHAT_COMPLETIONS;
        }
        if (base.endsWith("/v1")) {
            return base + CHAT_COMPLETIONS;
        }
        return base + "/v1" + CHAT_COMPLETIONS;
    }

    /**
     * {@link #chatCompletions} 와 같은 base 규칙, 목적지만 Responses API({@code …/v1/responses}) — gpt 용.
     * 운영자가 Chat Completions 풀 경로를 넣어 두었어도 같은 base 로 환원해 Responses 로 보낸다.
     */
    public static String responses(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        String base = stripTrailingSlashes(url.trim());
        if (base.endsWith(RESPONSES)) {
            return base;
        }
        if (base.endsWith(CHAT_COMPLETIONS)) {
            return base.substring(0, base.length() - CHAT_COMPLETIONS.length()) + RESPONSES;
        }
        if (base.endsWith("/v1")) {
            return base + RESPONSES;
        }
        return base + "/v1" + RESPONSES;
    }

    /**
     * base 가 이미 풀 경로라고 보고 <b>{@code /v1} 을 끼워넣지 않는다</b> — gateway 나
     * vertex-endpoint 처럼 {@code /v1} 위치를 우리가 모르는 URL 용.
     */
    public static String ensureChatCompletions(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        String base = stripTrailingSlashes(url.trim());
        return base.endsWith(CHAT_COMPLETIONS) ? base : base + CHAT_COMPLETIONS;
    }

    /**
     * {@link #chatCompletions} 와 같은 base 규칙, suffix 만 {@code /models} — 같은 운영자 URL 에서
     * 본 호출과 모델 목록·vLLM context window 자동조회({@code max_model_len})가 여기서 갈린다.
     */
    public static String models(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        String base = stripTrailingSlashes(url.trim());
        if (base.endsWith("/v1/models")) {
            return base;
        }
        if (base.endsWith(CHAT_COMPLETIONS)) {
            return base.substring(0, base.length() - CHAT_COMPLETIONS.length()) + "/models";
        }
        if (base.endsWith("/v1" + RESPONSES)) {
            return base.substring(0, base.length() - RESPONSES.length()) + "/models";
        }
        if (base.endsWith("/v1")) {
            return base + "/models";
        }
        return base + "/v1/models";
    }

    /**
     * {@link #models} 와 같은 base 규칙, suffix 만 {@code /completions} — chat template 을 거치지 않는 OpenAI text completions.
     * decoding processor 확인이 쓴다.
     */
    public static String completions(String url) {
        String models = models(url);
        if (models == null || models.isBlank()) {
            return models;
        }
        return models.substring(0, models.length() - "/models".length()) + "/completions";
    }

    /** {@link #models} 와 같은 base 규칙, suffix 만 {@code /decisions} — OpenAI Decisions API. */
    public static String decisions(String url) {
        String models = models(url);
        if (models == null || models.isBlank()) {
            return models;
        }
        return models.substring(0, models.length() - "/models".length()) + "/decisions";
    }

    /** vLLM 의 {@code /tokenize} — {@code /v1} 밖, 서버 root 에 있다. */
    public static String vllmTokenize(String url) {
        String models = models(url);
        if (models == null || models.isBlank()) {
            return models;
        }
        String root = models.endsWith("/v1/models")
                ? models.substring(0, models.length() - "/v1/models".length())
                : models.substring(0, models.length() - "/models".length());
        return root + "/tokenize";
    }

    /** decoding processor 가 남긴 hidden state — {@link #vllmTokenize} 처럼 {@code /v1} 밖, 서버 root 에 있다. */
    public static String quvllmCapture(String url, String captureId) {
        String tokenize = vllmTokenize(url);
        if (tokenize == null || tokenize.isBlank()) {
            return tokenize;
        }
        return tokenize.substring(0, tokenize.length() - "/tokenize".length()) + "/quvllm/capture/" + captureId;
    }

    /**
     * {@link #models} 와 같은 base 규칙, suffix 만 {@code /audio/transcriptions} — 말로 입력(dictation)이 STT 모델을
     * 부르는 OpenAI Transcriptions wire. 운영자 URL 하나에서 본 호출·목록·받아쓰기가 여기서 갈린다.
     */
    public static String audioTranscriptions(String url) {
        String models = models(url);
        if (models == null || models.isBlank()) {
            return models;
        }
        return models.substring(0, models.length() - "/models".length()) + "/audio/transcriptions";
    }

    private static String stripTrailingSlashes(String url) {
        return url.replaceAll("/+$", "");
    }
}
