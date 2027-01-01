package com.daquv.quvi.exception.agent;

/**
 * 사용자가 agent 밖에서 행동해야만 진행되는 상태(예: MCP 계정 연결 없음). 후속 tool call 로 복구되지 않으므로
 * tool-result 로 되돌리지 않고 턴을 끝낸다.
 *
 * <p><b>계약</b>: 이 예외의 message 는 <b>사용자에게 그대로 보일 최종 답변</b>이다 — 내부 진단 문구를
 * 담지 말 것. 던지는 쪽이 {@code agentState.setErrorAnswer(message)} 까지 해야 executor 가
 * {@code CompletionException} 메시지 대신 이 문구를 finalAnswer 로 낸다.
 */
public class UserActionRequiredException extends FatalAgentException {

    public UserActionRequiredException(String message, Throwable cause) {
        super(message, cause);
    }
}
