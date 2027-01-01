package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Universe 마다 Drift Watch 의 설정(Universe 설정 행의 컬럼)과 감지 결과(text_store 칸). 보통 읽기는 실패하지 않는다 — 깨진 값은 빈 값(설정은
 * 꺼짐)으로 선다. 감지 결과는 통째로 덮어쓴다. 그래서 읽은 값을 고쳐 다시 쓰는 길은 {@code ...ToRewrite} 로 읽는다 — 못 읽으면 던진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DriftWatchStore {

    static final String FIELD_STATE = "state";
    // 칸(VARCHAR(4000))은 byte 로 잰다.
    static final int MAX_DISABLED_SOURCES_BYTES = 4000;

    private final TextStoreService textStoreService;
    private final UniverseConfigRepository universeConfigRepository;

    public DriftWatchSettings settings(Long universeId) {
        if (universeId == null) return DriftWatchSettings.OFF;
        try {
            return universeConfigRepository.findById(universeId).map(DriftWatchStore::settingsOf)
                    .orElse(DriftWatchSettings.OFF);
        } catch (RuntimeException e) {
            log.warn("[sl-drift] settings 조회 실패 (universeId={}): {}", universeId, e.toString());
            return DriftWatchSettings.OFF;
        }
    }

    /** 저장된 설정이 있는가 — 꺼진 것도 있는 것이다. 설정 저장은 켬을 늘 적는다. */
    public boolean stored(Long universeId) {
        return universeConfigRepository.findById(universeId).map(UniverseConfig::getDriftWatchEnabled).isPresent();
    }

    @Transactional
    public void saveSettings(Long universeId, DriftWatchSettings settings) {
        String disabled = disabledSourcesJson(settings.disabledSources());
        universeConfigRepository.editRow(universeId, row -> {
            row.setDriftWatchEnabled(settings.enabled());
            row.setDriftWatchDisabledSources(disabled);
            row.setDriftWatchTurnedOnAt(settings.turnedOnAt());
        });
    }

    public Map<Long, DriftWatchSettings> enabledUniverses() {
        Map<Long, DriftWatchSettings> out = new LinkedHashMap<>();
        for (UniverseConfig row : universeConfigRepository.findByDriftWatchEnabled(true)) {
            DriftWatchSettings s = settingsOf(row);
            if (s.enabled()) out.put(row.getUniverseId(), s);
        }
        return out;
    }

    /** 감지 결과를 지운다 — 설정은 Universe 설정 행과 함께 간다. */
    @Transactional
    public void deleteUniverse(Long universeId) {
        textStoreService.deleteByEntity(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(universeId));
    }

    /** Universe 설정 행의 뺀 DB Source 칸에 쓸 모양 — 비면 null, 칸에 들지 않으면 거절한다. */
    public static String disabledSourcesJson(List<Long> disabledSources) {
        if (disabledSources == null || disabledSources.isEmpty()) return null;
        String json;
        try {
            json = JsonMappers.DEFAULT.writeValueAsString(disabledSources);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("drift watch disabled sources could not be serialized", e);
        }
        if (Utf8Text.exceedsBytes(json, MAX_DISABLED_SOURCES_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Drift Watch 에서 뺀 DB Source 목록이 너무 깁니다. 뺀 DB Source 를 줄여 주세요.");
        }
        return json;
    }

    // 뺀 DB Source 를 못 읽으면 꺼짐으로 선다 — 빼 둔 것이 없는 것으로 읽으면 사람이 뺀 DB Source 를 읽으러 간다.
    private static DriftWatchSettings settingsOf(UniverseConfig row) {
        List<Long> disabled = List.of();
        String json = row.getDriftWatchDisabledSources();
        if (json != null && !json.isBlank()) {
            try {
                disabled = Arrays.stream(JsonMappers.DEFAULT.readValue(json, Long[].class)).filter(Objects::nonNull).toList();
            } catch (Exception e) {
                log.warn("[sl-drift] 뺀 DB Source 파싱 실패 — 꺼짐 (universeId={}): {}", row.getUniverseId(), e.toString());
                return DriftWatchSettings.OFF;
            }
        }
        return new DriftWatchSettings(Boolean.TRUE.equals(row.getDriftWatchEnabled()), disabled,
                row.getDriftWatchTurnedOnAt());
    }

    public DriftWatchState state(Long universeId) {
        DriftWatchState s = read(universeId, FIELD_STATE, DriftWatchState.class);
        return s != null ? s : new DriftWatchState();
    }

    // 못 읽은 값을 빈 값으로 받아 고쳐 쓰면 열린 표시·연속 수·해소 이력이 사라진다.
    public DriftWatchState stateToRewrite(Long universeId) {
        String json = strictRawRead(universeId, FIELD_STATE);
        if (json == null || json.isBlank()) return new DriftWatchState();
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, DriftWatchState.class);
        } catch (Exception e) {
            throw new IllegalStateException("drift watch state of universe " + universeId + " could not be parsed", e);
        }
    }

    public void saveState(Long universeId, DriftWatchState state) {
        write(universeId, FIELD_STATE, state);
    }

    private <T> T read(Long universeId, String field, Class<T> type) {
        return parse(String.valueOf(universeId), rawRead(universeId, field), type);
    }

    private String rawRead(Long universeId, String field) {
        try {
            return strictRawRead(universeId, field);
        } catch (RuntimeException e) {
            log.warn("[sl-drift] {} 조회 실패 (universeId={}): {}", field, universeId, e.toString());
            return null;
        }
    }

    private String strictRawRead(Long universeId, String field) {
        return textStoreService.read(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(universeId), field);
    }

    private static <T> T parse(String universeId, String json, Class<T> type) {
        if (json == null || json.isBlank()) return null;
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, type);
        } catch (Exception e) {
            log.warn("[sl-drift] {} 파싱 실패 (universeId={}): {}", type.getSimpleName(), universeId, e.toString());
            return null;
        }
    }

    private void write(Long universeId, String field, Object value) {
        try {
            textStoreService.write(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(universeId), field,
                    JsonMappers.DATE_AS_STRING.writeValueAsString(value));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("drift watch " + field + " could not be serialized", e);
        }
    }
}
