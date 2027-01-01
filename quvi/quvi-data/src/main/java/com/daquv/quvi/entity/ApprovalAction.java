package com.daquv.quvi.entity;

/** 승인이 필요한 동작 — 제품이 목록에 올린 것만 있다. 새 동작은 값을 더하는 것이지 새 틀이 아니다. */
public enum ApprovalAction {
    /** Masking 으로 가려진 자기 결과의 행을 승인받은 기간 동안 본다. */
    MASKING_RELEASE
}
