package com.daquv.quvi.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 저장·비교되는 키라서 UTF-8 · 소문자 hex 출력이 바뀌면 저장된 값과 소리 없이
 * 어긋난다. 순수 input→output.
 */
class HashesTest {

    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    @DisplayName("sha256Hex 는 UTF-8 바이트의 SHA-256 을 소문자 hex 64자로 돌려준다")
    void fullDigest() {
        assertThat(Hashes.sha256Hex("abc")).isEqualTo(ABC);
        assertThat(Hashes.sha256Hex("한글")).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    @DisplayName("앞 byte 변형은 전체 hex 의 앞 2 * bytes 자와 같다")
    void prefixDigest() {
        assertThat(Hashes.sha256Hex("abc", 8)).isEqualTo(ABC.substring(0, 16));
        assertThat(Hashes.sha256Hex("abc", 32)).isEqualTo(ABC);
    }
}
