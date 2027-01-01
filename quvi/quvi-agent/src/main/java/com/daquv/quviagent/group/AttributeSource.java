package com.daquv.quviagent.group;

/** 지닌 Request Attribute 를 누가 주었는가 — 한 이름에 둘이 있으면 IDP 의 것이 선다. 저장되는 값이라 이름을 바꾸지 않는다. */
public enum AttributeSource {
    IDP,
    ADMIN,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — Access Admin 이 정한 것으로 치지도, IdP 가 준 것으로 치지도 않는다. */
    UNREAD
}
