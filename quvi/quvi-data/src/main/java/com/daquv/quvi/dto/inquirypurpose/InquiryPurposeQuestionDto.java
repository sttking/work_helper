package com.daquv.quvi.dto.inquirypurpose;

import java.time.LocalDateTime;

/** 고른 기록 아래에서 물은 최상위 turn 하나. {@code question} 은 앞 200자다. */
public record InquiryPurposeQuestionDto(Long choiceId, String workflowId, LocalDateTime startedAt, String status,
                                        String question) {
}
