package com.daquv.quviagent.account;

/** 역할이 어디서 왔나 — IdP 출처는 로그인마다 IdP 역할 매핑으로 통째로 갈린다. */
enum RoleSource {
    DIRECT,
    IDP,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 그 보유를 바꾸지 않는다. */
    UNREAD
}
