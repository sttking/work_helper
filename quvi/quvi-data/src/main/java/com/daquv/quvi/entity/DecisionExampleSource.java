package com.daquv.quvi.entity;

/** Training Example 이 어디서 왔나. 이름이 DB 에 저장된다. */
public enum DecisionExampleSource {
    TRACE,
    MANUAL,
    /** Eval Case 의 Gold SQL 이 읽은 테이블로 답을 정해 가져온 것 — 답은 Eval Case 를 쓴 사람이 정한 것이다. */
    TESTCASE,
    /** 운영 중 head 가 판정한 turn 에서 선택지마다 무작위로 뽑은 것 — head 의 운영 정확도를 재는 표본이다. */
    SAMPLE
}
