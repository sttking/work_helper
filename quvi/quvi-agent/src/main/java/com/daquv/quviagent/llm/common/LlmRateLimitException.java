package com.daquv.quviagent.llm.common;

/**
 * Rate limit 초과 (HTTP 429) 시 발생하는 예외.
 */
public class LlmRateLimitException extends LlmHttpException {

    public LlmRateLimitException(String message, String provider, int statusCode, String responseBody, Long retryAfterSeconds) {
        super(message, provider, statusCode, responseBody, retryAfterSeconds, null);
    }

    public LlmRateLimitException(String message, String provider, int statusCode, String responseBody,
                                 Long retryAfterSeconds, Throwable cause) {
        super(message, provider, statusCode, responseBody, retryAfterSeconds, cause);
    }
}
