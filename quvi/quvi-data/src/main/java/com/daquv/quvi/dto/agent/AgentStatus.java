package com.daquv.quvi.dto.agent;

/**
 * Agent 응답 상태 — flat 한 success/waitingRequired/errorAnswer 를 단일 enum 으로 통합.
 *
 * <ul>
 *   <li>{@link #COMPLETED} — 정상 완료(content 에 결과 part).</li>
 *   <li>{@link #NEEDS_INPUT} — Human-in-the-loop. 사용자 입력 대기.</li>
 *   <li>{@link #FAILED} — 실패({@code error} 동반).</li>
 *   <li>{@link #CANCELLED} — 사용자 협조적 취소(stop). 에러가 아닌 정규 종단 — 별도 wire type 을
 *       만들지 않고 이 상태로 result 에 실어 보낸다(Server→Client 와이어 계약).</li>
 * </ul>
 */
public enum AgentStatus {
    COMPLETED,
    NEEDS_INPUT,
    FAILED,
    CANCELLED
}
