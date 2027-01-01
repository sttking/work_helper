package com.daquv.quviagent.llm.common;

/**
 * HTTP 에러 응답을 받았을 때 발생하는 예외.
 *
 * <p>{@code retryAfterSeconds} 는 provider 가 {@code Retry-After} 로 알린 대기 시간이다 — 없으면 null.
 */
public class LlmHttpException extends LlmException {

    private final int statusCode;
    private final String responseBody;
    private final Long retryAfterSeconds;

    public LlmHttpException(String message, String provider, int statusCode, String responseBody) {
        this(message, provider, statusCode, responseBody, null, null);
    }

    public LlmHttpException(String message, String provider, int statusCode, String responseBody, Throwable cause) {
        this(message, provider, statusCode, responseBody, null, cause);
    }

    public LlmHttpException(String message, String provider, int statusCode, String responseBody,
                            Long retryAfterSeconds, Throwable cause) {
        super(message, provider, cause);
        this.statusCode = statusCode;
        this.responseBody = responseBody;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
