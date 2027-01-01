package com.daquv.quvi.entity;

/** 비정상 조회 탐지 규칙의 갈래. 허용 값은 이 enum 이 진다(DB 에 CHECK 를 걸지 않는다). */
public enum AnomalyRuleType {
    /** 과도한 조회 — 하루 질의 수가 기준값을 넘음. */
    EXCESSIVE,
    /** 비정상 시간대 접근. */
    OFF_HOURS,
    /** 반복 조회 — 같은 질문을 하루에 기준 횟수 이상. */
    REPEAT,
    /** 이상 질의 패턴 — 짧은 시간에 서로 다른 테이블을 다수 훑음. */
    PATTERN
}
