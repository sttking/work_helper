package com.daquv.quvi.entity;

import java.util.Arrays;
import java.util.Optional;

/**
 * CHARSET_PENALTY 규칙이 막는 문자 집합 — 이름이 규칙의 {@code sets} 설정에 그대로 저장되고 processor 에 그대로 실린다. 이름을
 * 바꾸지 말 것. 집합의 글자는 processor 가 안다.
 */
public enum DecodingCharset {
    /** 한자 전부. */
    HAN,
    /** 간체가 따로 있는 한자. */
    TRADITIONAL,
    /** 번체가 따로 있는 간체 한자. */
    SIMPLIFIED,
    /** 일본어 신자체. */
    SHINJITAI,
    HIRAGANA,
    KATAKANA,
    CYRILLIC;

    public static Optional<DecodingCharset> of(String name) {
        return Arrays.stream(values()).filter(c -> c.name().equals(name)).findFirst();
    }
}
