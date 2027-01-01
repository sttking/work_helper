package com.daquv.quvi.util;

import java.util.Locale;

/**
 * 사람이 친 검색어를 LIKE 패턴으로 — {@code %}·{@code _} 는 와일드카드가 아니라 글자 그대로 찾힌다.
 *
 * <p>함정: 이 class 가 만든 패턴을 받는 {@code LIKE} 에는 반드시 {@link #ESCAPE} 를 붙인다. 빠지면 {@code !} 가
 * 글자로 읽혀 {@code sales_order} 가 아무것도 못 찾는다.
 */
public final class LikePatterns {

    // 이스케이프 문자가 '\' 가 아닌 것은 MySQL 이 문자열 리터럴 안의 '\' 를 또 이스케이프로 읽어서다.
    public static final String ESCAPE = " ESCAPE '!'";

    private LikePatterns() {
    }

    /** 앞뒤 공백을 떼고 {@link Locale#ROOT} 로 접은 부분 일치 — 받는 쪽 열도 {@code LOWER(...)} 로 접어야 맞는다. */
    public static String containsLower(String term) {
        String q = term == null ? "" : term.strip().toLowerCase(Locale.ROOT);
        return "%" + escape(q) + "%";
    }

    /** 앞뒤 공백을 떼고 대소문자를 그대로 둔 앞부분 일치. */
    public static String startsWith(String term) {
        return escape(term == null ? "" : term.strip()) + "%";
    }

    /** 공백도 접지도 않고 글자 그대로의 앞부분 일치 — 저장된 키를 앞부분으로 찾는 자리용. */
    public static String keyPrefix(String key) {
        return escape(key) + "%";
    }

    private static String escape(String s) {
        return s.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
