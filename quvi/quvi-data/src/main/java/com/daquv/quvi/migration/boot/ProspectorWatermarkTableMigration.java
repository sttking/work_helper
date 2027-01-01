package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ProspectorWatermarkRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Prospector 가 사람마다 읽은 자리를 text_store(PROSPECTOR, {@code "{universeId}:{userId}"}, "watermark") 칸에서 Universe·사람
 * 마다의 행으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>이미 행이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 읽을 수 없던 자리는 옛 코드도 없는 것으로 읽었으므로
 * 옮기지 않고 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProspectorWatermarkTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "prospector-watermark-table";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "watermark";

    private final TextStoreService textStoreService;
    private final ProspectorWatermarkRepository watermarkRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[ProspectorWatermarkTable] 읽은 자리 {}개를 표로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 사람은 Universe 의 훑은 자리부터 읽는다.
            log.error("[ProspectorWatermarkTable] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 행·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.PROSPECTOR, LEGACY_FIELD).entrySet()) {
            String key = e.getKey();
            int colon = key.indexOf(':');
            Long universeId = colon < 0 ? null : parseLong(key.substring(0, colon));
            String userId = colon < 0 ? null : key.substring(colon + 1);
            LocalDateTime readAt = parseTime(e.getValue());
            if (universeId != null && !userId.isEmpty() && readAt != null
                    && watermarkRepository.findByUniverseIdAndUserId(universeId, userId).isEmpty()) {
                watermarkRepository.insert(universeId, userId, readAt);
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.PROSPECTOR, key, LEGACY_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Long parseLong(String raw) {
        try {
            return Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDateTime parseTime(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDateTime.parse(raw.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
