package com.daquv.quvi.service.sql.mask;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — 미리보기 예시는 저장 형태로 4000 byte(글자 수가 아니라 UTF-8 byte), 빈 행을 뺀 20행, 칸마다
 * 200자까지 받고, 빈 행만 있으면 지움(빈 문자열)이다. 한글은 한 글자가 3 byte 라 글자 수로 세면 상한을 지나 저장 때 실패한다.
 */
class MaskSamplesTest {

    @Test
    void onlyEmptyRowsClearTheSamples() {
        assertThat(MaskSamples.normalize("[{\"note\":\"\",\"value\":\"\",\"expected\":\"\"},{}]")).isEmpty();
        assertThat(MaskSamples.normalize("  ")).isEmpty();
    }

    @Test
    void twentyRowsAreKept_theTwentyFirstIsRefused_andEmptyRowsDoNotCount() {
        String twenty = rows(20);
        assertThat(MaskSamples.normalize(twenty)).contains("\"value\":\"19\"");
        assertThat(MaskSamples.normalize(twenty.replace("[", "[{},"))).isNotEmpty();
        assertThatThrownBy(() -> MaskSamples.normalize(rows(21)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("20");
    }

    @Test
    void aFieldHoldsTwoHundredCharacters() {
        assertThat(MaskSamples.normalize(row("가".repeat(200)))).contains("가".repeat(200));
        assertThatThrownBy(() -> MaskSamples.normalize(row("가".repeat(201))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("200");
    }

    @Test
    void theSizeLimitIsCountedInUtf8Bytes() {
        // 저장 형태: 200자 한글 note 6행(행당 636 byte) + 마지막 행 = 정확히 4000 byte, 글자 수로는 1500자 남짓이다.
        String atLimit = koreanRows("가".repeat(46) + "ab");
        String saved = MaskSamples.normalize(atLimit);
        assertThat(saved.getBytes(StandardCharsets.UTF_8)).hasSize(4000);
        assertThat(saved.length()).isLessThan(2000);

        assertThatThrownBy(() -> MaskSamples.normalize(koreanRows("가".repeat(46) + "abc")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too long");
    }

    @Test
    void anythingButAListOfObjectsIsRefused() {
        assertThatThrownBy(() -> MaskSamples.normalize("{\"note\":\"a\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("list");
        assertThatThrownBy(() -> MaskSamples.normalize("[\"a\"]"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("object");
        assertThatThrownBy(() -> MaskSamples.normalize("[{"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JSON");
    }

    private static String row(String note) {
        return "[{\"note\":\"" + note + "\",\"value\":\"\",\"expected\":\"\"}]";
    }

    private static String rows(int count) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add("{\"note\":\"\",\"value\":\"" + i + "\",\"expected\":\"\"}");
        }
        return "[" + String.join(",", out) + "]";
    }

    private static String koreanRows(String lastNote) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            out.add("{\"note\":\"" + "가".repeat(200) + "\",\"value\":\"\",\"expected\":\"\"}");
        }
        out.add("{\"note\":\"" + lastNote + "\",\"value\":\"\",\"expected\":\"\"}");
        return "[" + String.join(",", out) + "]";
    }
}
