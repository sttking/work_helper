package com.daquv.quviagent.group;

/**
 * SCIM 이 그 IdP group 을 무엇으로 불렀는가 — 저장되는 값이라 이름을 바꾸지 않는다. 없으면(null) SCIM 이 민 적 없는 Group 이다(클레임이 만든 것).
 */
public enum ScimKey {
    /** {@code externalId} 를 보냈다 — 이름이 바뀌어도 IdP 의 값은 그대로다. */
    EXTERNAL_ID,
    /** {@code externalId} 없이 보냈다 — IdP 는 {@code displayName} 으로 부르니 이름이 바뀌면 값도 바뀐다. */
    DISPLAY_NAME,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — IdP 에 {@code externalId} 를 돌려주지 않는다. */
    UNREAD
}
