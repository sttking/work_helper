package com.daquv.quviagent.llm.common;

/**
 * provider 에 닿지 못했거나 응답 도중 연결이 끊긴 전송 계층 실패(연결 거부·reset·DNS 등).
 * 타임아웃은 {@link LlmTimeoutException}, TLS 인증서 문제는 여기에 넣지 않는다 — 셋의 재시도 횟수가 따로다.
 */
public class LlmConnectionException extends LlmException {

    public LlmConnectionException(String message, String provider, Throwable cause) {
        super(message, provider, cause);
    }
}
