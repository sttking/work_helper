package com.daquv.quvi.dto.approval;

/**
 * 한 결과의 Masking Release 상태.
 *
 * @param releasable 지금 새 신청이 받아들여지는가
 * @param refusal    받아들여지지 않는 까닭의 이름({@code ApprovalRefusal}) — releasable 이면 null
 * @param request    그 사람이 그 결과로 낸 가장 최근 신청, 없으면 null
 */
public record ReleaseStatus(boolean releasable, String refusal, ApprovalRequestView request) {
}
