package com.daquv.quviagent.askorder;

/** 누구의 에이전트가 그 Ask Order 로 물을 수 있는가 — 저장되는 값이라 이름을 바꾸지 않는다. */
enum AskerKind {
    EVERYONE,
    /** Group 하나의 구성원. 그 Group 이 없어지면 아무도 묻지 못한다. */
    GROUP,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 아무도 묻지 못하고, 이 버전은 그 Ask Order 를 바꾸지 않는다. */
    UNREAD
}
