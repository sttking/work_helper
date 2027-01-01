package com.daquv.quviagent.market;

/** 마켓의 두 탭 — 한 탭의 이름은 그 탭 안에서만 하나다. */
public enum MarketKind {
    APP, SKILL,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 목록에 내지 않는다. */
    UNREAD
}
