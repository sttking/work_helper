package com.daquv.quvi.dto.trace;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 요약 창의 값 해석. 이 값이 화면이 말하는 숫자의 범위를 정하므로, 표기와
 * 실제로 센 구간이 어긋나면 그 숫자를 아무도 못 믿는다.
 *   (1) 프리셋 말고 임의 값도 받는다 — 버튼 셋은 자주 쓰는 값일 뿐이다
 *   (2) 상한을 넘으면 거절하지 않고 깎되 <b>표기도 함께</b> 깎는다
 *   (3) 못 읽는 값은 화면을 비우지 않고 기본 창으로 떨어진다 — 오타와 "조용한 10분" 이
 *       같은 빈 화면으로 보이면 안 된다
 *
 * Rule: TR-I15
 */
class TraceWindowTest {

    @Test
    void 프리셋이_아닌_값도_받는다() {
        assertThat(TraceWindow.of("45m").minutes()).isEqualTo(45);
        assertThat(TraceWindow.of("3h").minutes()).isEqualTo(180);
        assertThat(TraceWindow.of("7d").minutes()).isEqualTo(7 * 24 * 60);
    }

    @Test
    void 표기는_입력한_값을_그대로_비춘다() {
        assertThat(TraceWindow.of("45m").wire()).isEqualTo("45m");
        assertThat(TraceWindow.of(" 3H ").wire()).isEqualTo("3h");
    }

    @Test
    void 상한을_넘으면_창과_표기가_함께_깎인다() {
        TraceWindow clamped = TraceWindow.of("999d");

        assertThat(clamped.minutes()).isEqualTo(30 * 24 * 60);
        assertThat(clamped.wire()).isEqualTo("30d");
    }

    @Test
    void 자릿수가_많은_값도_못_읽는_값이_아니라_상한으로_깎인다() {
        TraceWindow clamped = TraceWindow.of("100000m");
        TraceWindow beyondLong = TraceWindow.of("99999999999999999999d");

        assertThat(clamped.minutes()).isEqualTo(30 * 24 * 60);
        assertThat(clamped.wire()).isEqualTo("30d");
        assertThat(beyondLong.minutes()).isEqualTo(30 * 24 * 60);
        assertThat(beyondLong.wire()).isEqualTo("30d");
    }

    @Test
    void 못_읽는_값은_화면을_비우지_않고_기본_창으로_떨어진다() {
        assertThat(TraceWindow.of("지난주")).isEqualTo(TraceWindow.DEFAULT);
        assertThat(TraceWindow.of("")).isEqualTo(TraceWindow.DEFAULT);
        assertThat(TraceWindow.of(null)).isEqualTo(TraceWindow.DEFAULT);
        assertThat(TraceWindow.of("0m")).isEqualTo(TraceWindow.DEFAULT);
    }

    @Test
    void 기본_창은_버튼으로_내는_값_중_가장_짧은_것이다() {
        assertThat(TraceWindow.PRESETS).first().isEqualTo(TraceWindow.DEFAULT.wire());
    }
}
