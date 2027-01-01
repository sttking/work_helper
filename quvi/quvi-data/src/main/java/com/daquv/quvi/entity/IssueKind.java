package com.daquv.quvi.entity;

/** Issue 가 무엇을 고치는 일인가. 화면의 분류 칩과 목록 필터가 이 값이다. */
public enum IssueKind {
    SEMANTIC_LAYER,
    GOLD_SQL,
    BUSINESS_REQUEST,
    /** 사용자가 답변에 남긴 신고 — 신고 등록만 만들고, 다른 종류와 서로 바뀌지 않는다. */
    VOC,
    /** 알림 메일의 [응답하기] 로 남긴 응답 — 알림 하나에 하나, 응답은 그 댓글이다. 응답만 열고, 다른 종류와 서로 바뀌지 않는다. */
    QUFEED;

    /** 사람이 초안 카드로 고르거나 바꿔 달 수 있는 종류인가. */
    public boolean pickable() {
        return this != VOC && this != QUFEED;
    }
}
