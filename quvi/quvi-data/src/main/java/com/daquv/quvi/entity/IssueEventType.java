package com.daquv.quvi.entity;

/** Issue 타임라인 한 줄의 종류. COMMENTED·ANSWERED·VOC_ANSWERED·VOC_REPLIED 만 본문(text store)을 갖고, 나머지는 짧은 값을 detail 에 둔다. */
public enum IssueEventType {
    CREATED,
    COMMENTED,
    ASSIGNED,
    DUE_CHANGED,
    KIND_CHANGED,
    TITLE_CHANGED,
    LINKED,
    UNLINKED,
    CLOSED,
    REOPENED,
    /** 질문에 답했다 — detail 은 고른 선택지, 본문은 자유 답이다. */
    ANSWERED,
    /** 운영자가 신고자에게 답했다 — 신고자 화면에 보이는 줄은 이것과 {@link #VOC_REPLIED} 뿐이다. */
    VOC_ANSWERED,
    /** 신고자가 이어 말했다 — actor 는 신고자다. */
    VOC_REPLIED;

    public boolean hasBody() {
        return this == COMMENTED || this == ANSWERED || this == VOC_ANSWERED || this == VOC_REPLIED;
    }
}
