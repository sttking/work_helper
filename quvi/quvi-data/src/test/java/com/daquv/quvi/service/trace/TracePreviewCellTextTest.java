package com.daquv.quvi.service.trace;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-04, 발화 추적 화면의 결과 미리보기가 천만 이상 금액을 8.4078829179E7 로 보였다.
 *          미리보기 셀의 숫자는 지수 없이 자릿수 그대로 나간다.
 */
class TracePreviewCellTextTest {

    @Test
    void largeDouble_isWrittenWithoutExponent() {
        assertThat(TraceReadService.cellText(8.4078829179E7)).isEqualTo("84078829.179");
        assertThat(TraceReadService.cellText(1.0E7)).isEqualTo("10000000");
    }

    @Test
    void negativeScaleDecimal_isWrittenWithoutExponent() {
        assertThat(TraceReadService.cellText(new BigDecimal("1.141767005E+10"))).isEqualTo("11417670050");
    }

    @Test
    void otherValues_keepTheirText() {
        assertThat(TraceReadService.cellText(123.45)).isEqualTo("123.45");
        assertThat(TraceReadService.cellText(42L)).isEqualTo("42");
        assertThat(TraceReadService.cellText("0104")).isEqualTo("0104");
        assertThat(TraceReadService.cellText(Double.NaN)).isEqualTo("NaN");
    }
}
