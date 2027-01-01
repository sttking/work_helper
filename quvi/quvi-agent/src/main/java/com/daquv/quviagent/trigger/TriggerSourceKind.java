package com.daquv.quviagent.trigger;

/** Conversation Trigger 를 일으키는 사건의 종류. 저장된 값이라 이름을 바꾸지 않는다. */
public enum TriggerSourceKind {
    /** 끝난 사람의 턴 — 주인의 것({@link TurnScope#MINE}) 또는 주인의 Universe 의 것({@link TurnScope#UNIVERSE}). */
    TURN_ENDED,
    /** 여섯 칸 cron 의 시각(Asia/Seoul). */
    SCHEDULE,
    /** 밖의 시스템이 호출 key 로 부른 호출. */
    CALL,
    /** 주인이 붙인 MCP Server 가 내는 item. */
    MCP,
    /** 정한 시각 한 번 — 돌고 나면 스스로 꺼진다. */
    ONCE,
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 이 버전은 발화하지 않는다. */
    UNREAD
}
