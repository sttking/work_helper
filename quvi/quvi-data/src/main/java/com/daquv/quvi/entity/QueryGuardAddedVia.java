package com.daquv.quvi.entity;

/**
 * {@link QueryGuardSql} 이 SAFE 에 들어온 경로. SAFE 가 아닌 행에선 의미 없다.
 * 저장값이 상수 이름 그대로다 — 이름을 바꾸면 고객사에 이미 저장된 {@code added_via} 값을 읽지 못한다.
 */
public enum QueryGuardAddedVia {

    /** 야간 실측 승격. */
    NIGHT_PROMOTION,

    /** 운영자 직접 등록. */
    HUMAN_INJECTION
}
