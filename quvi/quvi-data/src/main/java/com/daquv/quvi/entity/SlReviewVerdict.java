package com.daquv.quvi.entity;

/** PR 검토 판정. */
public enum SlReviewVerdict {
    APPROVED,
    /** 고쳐서 다시 올리라는 판정 — 남아 있는 동안 merge 를 막는다. */
    CHANGES_REQUESTED,
    /**
     * Semantic Layer Maintainer 가 남의 PR 을 merge 하지 않고 닫은 판정 — PR 을 끝내는 것이라 검토 표면으로는 받지
     * 않는다. 제안자가 branch 를 다시 열어 PR 을 새로 올려도 변경 요청처럼 남아, 닫은 사람이 새 판정을 남길 때까지
     * merge 를 막는다.
     */
    DECLINED
}
