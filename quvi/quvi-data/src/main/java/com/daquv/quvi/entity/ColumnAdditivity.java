package com.daquv.quvi.entity;

import java.util.Locale;

/**
 * 그 값을 어느 축으로 합해도 되는가. null(미선언)은 "합해도 된다" 가 아니라 "판정할 수 없다" 다 —
 * 읽는 쪽이 미선언을 ADDITIVE 로 접으면 아무도 저작하지 않은 카탈로그가 전부 합산 가능으로 읽힌다.
 *
 * <p>⚠️ 질의 경로(프롬프트·스키마 카탈로그·SQL 조립)에 소비자를 두지 않는다 — 두는 순간 역할 사전
 * 분류가 된다.
 */
public enum ColumnAdditivity {
    /** 어느 축으로 합해도 성립 — 매출·수량·건수. */
    ADDITIVE,
    /** 시점 값이라 시간 축으로는 합할 수 없음 — 잔액·재고·인원수. */
    SEMI_ADDITIVE,
    /** 어느 축으로도 합할 수 없음 — 비율·구성비·증감률·중앙값. */
    NON_ADDITIVE;

    /** 빈 값은 미선언(null). 모르는 값은 던진다 — 조용히 미선언으로 접으면 오타가 저작 누락으로 보인다. */
    public static ColumnAdditivity parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
