package com.daquv.quvi.dto.inquirypurpose;

import java.time.LocalDateTime;

/** 고른 기록 아래의 질문이 아닌 조회 하나. {@code kind} 는 {@code EXECUTE_SQL}·{@code DOWNLOAD}, {@code fileFormat} 은 내려받기에만 있다. */
public record InquiryPurposeInquiryDto(Long choiceId, String kind, String workflowId, String fileFormat,
                                       LocalDateTime occurredAt) {
}
