package com.daquv.quvi.entity;

/**
 * custom context의 소유 축 — 이 값이 등록·편집 권한, 개인 토글 종속, 상한, version 축 참여를 전부
 * 정한다. 값을 늘리려면 그 넷을 함께 정해야 한다.
 */
public enum AgentCustomContextOwnerType {
    /** ownerKey = userId. version 축 밖이라 {@code versionId} 가 null 이다. */
    USER,
    /** ownerKey = {@link #UNIVERSE_OWNER_KEY}. 그 Universe 전원에게 실리고 version 축에 앉는다. */
    UNIVERSE;

    /** UNIVERSE 행의 ownerKey. 컬럼이 NOT NULL 이라 sentinel 이 필요하다. */
    public static final String UNIVERSE_OWNER_KEY = "*";
}
