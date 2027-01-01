package com.daquv.quvi.dto.nl2sql;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * nl2sql 응답의 HITL 상태. wire 값은 vendor 중립 표준인 A2A v1.0 {@code TaskState} 표기다.
 */
public enum Nl2sqlStatus {

    COMPLETED("TASK_STATE_COMPLETED"),

    /** AskUserQuestion 으로 되묻는 중 — {@code text} 가 되묻는 글이고 {@code questions} 가 그 구조다. */
    INPUT_REQUIRED("TASK_STATE_INPUT_REQUIRED"),

    FAILED("TASK_STATE_FAILED"),

    /** 협조적 취소(stop)로 끝남 — 에러가 아닌 정규 종단. */
    CANCELLED("TASK_STATE_CANCELED");

    private final String wire;

    Nl2sqlStatus(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }
}
