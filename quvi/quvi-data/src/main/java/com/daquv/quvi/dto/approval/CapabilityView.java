package com.daquv.quvi.dto.approval;

/**
 * 설정 ▸ 내 것의 해제 요청 줄을 세울지 가르는 사실들. {@code canRequest} 는 그 사람의 Universe 가 신청을 받는지,
 * {@code hasRequested} 는 그 사람이 낸 신청이 하나라도 남아 있는지다.
 */
public record CapabilityView(boolean canDecide, boolean canRequest, boolean hasRequested) {
}
