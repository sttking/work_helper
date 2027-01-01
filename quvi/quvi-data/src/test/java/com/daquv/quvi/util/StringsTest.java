package com.daquv.quvi.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 흩어져 있던 사본들을 대신하는 헬퍼의 입출력. blankToNull 은 공백을 보존하고,
 * stripToNull 은 isBlank 와 같은 공백 집합(전각 공백 포함)으로 걷는다. clip 은 표지를 포함해 max 를 넘지 않는다.
 */
class StringsTest {

    @Test
    void blankToNull_foldsBlankAndKeepsSurroundingWhitespace() {
        assertThat(Strings.blankToNull(null)).isNull();
        assertThat(Strings.blankToNull("")).isNull();
        assertThat(Strings.blankToNull(" \t\n")).isNull();
        assertThat(Strings.blankToNull("　")).isNull();
        assertThat(Strings.blankToNull("  a b  ")).isEqualTo("  a b  ");
    }

    @Test
    void stripToNull_foldsBlankAndStripsUnicodeWhitespace() {
        assertThat(Strings.stripToNull(null)).isNull();
        assertThat(Strings.stripToNull("")).isNull();
        assertThat(Strings.stripToNull(" \t\n")).isNull();
        assertThat(Strings.stripToNull("　")).isNull();
        assertThat(Strings.stripToNull("  a b  ")).isEqualTo("a b");
        assertThat(Strings.stripToNull("　a　")).isEqualTo("a");
    }

    @Test
    void clip_isNullSafeAndKeepsShortValues() {
        assertThat(Strings.clip(null, 5)).isEmpty();
        assertThat(Strings.clip("abcde", 5)).isEqualTo("abcde");
        assertThat(Strings.clip("", 0)).isEmpty();
    }

    @Test
    void clip_resultIncludingMarkerNeverExceedsMax() {
        assertThat(Strings.clip("abcdefgh", 5)).isEqualTo("abcd…");
        assertThat(Strings.clip("abcdefgh", 1)).isEqualTo("…");
        assertThat(Strings.clip("abcdefgh", 0)).isEmpty();
        assertThat(Strings.clip("abcdefgh", -3)).isEmpty();
        assertThat(Strings.clip("abcdefghij", 6, "..")).isEqualTo("abcd..");
        assertThat(Strings.clip("abcdefgh", 1, "..")).isEmpty();
    }

    @Test
    void clip_doesNotSplitSurrogatePair() {
        String s = "ab\uD83D\uDE00cd";
        // keep=3 은 이모지의 앞 절반에서 끝난다 — 쌍을 통째로 뺀다.
        assertThat(Strings.clip(s, 4)).isEqualTo("ab…");
        assertThat(Strings.clip(s, 5)).isEqualTo("ab\uD83D\uDE00…");
    }
}
