package com.daquv.quviagent.trigger;

/** {@link TriggerSourceKind#TURN_ENDED} 가 읽는 턴의 범위. 저장된 값이라 이름을 바꾸지 않는다. */
public enum TurnScope {
    MINE,
    UNIVERSE,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 이 버전은 발화하지 않는다. */
    UNREAD
}
