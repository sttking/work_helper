package com.daquv.quvi.dto.notification;

/** @param universeSourceId 이 SQL 이 돌 DB Source binding. null 이면 Universe 가 든 DB Source 가 하나일 때만 그것, 아니면 요청을 거절한다 */
public record NotificationConditionRequest(String name, String sql, Long universeSourceId) {
}
