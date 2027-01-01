package com.daquv.quvi.exception.agent;

/**
 * 일시적이거나 LLM이 스스로 수정 가능한 에러 (재시도 가능)
 */
public class RetryableAgentException extends AgentException {
    public RetryableAgentException(String message) {
        super(message);
    }

    public RetryableAgentException(String message, Throwable cause) {
        super(message, cause);
    }
}
