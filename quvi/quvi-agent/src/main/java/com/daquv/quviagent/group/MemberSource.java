package com.daquv.quviagent.group;

/**
 * 구성원 줄을 누가 넣었는가 — 저장되는 값이라 이름을 바꾸지 않는다. quring group 은 DIRECT 줄만, IdP group 은 SCIM·CLAIM 줄만
 * 센다.
 */
public enum MemberSource {
    DIRECT,
    SCIM,
    CLAIM,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 구성원으로 세지 않는다. */
    UNREAD
}
