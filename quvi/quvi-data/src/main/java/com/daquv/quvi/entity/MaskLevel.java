package com.daquv.quvi.entity;

import java.util.Locale;

/**
 * 이 컬럼의 값을 <b>누구에게</b> 가리는가.
 *
 * <p>agent 는 어느 단계에서도 원본을 본다 — 가려진 값으로는 합계도 해석도 후속 질문도 성립하지 않는다.
 * 그래서 이 축은 접근 통제가 아니다: 값을 알 수 없게 하려면 Access Rule {@code column} 을 쓴다.
 */
public enum MaskLevel {

    NONE,

    /**
     * 운영자가 아닌 사람에게만 가린다 — 운영자(Universe Admin·System Admin)는 원본을 본다. 값은 원본으로 저장하고
     * 사람에게 나가는 출구에서 열람자의 역할을 보고 가린다. 저장물을 건드리지 않으므로 at-rest 키가 필요 없다.
     */
    HIDE_FROM_USERS,

    /**
     * 사람에게 나가는 화면(결과 표·답변·미리보기·보고서·eval 화면)에서는 운영자에게도 가린다. 남는 기록
     * (저장된 결과·trace·로그)은 원본이라 운영자가 Trace 로 진단할 때는 원본을 본다 — at-rest 키가 필요 없다.
     */
    HIDE_ON_SCREENS,

    /**
     * 화면·trace·로그 어디서도 사람은 원본을 못 본다. 남는 기록은 적는 시점에 가리거나 암호화한다 —
     * 그래서 at-rest 키가 있는 배포에서만 켤 수 있다.
     */
    HIDE_FROM_EVERYONE;

    /** 저장된 이름 → 값. null·빈 문자열은 {@link #NONE}, 모르는 이름은 가장 센 단계다(모르면 더 가린다). */
    public static MaskLevel of(String name) {
        if (name == null || name.isBlank()) {
            return NONE;
        }
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return HIDE_FROM_EVERYONE;
        }
    }

    /** 남는 기록(결과 저장분·trace·로그)을 적는 시점에 처리해야 하는 단계인가. */
    public boolean masksRecords() {
        return this == HIDE_FROM_EVERYONE;
    }

    /** 운영자에게 나가는 화면에서 가려야 하는 단계인가 — {@link #masksRecords} 를 포함한다. */
    public boolean masksOperatorScreens() {
        return this == HIDE_FROM_EVERYONE || this == HIDE_ON_SCREENS;
    }

    /** 일반 사용자에게 나가는 출구에서 가려야 하는 단계인가 — {@link #masksOperatorScreens} 를 포함한다. */
    public boolean masksForUsers() {
        return this != NONE;
    }
}
