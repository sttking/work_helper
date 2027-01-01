package com.daquv.quvi.service.eval;

import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.GlobalEvalSettings;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.SettingService;

import lombok.RequiredArgsConstructor;

/** 채점의 전역 기본값 — 케이스가 비워 둔 칸이 따르는 값을 Setting 에서 서버가 직접 구성한다. */
@Service
@RequiredArgsConstructor
public class GlobalEvalSettingsService {

    private final SettingService settingService;

    /**
     * 채점 기본값(결과 비교 옵션). 클라이언트 값이 아니라 서버가 Setting 에서 직접 구성한다 — 클라이언트 값을 받으면 저장한 전역값이
     * 채점에서 무시된다(표시 ≠ 적용). Setting 값이 null 인 항목은 set 하지 않아 EvalOptions 의 기본(ignore*=true, tolerance 는 비어
     * gold 의 열 종류가 정한다)이 유지된다.
     */
    static EvalOptions buildGlobalEvalSettings(Setting setting) {
        EvalOptions.EvalOptionsBuilder builder = EvalOptions.builder();
        if (setting.getEvalGlobalTolerance() != null) {
            builder.tolerance(setting.getEvalGlobalTolerance());
        }
        if (setting.getEvalGlobalIgnoreRowOrder() != null) {
            builder.ignoreRowOrder(setting.getEvalGlobalIgnoreRowOrder());
        }
        if (setting.getEvalGlobalIgnoreColumnOrder() != null) {
            builder.ignoreColumnOrder(setting.getEvalGlobalIgnoreColumnOrder());
        }
        if (setting.getEvalGlobalAllowExtraColumn() != null) {
            builder.allowExtraColumn(setting.getEvalGlobalAllowExtraColumn());
        }
        builder.allowWiderRange(setting.getEvalGlobalAllowWiderRange());
        builder.codeLabelEquivalent(setting.getEvalGlobalCodeLabelEquivalent());
        return builder.build();
    }

    /**
     * 빈 케이스에 실제로 적용되는 전역 폴백값 한 벌 — 편집·목록 화면이 상속값을 "전역 따름 (값)" 으로 그리는 원본이다. 결과비교
     * 항목은 {@link #buildGlobalEvalSettings} 가 해소한 값(=채점이 쓰는 값)을 그대로 실어 표시와 적용이 갈리지 않게 하고, 성능
     * 임계값 3항목은 null(임계 없음)을 그대로 내보낸다.
     */
    static GlobalEvalSettings globalEvalSettingsOf(Setting setting) {
        EvalOptions g = buildGlobalEvalSettings(setting);
        return GlobalEvalSettings.builder()
                .tolerance(g.getTolerance())
                .ignoreRowOrder(g.isIgnoreRowOrder())
                .ignoreColumnOrder(g.isIgnoreColumnOrder())
                .allowExtraColumn(g.isAllowExtraColumn())
                .allowWiderRange(g.getAllowWiderRange())
                .codeLabelEquivalent(g.getCodeLabelEquivalent() != null
                        ? g.getCodeLabelEquivalent() : EvalOptions.DEFAULT_CODE_LABEL_EQUIVALENT)
                .maxNl2sqlTimeMs(setting.getEvalGlobalMaxNl2sqlTimeMs())
                .maxSqlExecTimeMs(setting.getEvalGlobalMaxSqlExecTimeMs())
                .maxTotalToolCalls(setting.getEvalGlobalMaxTotalToolCalls())
                .build();
    }

    /**
     * 저작 화면 프리필용 전역 폴백값.
     *
     * @param universeId 화면이 보고 있는 범위. 주어지면 그 범위로 해소한다 — 목록이 상속값을 그릴 때 쓰는 것과 <b>같은 경로</b>여야 한
     *                   화면이 두 범위의 전역값을 보이지 않는다. null 이면 이 사용자의 활성 범위로 떨어진다.
     * @param versionId  화면이 보고 있는 version — 채점 기본값은 version 의 값이다. null 이면 그 범위의 active main
     */
    public GlobalEvalSettings globalEvalSettings(String userId, Long universeId, Long versionId) {
        return globalEvalSettingsOf(universeId != null
                ? settingService.loadSettingOfUniverse(universeId, versionId)
                : settingService.loadSetting(userId, versionId));
    }
}
