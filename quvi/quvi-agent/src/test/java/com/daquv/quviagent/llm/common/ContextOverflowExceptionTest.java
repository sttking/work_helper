package com.daquv.quviagent.llm.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-07-22 agent 가 `413 Request Entity Too Large`(nginx/1.18.0) 로 종료.
 *          LLM 앞단 프록시가 본문 상한에서 요청을 잘랐는데, 응답 본문이 provider JSON 이 아니라
 *          nginx HTML 이라 메시지 문자열 매칭 기반 오버플로 판정이 이를 인식하지 못했다. 그 결과
 *          이미 존재하는 복구 경로(ContextOverflowException → CONTEXT_COMPACT 압축 후 재시도,
 *          ExecuteToolLoop:296)가 발동하지 않고 agent 가 그대로 죽었다.
 *
 *          Purpose: incident — 2026-08-12 느슨한 LIKE 로 긁은 결과셋이 프롬프트에 실려 Gemini 가
 *          400 "The input token count exceeds the maximum number of tokens allowed 1048576." 를
 *          냈다. 판정이 보던 신호는 413 과 "too large"+max_tokens 둘뿐이라 이 문구가 어디에도
 *          걸리지 않았고, 같은 복구 경로가 또 발동하지 않은 채 raw 예외 문자열이 사용자 답변이 됐다.
 */
class ContextOverflowExceptionTest {

    private static final String NGINX_413_BODY = """
            <html>
            <head><title>413 Request Entity Too Large</title></head>
            <body>
            <center><h1>413 Request Entity Too Large</h1></center>
            <hr><center>nginx/1.18.0 (Ubuntu)</center>
            </body>
            </html>""";

    @Test
    @DisplayName("프록시가 낸 413 은 본문에 provider 키워드가 없어도 컨텍스트 초과로 인식한다")
    void treatsProxy413AsOverflow() {
        LlmHttpException e = new LlmHttpException(
                "HTTP request failed: 413 - " + NGINX_413_BODY, "vllm", 413, NGINX_413_BODY);

        // 이 본문에는 max_tokens 도 max_completion_tokens 도 없다 — 상태코드로만 판정 가능하다.
        assertThat(e.getResponseBody()).doesNotContain("max_tokens", "max_completion_tokens");
        assertThat(ContextOverflowException.indicatesOverflow(e)).isTrue();
    }

    @Test
    @DisplayName("cause chain 안쪽의 413 도 찾아낸다")
    void findsOverflowNestedInCauseChain() {
        Throwable nested = new RuntimeException("agent step failed",
                new IllegalStateException("llm call failed",
                        new LlmHttpException("HTTP request failed: 413", "vllm", 413, NGINX_413_BODY)));

        assertThat(ContextOverflowException.indicatesOverflow(nested)).isTrue();
    }

    @Test
    @DisplayName("provider 메시지 기반 판정도 그대로 유지된다")
    void stillDetectsProviderMessage() {
        Exception maxTokens = new RuntimeException(
                "max_tokens is too large: 200000 > context window");
        Exception maxCompletion = new RuntimeException(
                "max_completion_tokens is too large for this model");

        assertThat(ContextOverflowException.indicatesOverflow(maxTokens)).isTrue();
        assertThat(ContextOverflowException.indicatesOverflow(maxCompletion)).isTrue();
    }

    @Test
    @DisplayName("Gemini 는 400 으로 초과를 알린다 — status 가 아니라 문구로 잡는다")
    void detectsGemini400Overflow() {
        String body = """
                {
                  "error": {
                    "code": 400,
                    "message": "The input token count exceeds the maximum number of tokens allowed 1048576.",
                    "status": "INVALID_ARGUMENT"
                  }
                }""";
        LlmHttpException e = new LlmHttpException(
                "HTTP request failed: 400 - " + body, "gemini", 400, body);

        assertThat(ContextOverflowException.indicatesOverflow(e)).isTrue();
    }

    @Test
    @DisplayName("SDK 경로처럼 LlmException 밖으로 나온 초과도 문구로 잡는다")
    void detectsOverflowOutsideLlmExceptionHierarchy() {
        // Gemini SDK 예외는 LlmHttpException 이 아니라 SDK 자체 예외로 온다 — 남는 신호가 문구뿐이다.
        Throwable sdkFailure = new RuntimeException("Gemini 응답 처리 실패",
                new IllegalStateException(
                        "400 INVALID_ARGUMENT: The input token count (2100000) exceeds "
                        + "the maximum number of tokens allowed (1048576)."));

        assertThat(ContextOverflowException.indicatesOverflow(sdkFailure)).isTrue();
    }

    @Test
    @DisplayName("provider 별 초과 문구를 모두 같은 신호로 본다")
    void detectsOverflowAcrossProviders() {
        assertThat(ContextOverflowException.indicatesOverflow(new RuntimeException(
                "This model's maximum context length is 128000 tokens. However, your messages "
                + "resulted in 141000 tokens."))).isTrue();
        assertThat(ContextOverflowException.indicatesOverflow(new RuntimeException(
                "prompt is too long: 215396 tokens > 200000 maximum"))).isTrue();
        // OpenAI Responses API 의 400 본문 — 문구와 code 어느 쪽으로도 잡힌다
        assertThat(ContextOverflowException.indicatesOverflow(new RuntimeException(
                "HTTP request failed: 400 - {\"error\":{\"message\":\"Your input exceeds the context window "
                        + "of this model.\",\"code\":\"context_length_exceeded\"}}"))).isTrue();
        assertThat(ContextOverflowException.indicatesOverflow(new RuntimeException(
                "{\"error\":{\"message\":\"Input too long.\",\"code\":\"context_length_exceeded\"}}")))
                .isTrue();
    }

    @Test
    @DisplayName("컨텍스트와 무관한 HTTP 실패는 오버플로로 오인하지 않는다")
    void doesNotMisclassifyOtherFailures() {
        // 413 이 아닌 것을 오버플로로 처리하면 압축 후 무한 재시도로 번진다 — 오탐이 미탐보다 비싸다.
        assertThat(ContextOverflowException.indicatesOverflow(
                new LlmHttpException("bad request", "gemini", 400,
                        "{\"error\":{\"code\":400,\"message\":\"Invalid JSON payload received.\"}}"))).isFalse();
        assertThat(ContextOverflowException.indicatesOverflow(
                new LlmHttpException("unauthorized", "vllm", 401, "{}"))).isFalse();
        assertThat(ContextOverflowException.indicatesOverflow(
                new LlmHttpException("rate limited", "vllm", 429, "{}"))).isFalse();
        assertThat(ContextOverflowException.indicatesOverflow(
                new LlmHttpException("server error", "vllm", 500, "{}"))).isFalse();
        assertThat(ContextOverflowException.indicatesOverflow(
                new RuntimeException("connection reset"))).isFalse();
        assertThat(ContextOverflowException.indicatesOverflow(null)).isFalse();
    }

    @Test
    @DisplayName("이미 변환된 ContextOverflowException 은 isCausedBy 로 계속 잡힌다")
    void keepsExistingCausedByContract() {
        Throwable wrapped = new RuntimeException("agent failed",
                new ContextOverflowException("Context overflow: 413", "vllm"));

        assertThat(ContextOverflowException.isCausedBy(wrapped)).isTrue();
        assertThat(ContextOverflowException.isCausedBy(new RuntimeException("other"))).isFalse();
    }
}
