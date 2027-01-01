package com.daquv.quvi.dto.inquirypurpose;

/** Universe 가 조회 목적을 받는 시점 — 값은 저장되고 설정 JSON 으로 오간다. */
public enum InquiryPurposeTiming {
    /** 로그인 때 한 번 고르고 그 접속 내내 쓴다. 기본이다. */
    AT_LOGIN,
    /** 조회마다 고르고 그 조회 하나만 덮는다. */
    AT_EACH_INQUIRY,
    /** 목적 없이 돌고, 나중에 묻은 사람이 선언한다. */
    AFTER_THE_FACT;

    /** 저장된 값을 읽는다 — 비었거나 모르는 값이면 기본이다. */
    public static InquiryPurposeTiming of(String stored) {
        if (stored == null) {
            return AT_LOGIN;
        }
        try {
            return valueOf(stored);
        } catch (IllegalArgumentException e) {
            return AT_LOGIN;
        }
    }
}
