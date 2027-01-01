package com.daquv.quvi.migration.boot;

import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.drift.DriftWatchSettings;
import com.daquv.quvi.service.sl.drift.DriftWatchStore;
import com.daquv.quvi.util.JsonMappers;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Universe 마다의 Drift Watch 설정을 text_store(SL_DRIFT_WATCH, {@code "{universeId}"}, "settings") 칸에서 Universe 설정 행의
 * 컬럼으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 감지 결과("state") 칸은 그대로다.
 *
 * <p>이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 읽을 수 없던 값은 옛 코드도 꺼짐으로 읽었으므로 옮기지 않고
 * 지운다. 칸보다 긴 값은 옮기지 않고 옛 칸에 남긴다. 없거나 해체 중인 Universe 의 값은 옮기지 않는다(해체가 칸을 지운다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DriftWatchSettingColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "drift-watch-setting-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "settings";

    private final TextStoreService textStoreService;
    private final UniverseConfigRepository universeConfigRepository;
    private final UniverseRepository universeRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[DriftWatchSettingColumns] Drift Watch 설정 {}개를 Universe 설정 행으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 Universe 는 꺼진 것으로 읽힌다.
            log.error("[DriftWatchSettingColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 행·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.SL_DRIFT_WATCH, LEGACY_FIELD).entrySet()) {
            Long universeId = parseLong(e.getKey());
            if (universeId == null || universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
                continue;
            }
            DriftWatchSettings s = parse(e.getValue());
            if (s != null && !alreadyWritten(universeId)) {
                String disabled;
                try {
                    disabled = DriftWatchStore.disabledSourcesJson(s.disabledSources());
                } catch (BusinessException tooLong) {
                    // 옛 칸은 길이 제한이 없었다 — 지우지 않고 남겨 손으로 되살릴 수 있게 한다. 그 Universe 는 꺼진 것으로 읽힌다.
                    log.warn("[DriftWatchSettingColumns] universeId={} 의 뺀 DB Source 가 칸보다 길어 옮기지 못함 — 옛 칸을 남긴다",
                            universeId);
                    continue;
                }
                universeConfigRepository.editRow(universeId, row -> {
                    row.setDriftWatchEnabled(s.enabled());
                    row.setDriftWatchDisabledSources(disabled);
                    row.setDriftWatchTurnedOnAt(s.turnedOnAt());
                });
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.SL_DRIFT_WATCH, e.getKey(), LEGACY_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    // 설정 저장은 켬을 늘 적는다 — 켬이 서 있으면 새 코드가 먼저 쓴 값이다.
    private boolean alreadyWritten(Long universeId) {
        return universeConfigRepository.findById(universeId).map(UniverseConfig::getDriftWatchEnabled).isPresent();
    }

    private static DriftWatchSettings parse(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, DriftWatchSettings.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static Long parseLong(String raw) {
        try {
            return raw == null ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
