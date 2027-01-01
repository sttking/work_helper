package com.daquv.quvi.entity;

/**
 * 색인 실패의 종류 — 다시 쓰는 시기가 종류로 갈린다. 같은 실패를 매 정합 되풀이하면 LLM 호출과 고객 DB 읽기를 헛되이 쓴다.
 */
public enum DocumentIndexFailure {
    /** LLM 호출·고객 DB 읽기의 일시 오류. 간격을 늘려 가며 다시 쓴다. */
    TRANSIENT,
    /** LLM 이 답했지만 항목으로 읽지 못했다. 몇 번 더 쓰고, 그 뒤엔 본문이 바뀔 때만 쓴다. */
    UNREADABLE_ANSWER,
    /** 문서가 출력 계약을 어긴다(Document Key 중복 등). 문장이 바뀔 때까지 쓰지 않는다. */
    CONTRACT,
    /** 담당자의 LLM 설정이나 Document Indexer node 가 없다. 그 문장의 이번 정합을 멈춘다. */
    SETUP
}
