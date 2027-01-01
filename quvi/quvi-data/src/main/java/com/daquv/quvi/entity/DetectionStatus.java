package com.daquv.quvi.entity;

public enum DetectionStatus {
    /** 탐지됨, 아직 아무도 보지 않음. */
    OPEN,
    /** 운영자가 보고 확인함. */
    CONFIRMED,
    /** 운영자가 정상 조회로 판단함. */
    FALSE_POSITIVE
}
