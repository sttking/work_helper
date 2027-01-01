package com.daquv.quvi.chat.entity;

/**
 * 신고가 누구의 말을 기다리는가. 닫힌 상태는 없다 — 마지막으로 말한 쪽이 있을 뿐이다.
 */
public enum ChatVocStatus {
    /** 미답변 큐 — 아직 아무도 답하지 않았거나, 답변 뒤에 신고자가 이어 말했다. */
    WAITING_OPERATOR,
    /** 운영자가 마지막으로 말했다. 신고자가 이어 말하면 다시 {@link #WAITING_OPERATOR} 다. */
    ANSWERED
}
