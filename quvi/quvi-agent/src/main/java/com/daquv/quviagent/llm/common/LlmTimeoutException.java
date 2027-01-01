package com.daquv.quviagent.llm.common;

/**
 * 연결·요청·읽기·스트림의 시간 초과 — 재시도 정책의 {@code timeout} 키다. 취소 아닌 인터럽트는 여기 오지 않는다.
 */
public class LlmTimeoutException extends LlmException {

    public LlmTimeoutException(String message, String provider) {
        super(message, provider);
    }

    public LlmTimeoutException(String message, String provider, Throwable cause) {
        super(message, provider, cause);
    }
}
