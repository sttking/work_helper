package com.daquv.quvi.dto.approval;

import java.time.LocalDateTime;

/**
 * @param state        저장된 상태
 * @param displayState 저장된 상태에 만료(EXPIRED)를 얹은 것 — 사람이 보는 쪽은 이것이다
 * @param decidedBy    결정한 사람 — 바깥 승인이면 그 시스템이 자기를 부른 이름이다
 */
public record ApprovalRequestView(Long id, String action, String state, String displayState, String source,
                                  String workflowId, int itemIndex, int requestedDays, String reason,
                                  String decisionNote, String requesterUserId, String requesterNm,
                                  LocalDateTime createdAt, LocalDateTime decidedAt, String decidedBy,
                                  LocalDateTime permitUntil, String externalRef) {
}
