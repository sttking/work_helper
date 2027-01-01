package com.daquv.quviagent.llm.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-06-23 modelType=gpt + bare host(https://qap.daquv.com, /v1 없음) →
 * 모든 node 404 page not found. URL 정규화가 입력 형식에 무관하게 provider 의 표준 경로로 수렴함을 잠근다.
 * (겸: property — idempotent 수렴 보증)
 * models(): chat 과 같은 base 규칙으로 …/v1/models 로 수렴 — non-bare URL 일 때 /v1/models 가
 * …/v1/v1/models 로 깨져 context window 자동조회가 조용히 실패하던 비대칭 구멍을 잠근다.
 *
 * Rule: LLM-C1, LLM-I1, LLM-I2, LLM-I5
 */
public class OpenAiUrlNormalizerTest {

    private static final String CANONICAL = "https://h.example.com/v1/chat/completions";

    // --- responses: 풀 정규화 (gpt) ---

    private static final String RESPONSES = "https://h.example.com/v1/responses";

    @Test
    public void bareHostGetsV1Responses() {
        // incident 재현: 같은 bare host 가 gpt 에서 Responses 로 수렴해야 한다
        assertThat(OpenAiUrlNormalizer.responses("https://qap.daquv.com"))
                .isEqualTo("https://qap.daquv.com/v1/responses");
    }

    @Test
    public void v1AndChatCompletionsInputsGetResponses() {
        assertThat(OpenAiUrlNormalizer.responses("https://h.example.com/v1")).isEqualTo(RESPONSES);
        assertThat(OpenAiUrlNormalizer.responses("https://h.example.com/v1/")).isEqualTo(RESPONSES);
        assertThat(OpenAiUrlNormalizer.responses(CANONICAL)).isEqualTo(RESPONSES);
        assertThat(OpenAiUrlNormalizer.responses(RESPONSES + "/")).isEqualTo(RESPONSES);
    }

    @Test
    public void responsesIsIdempotentAndPassesThroughBlank() {
        for (String in : new String[]{
                "https://qap.daquv.com", "https://h.example.com/v1", CANONICAL, RESPONSES}) {
            String once = OpenAiUrlNormalizer.responses(in);
            assertThat(OpenAiUrlNormalizer.responses(once)).isEqualTo(once);
        }
        assertThat(OpenAiUrlNormalizer.responses(null)).isNull();
        assertThat(OpenAiUrlNormalizer.responses(" ")).isEqualTo(" ");
    }

    // --- chatCompletions: 풀 정규화 (vllm) ---

    @Test
    public void bareHostGetsV1ChatCompletions() {
        // incident 재현: bare host 가 그대로 POST 되어 404 나던 케이스
        assertThat(OpenAiUrlNormalizer.chatCompletions("https://qap.daquv.com"))
                .isEqualTo("https://qap.daquv.com/v1/chat/completions");
    }

    @Test
    public void v1SuffixGetsChatCompletions() {
        assertThat(OpenAiUrlNormalizer.chatCompletions("https://h.example.com/v1")).isEqualTo(CANONICAL);
    }

    @Test
    public void trailingSlashesAreStripped() {
        assertThat(OpenAiUrlNormalizer.chatCompletions("https://h.example.com/v1/")).isEqualTo(CANONICAL);
        assertThat(OpenAiUrlNormalizer.chatCompletions("https://h.example.com/v1//")).isEqualTo(CANONICAL);
        assertThat(OpenAiUrlNormalizer.chatCompletions("https://h.example.com/")).isEqualTo(CANONICAL);
    }

    @Test
    public void responsesVariantIsRewrittenToChatCompletions() {
        assertThat(OpenAiUrlNormalizer.chatCompletions("https://h.example.com/v1/responses")).isEqualTo(CANONICAL);
        assertThat(OpenAiUrlNormalizer.chatCompletions("https://h.example.com/v1/responses/")).isEqualTo(CANONICAL);
    }

    @Test
    public void alreadyCompleteUrlIsUnchanged() {
        assertThat(OpenAiUrlNormalizer.chatCompletions(CANONICAL)).isEqualTo(CANONICAL);
    }

    @Test
    public void chatCompletionsIsIdempotent() {
        // 모든 입력 형식에 2회 적용 == 1회 적용 (수렴 보증)
        for (String in : new String[]{
                "https://qap.daquv.com", "https://h.example.com/v1", "https://h.example.com/v1/",
                "https://h.example.com/v1/responses", CANONICAL}) {
            String once = OpenAiUrlNormalizer.chatCompletions(in);
            assertThat(OpenAiUrlNormalizer.chatCompletions(once)).isEqualTo(once);
        }
    }

    @Test
    public void chatCompletionsPassesThroughNullAndBlank() {
        assertThat(OpenAiUrlNormalizer.chatCompletions(null)).isNull();
        assertThat(OpenAiUrlNormalizer.chatCompletions("")).isEqualTo("");
        assertThat(OpenAiUrlNormalizer.chatCompletions("   ")).isEqualTo("   ");
    }

    // --- ensureChatCompletions: suffix-ensure (vertex-endpoint) ---

    @Test
    public void ensureDoesNotInjectV1IntoFullBasePath() {
        // vertex-endpoint dedicated DNS / 풀 경로 — /v1 을 끼워넣으면 깨진다
        String endpoint = "https://mg-endpoint-x.prediction.vertexai.goog/v1beta1/projects/p/endpoints/123";
        assertThat(OpenAiUrlNormalizer.ensureChatCompletions(endpoint))
                .isEqualTo(endpoint + "/chat/completions");

        String fullPath = "https://internal-endpoint.example/api/v1/models";
        assertThat(OpenAiUrlNormalizer.ensureChatCompletions(fullPath))
                .isEqualTo(fullPath + "/chat/completions");
    }

    @Test
    public void ensureStripsTrailingSlashAndIsIdempotent() {
        String base = "https://gw.example.com/api";
        String expected = base + "/chat/completions";
        assertThat(OpenAiUrlNormalizer.ensureChatCompletions(base + "/")).isEqualTo(expected);
        assertThat(OpenAiUrlNormalizer.ensureChatCompletions(expected)).isEqualTo(expected);
        assertThat(OpenAiUrlNormalizer.ensureChatCompletions(expected + "/")).isEqualTo(expected);
    }

    // --- models: 모델 메타데이터 정규화 (vLLM /v1/models 자동조회) ---

    private static final String MODELS = "https://h.example.com/v1/models";

    @Test
    public void bareHostGetsV1Models() {
        // 회귀 0: bare host 는 전 동작(getUrl()+"/v1/models")과 동일해야 한다
        assertThat(OpenAiUrlNormalizer.models("https://qap.daquv.com"))
                .isEqualTo("https://qap.daquv.com/v1/models");
    }

    @Test
    public void v1SuffixGetsModels() {
        // non-bare 구멍: 전엔 …/v1/v1/models 로 깨지던 케이스
        assertThat(OpenAiUrlNormalizer.models("https://h.example.com/v1")).isEqualTo(MODELS);
    }

    @Test
    public void modelsStripsTrailingSlashes() {
        assertThat(OpenAiUrlNormalizer.models("https://h.example.com/v1/")).isEqualTo(MODELS);
        assertThat(OpenAiUrlNormalizer.models("https://h.example.com/v1//")).isEqualTo(MODELS);
    }

    @Test
    public void chatCompletionsVariantIsRewrittenToModels() {
        assertThat(OpenAiUrlNormalizer.models("https://h.example.com/v1/chat/completions")).isEqualTo(MODELS);
        assertThat(OpenAiUrlNormalizer.models("https://h.example.com/v1/chat/completions/")).isEqualTo(MODELS);
    }

    @Test
    public void responsesVariantIsRewrittenToModels() {
        assertThat(OpenAiUrlNormalizer.models("https://h.example.com/v1/responses")).isEqualTo(MODELS);
        assertThat(OpenAiUrlNormalizer.models("https://h.example.com/v1/responses/")).isEqualTo(MODELS);
    }

    @Test
    public void alreadyModelsUrlIsUnchanged() {
        assertThat(OpenAiUrlNormalizer.models(MODELS)).isEqualTo(MODELS);
    }

    @Test
    public void modelsIsIdempotent() {
        for (String in : new String[]{
                "https://qap.daquv.com", "https://h.example.com/v1", "https://h.example.com/v1/",
                "https://h.example.com/v1/chat/completions", "https://h.example.com/v1/responses", MODELS}) {
            String once = OpenAiUrlNormalizer.models(in);
            assertThat(OpenAiUrlNormalizer.models(once)).isEqualTo(once);
        }
    }

    @Test
    public void modelsPassesThroughNullAndBlank() {
        assertThat(OpenAiUrlNormalizer.models(null)).isNull();
        assertThat(OpenAiUrlNormalizer.models("")).isEqualTo("");
        assertThat(OpenAiUrlNormalizer.models("   ")).isEqualTo("   ");
    }
}
