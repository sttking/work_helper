package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.entity.MaskFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Purpose: property — 운영자가 적은 정규식이 파국적으로 역추적해도 값 하나를 가리는 데 1초 안에 끝나고,
 * 끊긴 값은 전부 가려진다. 이 정규식은 결과의 모든 셀을 지나므로 셀 하나가 멈추면 결과 전체가 멈춘다.
 */
@Isolated
class MaskFormatRegexBudgetTest {

    @Test
    void catastrophicBacktrackingIsCutOffAndTheValueIsFullyMasked() {
        MaskFormat evil = MaskFormat.parse(
                "{\"type\":\"REGEX\",\"steps\":[{\"find\":\"^(a+)+$\",\"replace\":\"*\"}],\"separators\":\"COUNT\"}");
        String input = "a".repeat(40) + "!";

        MaskFormat.Applied applied = assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> evil.applyDetailed(input));

        assertThat(applied.text()).isEqualTo("***");
        assertThat(applied.fellBack()).isTrue();
    }
}
