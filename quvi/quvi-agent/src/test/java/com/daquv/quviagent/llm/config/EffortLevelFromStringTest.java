package com.daquv.quviagent.llm.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * Purpose: incident — 2026-10-29 (#2551) 저장된 effort 의 앞뒤 공백·허용 목록 밖 값이 모든 provider 요청 조립에서
 * 값 없는 "No enum constant" 로 깨져 어느 설정이 원인인지 알 수 없었다.
 */
class EffortLevelFromStringTest {

    @Test
    void storedValueWithSurroundingWhitespaceIsAccepted() {
        assertThat(EffortLevel.fromString(" high ")).isEqualTo(EffortLevel.HIGH);
        assertThat(EffortLevel.fromString("Low\n")).isEqualTo(EffortLevel.LOW);
    }

    @Test
    void blankMeansProviderDefault() {
        assertThat(EffortLevel.fromString(null)).isNull();
        assertThat(EffortLevel.fromString("  ")).isNull();
    }

    @Test
    void unsupportedValueNamesTheValue() {
        assertThatThrownBy(() -> EffortLevel.fromString("hihg"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'hihg'")
                .hasMessageContaining("none, low, medium, high");
    }
}
