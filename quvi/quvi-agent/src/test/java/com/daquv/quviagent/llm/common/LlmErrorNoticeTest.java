package com.daquv.quviagent.llm.common;

import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-18 채팅 답변 자리에 provider 원문이 그대로 실렸다:
 *          {@code HTTP request failed: 503 - [{"error":{"code":503,"message":"The service is
 *          currently unavailable.","status":"UNAVAILABLE"}}]}. provider 원문은 사용자에게 뜻이 없어
 *          안내 문구로 갈아끼우되, 조치는 상태마다 다르다 — 기다리면 낫는 것, 관리자를 불러야 하는 것,
 *          그리고 아직 사용자에게 할 말이 아닌 것(압축 후 재시도).
 */
class LlmErrorNoticeTest {

    private static final String GEMINI_503_BODY = """
            [{
              "error": {
                "code": 503,
                "message": "The service is currently unavailable.",
                "status": "UNAVAILABLE"
              }
            }
            ]""";

    @Test
    @DisplayName("503 은 provider 본문 대신 안내 문구가 된다")
    void replacesServiceUnavailableBody() {
        LlmException e = LlmErrorTaxonomy.fromStatus(
                "HTTP request failed: 503 - " + GEMINI_503_BODY, "gemini", 503, GEMINI_503_BODY, null);

        String notice = LlmErrorNotice.of(e);

        assertThat(notice).isNotNull();
        assertThat(notice).doesNotContain("HTTP request failed", "UNAVAILABLE", "\"code\"");
        assertThat(notice).contains("503");
    }

    @Test
    @DisplayName("429 도 안내 문구가 된다")
    void replacesRateLimitBody() {
        LlmException e = LlmErrorTaxonomy.fromStatus(
                "HTTP request failed: 429 - {\"error\":\"rate limit exceeded\"}", "gemini", 429,
                "{\"error\":\"rate limit exceeded\"}", null);

        assertThat(LlmErrorNotice.of(e)).doesNotContain("HTTP request failed", "rate limit exceeded");
    }

    @Test
    @DisplayName("async 래퍼 안쪽의 실패도 찾아낸다 — 노출 자리에 오는 예외는 거의 항상 감싸여 있다")
    void findsFailureNestedInCauseChain() {
        Throwable nested = new CompletionException(new RuntimeException("node failed",
                new LlmHttpException("HTTP request failed: 502", "vllm", 502, "bad gateway")));

        assertThat(LlmErrorNotice.of(nested)).isNotNull();
    }

    @Test
    @DisplayName("502/504 는 기다리라고 말하지 않는다 — 엔드포인트 오설정이면 기다려도 낫지 않는다")
    void doesNotTellUserToWaitForGatewayFailures() {
        for (int status : new int[] {502, 504}) {
            LlmException e = LlmErrorTaxonomy.fromStatus(
                    "HTTP request failed: " + status + " - bad gateway", "vllm", status, "bad gateway", null);

            String notice = LlmErrorNotice.of(e);

            assertThat(notice).doesNotContain("잠시 후", "bad gateway");
            assertThat(notice).contains(String.valueOf(status), "관리자");
        }
    }

    @Test
    @DisplayName("4xx 도 원문 대신 안내 문구가 된다 — 잘못된 키 401, 모델명 오타 404, 잘못된 요청 400")
    void replacesClientErrorBody() {
        for (int status : new int[] {400, 401, 403, 404}) {
            LlmException e = LlmErrorTaxonomy.fromStatus(
                    "HTTP request failed: " + status + " - {\"error\":{\"message\":\"model not found\"}}",
                    "vllm", status, "{\"error\":{\"message\":\"model not found\"}}", null);

            String notice = LlmErrorNotice.of(e);

            assertThat(notice).doesNotContain("HTTP request failed", "model not found", "잠시 후");
            assertThat(notice).contains(String.valueOf(status), "관리자");
        }
    }

    @Test
    @DisplayName("타임아웃도 429 와 같은 처방이다 — 상대가 늦은 것이라 기다리면 낫는다")
    void replacesTimeoutMessage() {
        Throwable nested = new CompletionException(
                new LlmTimeoutException("HTTP request timed out", "HTTP", new RuntimeException("read timeout")));

        String notice = LlmErrorNotice.of(nested);

        assertThat(notice).doesNotContain("timed out", "timeout");
        assertThat(notice).contains("잠시 후");
    }

    @Test
    @DisplayName("컨텍스트 초과는 문구를 주지 않는다 — 압축 후 재시도가 처방이라 아직 사용자에게 할 말이 아니다")
    void leavesContextOverflowToCompression() {
        LlmException overflow = LlmErrorTaxonomy.fromStatus(
                "HTTP request failed: 413 - request entity too large", "vllm", 413,
                "request entity too large", null);

        assertThat(overflow).isInstanceOf(ContextOverflowException.class);
        assertThat(LlmErrorNotice.of(overflow)).isNull();
    }

    @Test
    @DisplayName("잘못된 키는 고객사 사용자에게 드러나지 않고 관리자에게 LLM 설정 확인을 요청하게 한다 — 원문에 키·엔드포인트가 섞여 있다")
    void hidesCredentialBodyFromEndUser() {
        for (int status : new int[] {401, 403}) {
            LlmException auth = LlmErrorTaxonomy.fromStatus(
                    "HTTP request failed: " + status + " - API key not valid. Please pass a valid API key.",
                    "gemini", status, "API key not valid. Please pass a valid API key.", null);

            String notice = LlmErrorNotice.of(new CompletionException(auth));

            assertThat(notice).doesNotContain("API key", "HTTP request failed", "잠시 후");
            assertThat(notice).contains(String.valueOf(status), "관리자", "LLM 설정");
        }
    }

    @Test
    @DisplayName("provider 실패가 아니면 갈아끼울 것이 없다")
    void returnsNullWhenNothingToReplace() {
        assertThat(LlmErrorNotice.of(new IllegalStateException("boom"))).isNull();
        assertThat(LlmErrorNotice.of(null)).isNull();
    }
}
