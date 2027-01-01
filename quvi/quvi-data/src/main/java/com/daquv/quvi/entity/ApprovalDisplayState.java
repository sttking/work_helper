package com.daquv.quvi.entity;

/** {@link ApprovalState} 에 만료를 더한 화면의 상태 — 저장하지 않는다. */
public enum ApprovalDisplayState {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELED,
    REVOKED,
    EXPIRED
}
