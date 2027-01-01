package com.daquv.quvi.service.sql.mask;

/**
 * 한 출구에서 한 사람에게 내는 Masking 판정. {@link #ORIGINAL} 은 Masking Exception 으로만 생긴다.
 *
 * <p>{@link #ORIGINAL} 이라도 가린 채 기록된 값은 그대로 가려져 나간다 — 되살릴 원본이 없다.
 */
public enum MaskingView {
    ORIGINAL,
    OPERATOR,
    CUSTOMER;

    public static MaskingView defaultOf(boolean operator) {
        return operator ? OPERATOR : CUSTOMER;
    }

    /**
     * 운영자·일반 사용자 두 판정만 아는 출구가 고를 쪽. {@link #ORIGINAL} 은 운영자 판정으로 내려간다 — 더 가리는 쪽이라
     * 그 출구가 원본을 다룰 줄 몰라도 새지 않는다.
     */
    public boolean operatorVerdict() {
        return this != CUSTOMER;
    }
}
