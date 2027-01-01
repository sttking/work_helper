package com.daquv.quviagent.group;

/** Group 이 어디서 왔는가 — 저장되는 값이라 이름을 바꾸지 않는다. */
public enum GroupSource {
    /** quring 안에서 Access Admin 이나 첫 기동이 만든 것 — 직접 구성원과 가입 조건을 갖는다. */
    QURING,
    /** 고객사의 IdP 가 준 것 — 이름과 구성원은 IdP 만 바꾼다. */
    IDP,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 이 버전은 그 Group 을 바꾸지 않는다. */
    UNREAD
}
