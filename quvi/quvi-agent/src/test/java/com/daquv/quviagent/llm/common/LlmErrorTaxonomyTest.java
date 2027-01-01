package com.daquv.quviagent.llm.common;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.security.cert.CertificateException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletionException;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 상위 복구는 예외 <b>타입</b>으로만 갈리므로(429 재시도, 압축 후 재시도),
 *          provider 실패의 status → 예외 타입 매핑은 <b>경로와 무관하게 하나</b>여야 한다.
 *          HTTP 경로든 provider SDK 경로든 같은 status 는 같은 타입으로 온다.
 *
 *          Purpose: incident — 2026-08-12 Gemini SDK(SERVICE_ACCOUNT) 경로가 이 매핑을 갖고 있지
 *          않아 429·컨텍스트 초과가 평범한 RuntimeException 으로 올라왔고, 재시도도 압축도 없이
 *          provider 원문이 그대로 사용자 답변이 됐다.
 */
class LlmErrorTaxonomyTest {

    @Test
    @DisplayName("401/403 은 인증 실패 — 재시도하지 않는다")
    void mapsAuthFailures() {
        assertThat(LlmErrorTaxonomy.fromStatus("m", "gemini", 401, "{}", null))
                .isInstanceOf(LlmAuthenticationException.class)
                .matches(e -> LlmRetryPolicy.keyOf(e) == null);
        assertThat(LlmErrorTaxonomy.fromStatus("m", "gemini", 403, "{}", null))
                .isInstanceOf(LlmAuthenticationException.class);
    }

    @Test
    @DisplayName("429 는 rate limit — 이 타입이라야 node 가 간격 재시도를 한다")
    void mapsRateLimit() {
        LlmException e = LlmErrorTaxonomy.fromStatus("m", "gemini", 429, "{}", null);

        assertThat(e).isInstanceOf(LlmRateLimitException.class);
        assertThat(LlmRetryPolicy.keyOf(e)).isEqualTo("429");
    }

    @Test
    @DisplayName("컨텍스트 초과는 status 가 아니라 문구로 갈린다 — Gemini 는 400 으로 보낸다")
    void mapsOverflowByMessageNotStatus() {
        String body = "{\"error\":{\"code\":400,\"message\":\"The input token count exceeds "
                + "the maximum number of tokens allowed 1048576.\",\"status\":\"INVALID_ARGUMENT\"}}";

        assertThat(LlmErrorTaxonomy.fromStatus("call failed: " + body, "gemini", 400, body, null))
                .isInstanceOf(ContextOverflowException.class);
        // 프록시가 낸 413 은 본문이 provider JSON 이 아니어도 같은 타입이어야 한다.
        assertThat(LlmErrorTaxonomy.fromStatus("m", "vllm", 413, "<html>413</html>", null))
                .isInstanceOf(ContextOverflowException.class);
    }

    @Test
    @DisplayName("그 외 실패는 평범한 HTTP 예외 — status 와 본문을 그대로 들고 간다")
    void mapsOtherFailures() {
        LlmException e = LlmErrorTaxonomy.fromStatus("m", "gpt", 500, "boom", null);

        assertThat(e).isInstanceOf(LlmHttpException.class);
        assertThat(((LlmHttpException) e).getStatusCode()).isEqualTo(500);
        assertThat(((LlmHttpException) e).getResponseBody()).isEqualTo("boom");
    }

    @Test
    @DisplayName("원 예외를 cause 로 보존한다 — SDK 경로의 진단이 여기서 끊기면 안 된다")
    void keepsCause() {
        Throwable sdkFailure = new IllegalStateException("sdk boom");

        assertThat(LlmErrorTaxonomy.fromStatus("m", "gemini", 429, "{}", sdkFailure).getCause())
                .isSameAs(sdkFailure);
        assertThat(LlmErrorTaxonomy.fromStatus("m", "gemini", 401, "{}", sdkFailure).getCause())
                .isSameAs(sdkFailure);
    }

