package com.daquv.quvi.exception.agent;

/**
 * Agent 실행 중 발생하는 예외의 상위 클래스
 */
public abstract class AgentException extends RuntimeException {
    public AgentException(String message) {
        super(message);
    }

    public AgentException(String message, Throwable cause) {
        super(message, cause);
    }
}
