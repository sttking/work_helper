package com.daquv.quvi.entity;

/**
 * 신호의 부호.
 *
 * <p>invariant: 다른 부호는 합산되지 않는다 — 긍정 5·부정 2 는 긍정 3 이 아니다. 세는 쪽은
 * 부호별로 따로 센다.
 *
 * <p>부호 없는 것(신고 등)은 이 enum 의 값이 아니라 {@link SignalEvent} 밖이다.
 */
public enum SignalPolarity {
    POSITIVE,
    NEGATIVE
}
