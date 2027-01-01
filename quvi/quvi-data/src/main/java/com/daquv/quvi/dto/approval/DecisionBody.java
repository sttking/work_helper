package com.daquv.quvi.dto.approval;

/** @param days 결정이 정하는 기간 — 없으면 신청한 기간이다. 어느 쪽이든 Approval Rule 의 상한을 넘지 않는다 */
public record DecisionBody(Integer days, String note) {
}
