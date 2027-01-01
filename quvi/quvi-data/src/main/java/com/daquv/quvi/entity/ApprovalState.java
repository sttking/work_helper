package com.daquv.quvi.entity;

/** 저장하는 상태. 만료는 저장하지 않는다 — 읽을 때 시계로 잰다({@link ApprovalRequest#displayState}). */
public enum ApprovalState {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELED,
    REVOKED
}
