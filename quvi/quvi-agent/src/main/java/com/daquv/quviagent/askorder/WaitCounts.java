package com.daquv.quviagent.askorder;

/** 한 단계가 기다리는 시간을 무엇으로 세는가 — 저장되는 값이라 이름을 바꾸지 않는다. */
public enum WaitCounts {
    /** 밤낮과 쉬는 날을 가리지 않는다. */
    ALWAYS,
    /** 그 Ask Order 의 근무 시간만. */
    WORK,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 이 버전은 그 Ask Order 를 바꾸지 않는다. */
    UNREAD
}
