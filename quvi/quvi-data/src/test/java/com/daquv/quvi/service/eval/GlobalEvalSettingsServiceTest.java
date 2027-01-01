package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.setting.Setting;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — (1) 2026-05-28 큐비봇 runTest 경로가 평가 설정(Setting)의 tolerance/ignore* 를
 *           무시하던 회귀(PR #565 동형). (2) 2026-06-30 웹 전역 설정 popover 제거 후 web run 이
 *           하드코딩 기본값을 보내 TUI /test 로 저장한 전역값이 무시되던 회귀(표시 ≠ 적용).
 *           수정: 전역 평가 옵션을 {@code GlobalEvalSettingsService.buildGlobalEvalSettings} 가 Setting 에서
 *           직접 구성해 채점하는 모든 경로의 단일 source 로 만들었다.
 *           이 테스트는 그 Setting → EvalOptions 변환의 매핑/기본값-보존 동작을 잠근다.
 *
 * Rule: SE-C2, TI-I61, TI-I62
 */
public class GlobalEvalSettingsServiceTest {

    @Test
    @DisplayName("Setting 의 전역 평가 옵션이 모두 채워지면 EvalOptions 에 그대로 매핑된다")
    public void buildGlobalEvalSettings_allPopulated_mapsThrough() {
        // Given
        Setting setting = Setting.builder()
                .evalGlobalTolerance(0.0)
                .evalGlobalIgnoreRowOrder(false)
                .evalGlobalIgnoreColumnOrder(false)
                .evalGlobalAllowExtraColumn(false)
                .build();

        // When
        EvalOptions result = GlobalEvalSettingsService.buildGlobalEvalSettings(setting);

        // Then
        assertThat(result.getTolerance()).isEqualTo(0.0);
        assertThat(result.isIgnoreRowOrder()).isFalse();
        assertThat(result.isIgnoreColumnOrder()).isFalse();
        assertThat(result.isAllowExtraColumn()).isFalse();
    }

    @Test
    @DisplayName("Setting 의 전역 평가 옵션이 null 이면 EvalOptions 기본값(tolerance 는 비어 있음, true)이 보존된다")
    public void buildGlobalEvalSettings_allNull_keepsDefaults() {
        // Given — Setting 의 global 평가 필드가 모두 미설정(null)
        Setting setting = Setting.builder().build();

        // When
        EvalOptions result = GlobalEvalSettingsService.buildGlobalEvalSettings(setting);

        // Then
        assertThat(result.getTolerance()).isNull();
        assertThat(result.isIgnoreRowOrder()).isTrue();
        assertThat(result.isIgnoreColumnOrder()).isTrue();
        assertThat(result.isAllowExtraColumn()).isTrue();
    }

    @Test
    @DisplayName("전역 codeLabelEquivalent 가 비면 편집 화면에 보내는 폴백값은 제품 기본(끔)으로 해소된다")
    public void globalEvalSettingsOf_codeLabelEquivalentNull_resolvesToProductDefault() {
        assertThat(GlobalEvalSettingsService.globalEvalSettingsOf(Setting.builder().build()).getCodeLabelEquivalent())
                .isFalse();
        assertThat(GlobalEvalSettingsService.globalEvalSettingsOf(
                Setting.builder().evalGlobalCodeLabelEquivalent(true).build()).getCodeLabelEquivalent())
                .isTrue();
    }
}
