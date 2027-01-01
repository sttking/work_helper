package com.daquv.quvi.service.approval;

/** 바깥 승인 방식의 신청이 저장됐다 — 그 transaction 이 커밋된 뒤에만 {@link ExternalApprovalForwarder} 가 바깥으로 보낸다. */
public record ExternalApprovalRequested(Long requestId) {
}
