package com.daquv.quvi.entity;

public enum ReportRowsMarkState {
    /** 실행이 흘리는 중인 칸 — 저장이 옮겨 가면 표시도 사라진다. 묵으면 저장되지 못한 것이다. */
    OPEN,
    /** 아무도 가리키지 않는 칸 — 바로 거둔다. */
    DROP
}
