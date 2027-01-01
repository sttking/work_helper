package com.daquv.quvi.entity;

/** 저장된 Conversation Trigger 실행 행의 마지막 결과 — 값은 배포에 저장돼 있어 이름을 바꾸지 않는다. */
public enum ConversationTriggerResult {
    RUNNING, COMPLETED, FAILED, SKIPPED, UNKNOWN
}
