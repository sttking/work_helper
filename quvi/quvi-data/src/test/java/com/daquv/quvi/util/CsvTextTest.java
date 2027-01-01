package com.daquv.quvi.util;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 같은 CSV 를 UTF-8·UTF-8 BOM·MS949 중 어느 것으로 저장해 올려도 같은 문자열로 읽힌다는
 * 입출력 계약. 확장 완성형(똠·햏)은 EUC-KR 로 읽으면 깨지므로 MS949 판별이 느슨해지면 여기서 드러난다.
 */
class CsvTextTest {

    private static final String CSV = "이름,비고\n똠방각하,햏\n";

    @Test
    @DisplayName("UTF-8 · UTF-8 BOM · MS949 바이트가 같은 문자열로 읽힌다")
    void sameTextWhateverTheEncoding() throws Exception {
        byte[] utf8 = CSV.getBytes(StandardCharsets.UTF_8);
        byte[] utf8Bom = ("﻿" + CSV).getBytes(StandardCharsets.UTF_8);
        byte[] ms949 = CSV.getBytes(Charset.forName("MS949"));

        assertThat(CsvText.decode(utf8)).isEqualTo(CSV);
        assertThat(CsvText.decode(utf8Bom)).isEqualTo(CSV);
        assertThat(CsvText.decode(ms949)).isEqualTo(CSV);
    }
}
