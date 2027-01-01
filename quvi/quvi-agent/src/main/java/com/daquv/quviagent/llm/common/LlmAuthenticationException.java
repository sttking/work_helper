package com.daquv.quviagent.llm.common;

/**
 * 인증 실패 (HTTP 401/403) 시 발생하는 예외.
 */
public class LlmAuthenticationException extends LlmHttpException {

    public LlmAuthenticationException(String message, String provider, int statusCode, String responseBody) {
        super(message, provider, statusCode, responseBody);
    }

    public LlmAuthenticationException(String message, String provider, int statusCode, String responseBody,
                                      Throwable cause) {
        super(message, provider, statusCode, responseBody, cause);
    }
}
