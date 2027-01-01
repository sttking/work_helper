package com.daquv.quvi.entity;

/** 탐지를 낸 쪽. 허용 값은 이 enum 이 진다(DB 에 CHECK 를 걸지 않는다). */
public enum AnomalyDetectedBy {
    /** 규칙 점검 — 건수·시간대·지문·테이블 수를 센 것. */
    RULE,
    /** Prospector — turn 을 읽고 ReportAnomaly 로 남긴 것. */
    REVIEW
}
