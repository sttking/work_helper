package com.daquv.quviagent.llm.common;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.security.cert.CertPathBuilderException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import javax.net.ssl.SSLHandshakeException;

/**
 * provider 실패 응답(status code + 본문) → LLM 예외 타입.
 *
 * <p><b>why 한 곳</b>: 상위 복구 로직은 전부 예외 <b>타입</b>으로 갈린다 — 429 재시도는
 * {@link LlmRateLimitException}, 압축 후 재시도는 {@link ContextOverflowException}, 취소 문구는
 * {@link LlmCancelledException}. 그래서 이 매핑이 경로마다 갈리면 <b>갈라진 경로만</b> 복구 없이
 * raw 에러가 사용자 답변이 된다. 실제로 HTTP 경로({@link LlmHttpClient})만 매핑을 갖고 있었고
 * Gemini SDK 경로는 전부 빠져 있었다.
 *
 * <p>새 provider 를 붙일 때 status 별 분기를 그 provider 안에 다시 쓰지 말고 이 메서드를 부른다.
 */
public final class LlmErrorTaxonomy {

    private LlmErrorTaxonomy() {
    }

    /**
     * @param message 사람이 읽을 실패 문구 (그대로 예외 message 가 된다)
     * @param statusCode provider 가 준 HTTP status. SDK 라면 SDK 가 노출하는 code
     * @param responseBody 판정용 원문 — 없으면 {@code null}
     * @param cause 원 예외 — HTTP 경로처럼 status 만 있는 자리는 {@code null}
     */
    public static LlmException fromStatus(String message, String provider, int statusCode,
                                          String responseBody, Throwable cause) {
        return fromStatus(message, provider, statusCode, responseBody, null, cause);
    }

    /**
     * @param retryAfterHeader provider 의 {@code Retry-After} 헤더 값 원문 — 없으면 {@code null}.
     *                         429·5xx 의 재시도 간격이 이 값을 따른다.
     */
    public static LlmException fromStatus(String message, String provider, int statusCode,
                                          String responseBody, String retryAfterHeader, Throwable cause) {
        Long retryAfterSeconds = parseRetryAfter(retryAfterHeader, Instant.now());
        if (statusCode == HTTP_UNAUTHORIZED || statusCode == HTTP_FORBIDDEN) {
            return new LlmAuthenticationException(message, provider, statusCode, responseBody, cause);
        }
        if (statusCode == HTTP_TOO_MANY_REQUESTS) {
            return new LlmRateLimitException(message, provider, statusCode, responseBody, retryAfterSeconds, cause);
        }
        // overflow 는 status 로 갈리지 않는다(프록시 413, Gemini 400, OpenAI 400) — 문구까지 봐야 한다.
        LlmHttpException httpEx = new LlmHttpException(message, provider, statusCode, responseBody,
                retryAfterSeconds, cause);
        if (ContextOverflowException.indicatesOverflow(httpEx)) {
            return new ContextOverflowException("Context overflow: " + message, provider, httpEx);
        }
        return httpEx;
    }

    /**
     * status 없이 전송 계층에서 난 실패 → 타임아웃·연결 오류. 둘 다 아니면(인터럽트·TLS 인증서 거절·인자 오류)
     * {@code null} — 기다리면 낫는 상태가 아니므로 호출자가 원래 예외를 그대로 둔다.
     */
    public static LlmException fromTransport(String message, String provider, Throwable cause) {
        for (Throwable t = cause; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return new LlmTimeoutException(message + " (timed out)", provider, cause);
            }
            // 취소·종료가 건 인터럽트다 — 상위가 따로 다룬다
            if (t instanceof InterruptedIOException || t instanceof InterruptedException) {
                return null;
            }
            // 인증서 검증 거절은 배포 설정 문제라 몇 번을 다시 해도 같다. 그 밖의 SSLException(연결 reset,
            // 상대의 핸드셰이크 중단)은 LB·provider 쪽 일시 실패라 아래 연결 오류로 내려간다
            if (t instanceof SSLHandshakeException && isCertificateRefusal(t)) {
                return null;
            }
        }
        for (Throwable t = cause; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof IOException) {
                return new LlmConnectionException(message + " (connection error)", provider, cause);
            }
        }
        return null;
    }

    private static boolean isCertificateRefusal(Throwable handshake) {
        for (Throwable t = handshake; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof CertificateException || t instanceof CertPathValidatorException
                    || t instanceof CertPathBuilderException) {
                return true;
            }
        }
        // JDK 가 원인 없이 문구로만 싣는 경우
        String message = handshake.getMessage();
        return message != null && message.contains("PKIX");
    }

    /**
     * {@code Retry-After} 값(초 또는 HTTP-date)을 대기 초로. 해석할 수 없거나 비었거나 이미 지난 날짜면 {@code null}.
     */
    public static Long parseRetryAfter(String header, Instant now) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String value = header.trim();
        try {
            long seconds = Long.parseLong(value);
            return seconds >= 0 ? seconds : null;
        } catch (NumberFormatException notSeconds) {
            // HTTP-date 로 이어서 시도
        }
        try {
            Instant at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            long seconds = Duration.between(now, at).toSeconds();
            return seconds >= 0 ? seconds : null;
        } catch (DateTimeParseException notDate) {
            return null;
        }
    }

    private static final int HTTP_UNAUTHORIZED = 401;
    private static final int HTTP_FORBIDDEN = 403;
    private static final int HTTP_TOO_MANY_REQUESTS = 429;
}
