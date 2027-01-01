package com.daquv.quvi.dto.inquirypurpose;

import com.daquv.quvi.entity.InquiryPurposeChoice;

import java.time.LocalDateTime;

/**
 * 고른 기록 한 줄. {@code attributeName}·{@code reasonAttributeName} 은 고른 직후의 응답에만 실린다 — web_quvi 가 이 이름으로
 * 다음 요청들에 목적을 싣는다. {@code declared} 는 나중에 선언한 응답에만 실린다 — 그 선언이 덮은 조회의 수.
 */
public record InquiryPurposeChoiceDto(Long id, String userId, String code, String name, String reason, String channel,
                                      String clientIp, LocalDateTime chosenAt, Long questionCount,
                                      LocalDateTime lastQuestionAt, String attributeName, String reasonAttributeName,
                                      Integer declared) {

    public static InquiryPurposeChoiceDto of(InquiryPurposeChoice c, Long questionCount, LocalDateTime lastQuestionAt) {
        return new InquiryPurposeChoiceDto(c.getId(), c.getUserId(), c.getPurposeCode(), c.getPurposeName(),
                c.getReason(), c.getChannel(), c.getClientIp(), c.getChosenAt(), questionCount, lastQuestionAt,
                null, null, null);
    }

    public InquiryPurposeChoiceDto withAttributes(InquiryPurposePolicy policy) {
        return new InquiryPurposeChoiceDto(id, userId, code, name, reason, channel, clientIp, chosenAt, questionCount,
                lastQuestionAt, policy.attributeName(), policy.reasonAttributeName(), declared);
    }

    public InquiryPurposeChoiceDto withDeclared(int count) {
        return new InquiryPurposeChoiceDto(id, userId, code, name, reason, channel, clientIp, chosenAt, questionCount,
                lastQuestionAt, attributeName, reasonAttributeName, count);
    }
}
