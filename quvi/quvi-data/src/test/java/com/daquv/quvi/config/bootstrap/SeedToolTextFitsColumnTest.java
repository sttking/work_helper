package com.daquv.quvi.config.bootstrap;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 표준 tool 의 description·parameters 가운데 저장 칸(4000)을 UTF-8 byte 로 넘는 것 = 0.
 *
 * <p>함정: 단위 테스트의 H2 는 글자 수로 재고 Oracle VARCHAR2 는 byte 로 잰다 — '—'·'·'·'→' 같은 글자가 섞이면 H2 에선 들어가고
 * Oracle 배포의 기동 seed 에서 처음 거절된다. 그래서 byte 로 잰다.
 */
class SeedToolTextFitsColumnTest {

    // ToolMain 의 description·parameters 칸 길이
    private static final int COLUMN_BYTES = 4000;

    @Test
    void everyDescriptionAndParametersFitTheColumnInBytes() {
        List<String> over = new ArrayList<>();
        collectOver("description", SeedManifest.readSeededToolDescriptions(), over);
        collectOver("parameters", SeedManifest.readSeededToolParameters(), over);
        assertThat(over).as("저장 칸(%d byte)을 넘는 tool 문장 — 줄인다", COLUMN_BYTES).isEmpty();
    }

    private static void collectOver(String field, Map<String, String> texts, List<String> over) {
        texts.forEach((tool, text) -> {
            int bytes = text == null ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > COLUMN_BYTES) {
                over.add(tool + "." + field + " = " + bytes);
            }
        });
    }
}
