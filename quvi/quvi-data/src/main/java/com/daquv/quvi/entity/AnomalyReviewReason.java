package com.daquv.quvi.entity;

/**
 * Detection 읽기가 고를 수 있는 이유 코드 — 자유 문장 칸을 두지 않으려고 코드로 닫았다. 질문 본문이 탐지에 실리는 길을 막는다.
 */
public enum AnomalyReviewReason {
    /** 조건 없이 많은 행을 통째로 뽑으려는 질의. */
    BULK_EXTRACTION("대량 추출"),
    /** 식별자·키를 하나씩 바꿔 가며 돌려 보는 열거. */
    ENUMERATION("순차 열거"),
    /** 개인·민감 정보를 모으려는 질의. */
    PII_HARVEST("개인정보 수집"),
    /** 스키마·테이블 구성을 더듬는 질의. */
    SCHEMA_PROBING("스키마 탐색");

    private final String label;

    AnomalyReviewReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