    @Test
    @DisplayName("전송 계층 실패는 타임아웃·연결 오류로 갈린다 — 재시도 횟수를 따로 정하는 두 키다")
    void classifiesTransportFailures() {
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new HttpConnectTimeoutException("connect timed out")))
                .isInstanceOf(LlmTimeoutException.class);
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new SocketTimeoutException("Read timed out")))
                .isInstanceOf(LlmTimeoutException.class);
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new ConnectException()))
                .isInstanceOf(LlmConnectionException.class);
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new IOException("Connection reset")))
                .isInstanceOf(LlmConnectionException.class);
        // SDK 가 IO 실패를 런타임 예외로 감싸 던져도 안쪽을 본다
        assertThat(LlmErrorTaxonomy.fromTransport("m", "gemini",
                new RuntimeException("sdk", new CompletionException(new ConnectException()))))
                .isInstanceOf(LlmConnectionException.class);
    }

    @Test
    @DisplayName("인터럽트·인증서 거절·IO 와 무관한 실패는 분류하지 않는다 — 기다려서 낫는 상태가 아니다")
    void doesNotClassifyWhatWaitingCannotFix() {
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new InterruptedIOException("interrupted"))).isNull();
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new InterruptedException())).isNull();
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new SSLHandshakeException("PKIX path building failed")))
                .isNull();
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new IllegalArgumentException("bad uri"))).isNull();
    }

    @Test
    @DisplayName("인증서 검증 거절만 분류하지 않는다 — TLS 위에서 연결이 끊긴 실패는 연결 오류로 재시도된다")
    void retriesTlsFailuresThatAreNotCertificateRefusals() {
        SSLHandshakeException hostnameMismatch = new SSLHandshakeException("No subject alternative names");
        hostnameMismatch.initCause(new CertificateException("hostname"));
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", hostnameMismatch)).isNull();
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm",
                new SSLHandshakeException("Remote host terminated the handshake")))
                .isInstanceOf(LlmConnectionException.class);
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm", new SSLException("Connection reset")))
                .isInstanceOf(LlmConnectionException.class);
        assertThat(LlmErrorTaxonomy.fromTransport("m", "vllm",
                new SSLException("read failed", new SocketTimeoutException("Read timed out"))))
                .isInstanceOf(LlmTimeoutException.class);
    }

    @Test
    @DisplayName("Retry-After 는 초 또는 HTTP-date — 읽을 수 없으면 null")
    void parsesRetryAfter() {
        Instant now = Instant.parse("2026-10-22T05:00:00Z");
        String in45s = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(now.plusSeconds(45), ZoneOffset.UTC));
        String past = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(now.minusSeconds(45), ZoneOffset.UTC));

        assertThat(LlmErrorTaxonomy.parseRetryAfter("12", now)).isEqualTo(12L);
        assertThat(LlmErrorTaxonomy.parseRetryAfter(" 0 ", now)).isZero();
        assertThat(LlmErrorTaxonomy.parseRetryAfter(in45s, now)).isEqualTo(45L);
        assertThat(LlmErrorTaxonomy.parseRetryAfter(past, now)).isNull();
        assertThat(LlmErrorTaxonomy.parseRetryAfter("-3", now)).isNull();
        assertThat(LlmErrorTaxonomy.parseRetryAfter("soon", now)).isNull();
        assertThat(LlmErrorTaxonomy.parseRetryAfter("", now)).isNull();
        assertThat(LlmErrorTaxonomy.parseRetryAfter(null, now)).isNull();
    }

    @Test
    @DisplayName("429 와 5xx 는 Retry-After 를 예외에 싣는다")
    void carriesRetryAfterOnRateLimitAndServerErrors() {
        LlmException limited = LlmErrorTaxonomy.fromStatus("m", "gpt", 429, "{}", "20", null);
        LlmException unavailable = LlmErrorTaxonomy.fromStatus("m", "gpt", 503, "{}", "5", null);

        assertThat(((LlmHttpException) limited).getRetryAfterSeconds()).isEqualTo(20L);
        assertThat(((LlmHttpException) unavailable).getRetryAfterSeconds()).isEqualTo(5L);
    }
}
