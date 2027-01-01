package com.daquv.quvi.entity;

/**
 * 실행 관측의 출처. <b>safe pool 진입은 실제 실행 소요시간 관측을 근거로만 이뤄진다</b>는 규칙
 * 의 실효 경계가 이 값 하나로 표현된다 —
 * safe 승격 근거로 쓸 수 있는 것은 {@link #NIGHTLY} 뿐이다.
 */
public enum QueryGuardExecutionSource {

    /** 실사용 트래픽에서 게이트를 통과해 실행됨. 관측일 뿐 승격 근거가 아니다. */
    LIVE,

    /** 야간 cycle 의 격리 실행기가 캡을 걸고 재측정. 승격·강등의 유일한 근거. */
    NIGHTLY,

    /** 운영자가 화면에서 실행해 본 1회(프로브). 등록 전 눈대중을 막는 용도. */
    TRIAL
}
