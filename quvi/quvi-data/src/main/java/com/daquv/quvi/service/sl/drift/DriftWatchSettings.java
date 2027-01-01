package com.daquv.quvi.service.sl.drift;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Universe 의 Drift Watch 설정. 칸이 없으면 꺼짐이다. DB Source 는 "뺀 것" 을 적는다 — Universe 에 새로 묶인 DB Source 는
 * 켠 Universe 에서 따로 켜지 않아도 읽힌다.
 *
 * <p>{@code turnedOnAt} 은 스위치가 마지막으로 켜진 때(Universe 를 켬, 또는 뺀 DB Source 를 다시 넣음)다 — 그 뒤 첫 읽기 전까지는
 * 주기와 상관없이 읽을 차례다. 없으면 null.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DriftWatchSettings(boolean enabled, List<Long> disabledSources, LocalDateTime turnedOnAt) {

    public static final DriftWatchSettings OFF = new DriftWatchSettings(false, List.of());

    public DriftWatchSettings {
        disabledSources = disabledSources == null ? List.of() : List.copyOf(disabledSources);
    }

    public DriftWatchSettings(boolean enabled, List<Long> disabledSources) {
        this(enabled, disabledSources, null);
    }

    public boolean reads(Long universeSourceId) {
        return enabled && !disabledSources.contains(universeSourceId);
    }
}
