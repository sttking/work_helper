package com.daquv.quvi.exception.agent;

/**
 * 재시도해도 해결되지 않는 치명적 에러 (즉시 중단)
 */
public class FatalAgentException extends AgentException {
    public FatalAgentException(String message) {
        super(message);
    }

    public FatalAgentException(String message, Throwable cause) {
        super(message, cause);
    }
}
