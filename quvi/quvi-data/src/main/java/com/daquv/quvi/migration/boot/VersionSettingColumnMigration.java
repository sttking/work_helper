package com.daquv.quvi.migration.boot;

import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Semantic Layer Version 의 설정 JSON 을 text_store(VERSION_SETTING, versionId, "body") 칸에서 그 Version 행의 컬럼으로 한 번 옮기고 옛
 * 칸을 지운다. 옛 키는 옮기면서 새 키로 고치고, 그 밖에는 저장된 글자 그대로 옮긴다 — 읽을 수 없는 칸도 그대로 가야 쓰기 거절이
 * 이어진다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 컬럼보다 긴 칸은 옮기지 않고 옛 칸에 남긴다 — 그
 * Version 은 제품 기본값으로 돌고, 운영자가 설정을 다시 저장해야 한다. 옛 칸은 읽지 않는다: 정한 항목 수가 고정이라 넘는 칸은 비정상적으로
 * 긴 값 하나에서만 생기고, 그것을 위해 모든 읽기·복사·merge 가 두 자리를 보게 하지 않는다.
 *
 * <p>함정: Universe 설정을 Version 으로 옮기는 SeedLoader 앞에 돌아야 한다 — 그것은 이 표시가 없으면 돌지 않는다.
 */
@Slf4j
@Component
@Order(35)
@RequiredArgsConstructor
public class VersionSettingColumnMigration implements ApplicationRunner {

    public static final String MARKER_ID = "version-setting-column";

    private final TextStoreService textStoreService;
    private final LayerVersionRepository layerVersionRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[VersionSettingColumn] Version 설정 {}개를 Version 행으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 Version 은 제품 기본값으로 돈다.
            log.error("[VersionSettingColumn] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e : textStoreService
                .readAllByField(TextStoreEntityType.VERSION_SETTING, VersionSettingService.LEGACY_FIELD).entrySet()) {
            Long versionId = parseLong(e.getKey());
            // 옛 키를 고치는 보정은 실패해도 표시 없이 넘어가고, 다음 기동은 이 컬럼을 보지 않는다 — 여기서 함께 고친다.
            String json = withNewKeys(e.getValue());
            if (versionId != null && json != null && !json.isBlank() && layerVersionRepository.existsById(versionId)
                    && layerVersionRepository.settingsOf(versionId) == null) {
                if (Utf8Text.exceedsBytes(json, VersionSettingService.MAX_JSON_BYTES)) {
                    log.warn("[VersionSettingColumn] versionId={} 의 설정이 {} byte 를 넘어 옮기지 않는다 — 그 Version 은 제품 기본값으로"
                            + " 돈다. 옛 칸(text_store VERSION_SETTING)에 남겨 두었으니 값을 줄여 다시 저장해야 한다",
                            versionId, VersionSettingService.MAX_JSON_BYTES);
                    continue;
                }
                layerVersionRepository.writeSettings(versionId, json);
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.VERSION_SETTING, e.getKey(),
                    VersionSettingService.LEGACY_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static String withNewKeys(String json) {
        if (json == null || json.isBlank()) return json;
        JsonNode node;
        try {
            node = JsonMappers.DEFAULT.readTree(json);
        } catch (JsonProcessingException e) {
            return json;
        }
        String before = node.toString();
        String renamed = SemanticTableStoredKeyMigration.renameVersionSettingKeys(node).toString();
        return renamed.equals(before) ? json : renamed;
    }

    private static Long parseLong(String raw) {
        try {
            return raw == null ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
