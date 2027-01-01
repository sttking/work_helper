package com.daquv.quvi.migration.boot;

import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Prospector 의 Universe 기본값을 text_store(PROSPECTOR, {@code "{universeId}"}, "default") 칸에서 Universe 설정 행의 컬럼으로
 * 한 번 옮기고 옛 칸을 지운다 — 켬은 켬 컬럼으로, 나머지 항목은 켬을 뺀 JSON 으로. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도
 * 읽지 않는다.
 *
 * <p>이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 읽을 수 없던 값은 옛 코드도 꺼짐으로 읽었으므로 옮기지 않고
 * 지운다. 칸보다 긴 값은 옮기지 않고 옛 칸에 남긴다. 없거나 해체 중인 Universe 의 값은 옮기지 않는다(해체가 칸을 지운다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProspectorSettingColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "prospector-setting-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "default";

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
            log.info("[ProspectorSettingColumns] Universe 기본값 {}개를 Universe 설정 행으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 Universe 는 꺼진 것으로 읽힌다.
            log.error("[ProspectorSettingColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 행·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.PROSPECTOR, LEGACY_FIELD).entrySet()) {
            Long universeId = parseLong(e.getKey());
            if (universeId == null || universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
                continue;
            }
            UniverseDefault d = parse(e.getValue());
            if (d != null && !alreadyWritten(universeId)) {
                String json = ProspectorSettingsService.settingsJson(d);
                if (Utf8Text.exceedsBytes(json, ProspectorSettingsService.MAX_DEFAULT_JSON_BYTES)) {
                    // 옛 칸은 길이 제한이 없었다 — 지우지 않고 남겨 손으로 되살릴 수 있게 한다. 그 Universe 는 꺼진 것으로 읽힌다.
                    log.warn("[ProspectorSettingColumns] universeId={} 의 기본값이 칸보다 길어 옮기지 못함 — 옛 칸을 남긴다",
                            universeId);
                    continue;
                }
                universeConfigRepository.editRow(universeId, row -> {
                    row.setProspectorEnabled(d.enabled());
                    row.setProspectorSettings(json);
                });
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.PROSPECTOR, e.getKey(), LEGACY_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private boolean alreadyWritten(Long universeId) {
        return universeConfigRepository.findById(universeId).map(UniverseConfig::getProspectorSettings).isPresent();
    }

    private static UniverseDefault parse(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, UniverseDefault.class);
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
