package com.daquv.quvi.service.sl.drift;

/** DB Source 한 곳의 마지막 읽기. READ 가 아니면 그 DB Source 의 표시는 판정하지 않는다(있던 그대로 둔다). */
public enum DriftReadResult {
    READ,
    /** table 목록을 읽다 실패했다 — 이유가 함께 남는다. */
    FAILED,
    /** 목록이 비었다 — "모두 지워짐" 으로 읽지 않는다. */
    EMPTY,
    /** 더는 쓰지 않는다 — 전에 저장된 마지막 읽기가 이 값을 지녀서, 지우면 그 Universe 의 상태를 읽지 못한다. */
    UNSUPPORTED
}
