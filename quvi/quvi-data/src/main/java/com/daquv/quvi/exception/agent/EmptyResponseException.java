package com.daquv.quvi.exception.agent;

/**
 * LLM 이 tool 호출도 글도 없이 STOP 한 응답(빈 응답). node 안에서 다시 받고, 그래도 비면 이 예외로 node 를 끝낸다.
 *
 * <p>사용자 자리의 문구는 일반 문구 그대로다(질의 agent 가 상한에서 강제한 답이 빈 것만 조회 실패 문구) — 이 분류는 운영자가
 * Trace 에서 '예상하지 못한 오류'와 가르는 데 쓴다.
 */
public class EmptyResponseException extends RetryableAgentException {

    /** 실패 분류 — text_store 에 굳어 남으므로 바꾸지 않는다. */
    public static final String CODE = "LLM_EMPTY_RESPONSE";

    public EmptyResponseException(String message) {
        super(message);
    }

    public static boolean isCausedBy(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof EmptyResponseException) {
                return true;
            }
        }
        return false;
    }
}
