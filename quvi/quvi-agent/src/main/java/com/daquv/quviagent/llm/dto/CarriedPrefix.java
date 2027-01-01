package com.daquv.quviagent.llm.dto;

/**
 * 다음 요청(같은 turn 의 다음 회차, 이어받은 다음 turn)이 이 요청의 messages 를 어디까지 보낸 그대로 앞머리로 품는가.
 * Anthropic 은 표시한 자리에서만 캐시를 쓰고 읽으므로 claude 계열 요청은 그 끝에 대화 breakpoint 를 단다.
 */
public enum CarriedPrefix {

    /** 다시 읽히지 않는다 — 대화에 breakpoint 를 달지 않는다(쓰기 할증만 붙는다). */
    NONE,

    /**
     * 앞 turn 들에서 이어받은 교환(마지막 assistant 메시지까지)만 품는다 — 이번 교환은 다음 turn 이 다른 모양으로 다시 지어 잇는다.
     */
    EARLIER_TURNS,

    /** 대화 끝까지 품는다. */
    WHOLE
}
