package com.daquv.quvi.dto.notification;

/**
 * [조건 시험] 한 번 — 지금 보는 사람의 신원으로 돌린 결과. 행은 싣지 않는다.
 *
 * @param rows  나온 행 수
 * @param more  소스가 앞 행만 돌려주고 뒤에 더 있다고 밝혔다 — {@code rows} 는 받은 행까지 센 하한이다
 * @param error 확인하지 못한 까닭 — 있으면 {@code met}·{@code rows}·{@code more} 는 뜻이 없다
 */
public record NotificationConditionCheck(boolean met, long rows, boolean more, String error) {
}
