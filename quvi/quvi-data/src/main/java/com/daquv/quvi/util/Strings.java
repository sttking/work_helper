package com.daquv.quvi.util;

/**
 * 빈 입력을 null 로 접는 문자열 헬퍼. 공백 판정은 둘 다 {@link String#isBlank()} — 전각 공백(U+3000)도 공백이다.
 */
public final class Strings {

    private Strings() {}

    // 앞뒤 공백을 남긴다 — 값이 공백까지 의미를 갖는 곳(프롬프트·SQL 조각·식별자 원문)용.
    public static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    // trim() 이 아니라 strip() — trim 은 전각 공백을 남겨 isBlank 판정과 어긋난다.
    public static String stripToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static final String ELLIPSIS = "…";

    /** 끝에 "…" 를 달고도 {@code max} 자(UTF-16 단위) 안이다. null 은 "". */
    public static String clip(String value, int max) {
        return clip(value, max, ELLIPSIS);
    }

    /**
     * 자른 글 끝에 {@code marker} 를 달고도 {@code max} 자(UTF-16 단위) 안이다 — 표지가 한도 안에서 자리를 차지한다.
     * 표지를 담을 자리가 없으면 "". null 은 "".
     */
    public static String clip(String value, int max, String marker) {
        if (value == null) {
            return "";
        }
        if (value.length() <= max) {
            return value;
        }
        int keep = max - marker.length();
        if (keep < 0) {
            return "";
        }
        // 서로게이트 쌍의 앞 절반에서 끊지 않는다.
        if (keep > 0 && Character.isHighSurrogate(value.charAt(keep - 1))) {
            keep--;
        }
        return value.substring(0, keep) + marker;
    }
}
