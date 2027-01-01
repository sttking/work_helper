package com.daquv.quvi.dto.inquirypurpose;

import java.time.LocalDateTime;

/**
 * 선언 없이 받은 조회 하나. {@code key} 는 선언 요청이 가리키는 값이다 — 질문 turn 은 {@code Q:<workflowId>}, 질문이 아닌 조회는
 * {@code I:<id>}. {@code kind} 는 {@code QUESTION}·{@code EXECUTE_SQL}·{@code DOWNLOAD}, {@code preview} 는 질문의 앞 200자,
 * {@code fileFormat} 은 내려받기에만 있고, {@code userId} 는 기록을 읽는 쪽에만 채운다.
 */
public record InquiryPurposeUndeclaredDto(String key, String kind, String workflowId, LocalDateTime occurredAt,
                                          String preview, String fileFormat, String userId) {
}
