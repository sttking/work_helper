package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>케이스가 비운 채점 항목은 전역 설정으로 해소되고, 지정한 항목은 전역이
 *          바뀌어도 움직이지 않는다.</b> 저장 경로가 null 을 기본값으로 바꾸지 않는 것(=케이스가
 *          NULL 을 들 수 있는 것)이 이 해소의 전제이며, 이 해소가 없으면 그 NULL 은 그냥 빈 값이 된다.
 *
 * Rule: SE-A3, SE-C2, SE-I4, TI-I61
 */
class EvalComparisonServiceEvalOptionsFallbackTest {

    private static final EvalOptions GLOBAL = EvalOptions.builder()
            .ignoreRowOrder(false)
            .ignoreColumnOrder(false)
            .allowExtraColumn(false)
            .tolerance(0.25)
            .build();

    @Test
    @DisplayName("케이스 값이 전부 null 이면 4항목이 전역값으로 해소된다")
    void allNull_resolvesToGlobal() {
        EvalOptions out = EvalComparisonJudge.buildEvalOptions(
                null, null, null, null, null, null, null, GLOBAL);

        assertThat(out.isIgnoreRowOrder()).isFalse();
        assertThat(out.isIgnoreColumnOrder()).isFalse();
        assertThat(out.isAllowExtraColumn()).isFalse();
        assertThat(out.getTolerance()).isEqualTo(0.25);
    }

    @Test
    @DisplayName("케이스가 지정한 항목은 전역을 덮는다 — 항목 단위로 갈린다")
    void perItemOverride_beatsGlobal() {
        // tolerance 만 케이스가 지정 — 나머지 셋은 여전히 전역을 따른다
        EvalOptions out = EvalComparisonJudge.buildEvalOptions(
                null, null, null, true, null, null, 0.0, GLOBAL);

        assertThat(out.getTolerance()).isEqualTo(0.0);
        assertThat(out.isAllowExtraColumn()).isTrue();
        assertThat(out.isIgnoreRowOrder()).isFalse();
        assertThat(out.isIgnoreColumnOrder()).isFalse();
    }

    @Test
    @DisplayName("전역이 없으면(설정 미구성) 내장 기본값으로 떨어진다")
    void noGlobal_fallsBackToBuiltInDefaults() {
        EvalOptions out = EvalComparisonJudge.buildEvalOptions(
                null, null, null, null, null, null, null, null);

        assertThat(out.isIgnoreRowOrder()).isTrue();
        assertThat(out.isIgnoreColumnOrder()).isTrue();
        assertThat(out.isAllowExtraColumn()).isTrue();
        // 제품 기본은 숫자 하나가 아니라 gold 의 열 종류가 정한다 — 비면 null 로 남는다.
        assertThat(out.getTolerance()).isNull();
    }

    @Test
    @DisplayName("전역도 케이스도 비면 EvalOptions 가 정한 기본값과 같다 — 기본값이 서비스에 한 번 더 적혀 있지 않다")
    void noGlobalAndNoCase_equalsTheDefaultsTheOptionsClassOwns() {
        EvalOptions out = EvalComparisonJudge.buildEvalOptions(null, null, null, null, null, null, null, null);

        assertThat(out.isIgnoreRowOrder()).isEqualTo(EvalOptions.DEFAULTS.isIgnoreRowOrder());
        assertThat(out.isIgnoreColumnOrder()).isEqualTo(EvalOptions.DEFAULTS.isIgnoreColumnOrder());
        assertThat(out.isAllowExtraColumn()).isEqualTo(EvalOptions.DEFAULTS.isAllowExtraColumn());
        assertThat(out.getTolerance()).isEqualTo(EvalOptions.DEFAULTS.getTolerance());
    }

    @Test
    @DisplayName("allowWiderRange 는 케이스 → 전역 순으로 해소되고, 둘 다 비면 기본값 없이 null 이다")
    void allowWiderRange_hasNoBuiltInDefault() {
        EvalOptions global = EvalOptions.builder().allowWiderRange(true).build();

        assertThat(EvalComparisonJudge.buildEvalOptions(null, null, null, null, null, null, null, global)
                .getAllowWiderRange()).isTrue();
        assertThat(EvalComparisonJudge.buildEvalOptions(null, null, null, null, false, null, null, global)
                .getAllowWiderRange()).isFalse();
        // null 이 곧 "Range 로 남는다" — 기본값을 채우면 정한 사람이 없는 케이스가 정해 둔 것이 된다
        assertThat(EvalComparisonJudge.buildEvalOptions(null, null, null, null, null, null, null, GLOBAL)
                .getAllowWiderRange()).isNull();
        assertThat(EvalComparisonJudge.buildEvalOptions(null, null, null, null, null, null, null, null)
                .getAllowWiderRange()).isNull();
    }

    @Test
    @DisplayName("codeLabelEquivalent 는 케이스 → 전역 순으로 해소되고, 둘 다 비면 null(끔)이다")
    void codeLabelEquivalent_caseThenGlobalThenOff() {
        EvalOptions global = EvalOptions.builder().codeLabelEquivalent(true).build();

        assertThat(EvalComparisonJudge.buildEvalOptions(null, null, null, null, null, null, null, global)
                .getCodeLabelEquivalent()).isTrue();
        assertThat(EvalComparisonJudge.buildEvalOptions(null, null, null, null, null, false, null, global)
                .getCodeLabelEquivalent()).isFalse();
        assertThat(EvalComparisonJudge.buildEvalOptions(null, null, null, null, null, null, null, GLOBAL)
                .getCodeLabelEquivalent()).isNull();
    }
}
