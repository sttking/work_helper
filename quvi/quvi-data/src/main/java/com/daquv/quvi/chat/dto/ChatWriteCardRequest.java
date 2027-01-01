package com.daquv.quvi.chat.dto;

/**
 * 채팅 확인 카드의 누름 — 카드가 실은 호출 그대로와 그 대화.
 *
 * @param reason 거절할 때 사람이 적은 까닭. 비우면 null
 */
public record ChatWriteCardRequest(String sessionId, String kind, String sql, String endpointId, Long pendingSince,
                                   String reason) {
}
