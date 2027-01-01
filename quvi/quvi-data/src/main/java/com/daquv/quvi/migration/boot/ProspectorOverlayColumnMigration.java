package com.daquv.quvi.migration.boot;

import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.prospector.ProspectorSettings.Overlay;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Universe Admin 이 자기 turn 에 채운 Prospector 항목을 text_store(PROSPECTOR, {@code "u:{userId}"}, "overlay") 칸에서 그 사람의
 * 계정 행 {@code prospector_overlay} 컬럼으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지
 * 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 읽을 수 없던 값과 빈 항목은 옛 코드도 항목 없음으로
 * 읽었으므로 옮기지 않고 지운다. 계정이 없거나 지워졌으면 옮기지 않고 지운다(옛 코드도 그 사람의 항목을 읽지 않았다). 칸보다 긴 값은
 * 옮기지 않고 옛 칸에 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProspectorOverlayColumnMigration implements ApplicationRunner {

    static final String MARKER_ID = "prospector-overlay-column";

    // 옛 text_store 칸의 fieldName·entityId 접두 — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_FIELD = "overlay";
    static final String LEGACY_ID_PREFIX = "u:";

    private final TextStoreService textStoreService;
    private final UserRepository userRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[ProspectorOverlayColumn] Prospector 항목 {}개를 계정 행으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 사람의 turn 은 Universe 기본값을 따른다.
            log.error("[ProspectorOverlayColumn] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.PROSPECTOR, LEGACY_FIELD).entrySet()) {
            String entityId = e.getKey();
            User user = ownerOf(entityId);
            Overlay overlay = parse(e.getValue());
            if (user != null && overlay != null && !overlay.isEmpty() && user.getProspectorOverlay() == null) {
                String json = e.getValue().strip();
                if (Utf8Text.exceedsBytes(json, ProspectorSettingsService.MAX_OVERLAY_JSON_BYTES)) {
                    // 옛 칸은 길이 제한이 없었다 — 지우지 않고 남겨 손으로 되살릴 수 있게 한다. 그 사람의 turn 은 기본값을 따른다.
                    log.warn("[ProspectorOverlayColumn] {} 의 항목이 칸보다 길어 옮기지 못함 — 옛 칸을 남긴다", entityId);
                    continue;
                }
                user.replaceProspectorOverlay(json);
                userRepository.save(user);
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.PROSPECTOR, entityId, LEGACY_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private User ownerOf(String entityId) {
        if (entityId == null || !entityId.startsWith(LEGACY_ID_PREFIX)) return null;
        String userId = entityId.substring(LEGACY_ID_PREFIX.length());
        // 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 행도 찾힌다 — 그 사람의 것만 옮긴다.
        return userRepository.findLive(userId).filter(u -> u.getUserId().equals(userId)).orElse(null);
    }

    private static Overlay parse(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, Overlay.class);
        } catch (Exception e) {
            return null;
        }
    }
}
