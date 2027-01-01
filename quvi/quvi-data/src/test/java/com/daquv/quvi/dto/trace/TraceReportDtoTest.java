package com.daquv.quvi.dto.trace;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 화면이 보고서 줄을 어떻게 말할지 정하는 판정은 quvi-data 가 내려주고, 그 규칙은 여기서 잠긴다.
 */
class TraceReportDtoTest {

    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 10, 1, 9, 0);
    private static final LocalDateTime EDITED = CREATED.plusHours(1);

    @Test
    @DisplayName("만든 턴에서만 만든 뒤 고쳐졌는지가 뜻이 있다 — 다룬 턴은 늘 고쳐진 뒤라 경고하지 않는다")
    void changedSinceSavedOnlyForMadeHere() {
        assertThat(TraceReportDto.of(1L, "t", CREATED, EDITED, true).changedSinceSaved()).isTrue();
        assertThat(TraceReportDto.of(1L, "t", CREATED, CREATED, true).changedSinceSaved()).isFalse();
        assertThat(TraceReportDto.of(1L, "t", CREATED, EDITED, false).changedSinceSaved()).isFalse();
    }
}
