package com.daquv.quvi.migration.boot;

import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.notification.NotificationMailSettings;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.sql.mask.MaskingExceptionService;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 설정 셋을 text_store 칸에서 Universe 설정 행의 컬럼으로 한 번 옮기고 옛 칸을 지운다 — Masking Exception(MASKING_EXCEPTION,
 * universeId, "body")은 그 Universe 의 행으로, 메일 통로의 허용
 * 도메인(NOTIFICATION_MAIL, "deployment", "allowedDomains")·속성 이름 매핑(ATTRIBUTE_MAPPING, "GLOBAL", "body")은 배포 행으로.
 * 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>값은 읽어 보지 않고 글자 그대로 옮긴다 — 못 읽는 값도 새 코드가 옛 코드와 같게 읽는다. 컬럼에 이미 값이 있으면 덮지 않는다 — 새
 * 코드가 이 변환보다 먼저 쓴 값이다. 주인 Universe 가 없거나 해체 중이면 Masking Exception 은 옮기지 않고 지운다.
 *
 * <p>컬럼보다 긴 값은 옮기지 않고 옛 칸에 남긴다(손으로 되살릴 수 있게). 그때 Masking Exception 과 허용 도메인은 컬럼에 못 읽는 값을
 * 적어 잠근 쪽으로 선다 — 비워 두면 Masking Exception 이 없는 것으로, 허용 도메인이 제한 없음으로 읽혀 잠금이 조용히 풀린다. 다시
 * 저장하면 풀린다. 속성 이름 매핑은 매핑이 없는 것으로 선다(못 읽는 매핑과 같다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SettingColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "setting-columns";

    // 옛 text_store 칸의 entityId·fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String BODY_FIELD = "body";
    static final String DEPLOYMENT_ENTITY_ID = "deployment";
    static final String DOMAINS_FIELD = "allowedDomains";
    static final String MAPPING_ENTITY_ID = "GLOBAL";

    private record Spot(TextStoreEntityType type, String field, int maxBytes, boolean lockWhenUnmoved,
                        Function<UniverseConfig, String> column, BiConsumer<UniverseConfig, String> set) {}

    private static final Spot MASKING = new Spot(TextStoreEntityType.MASKING_EXCEPTION, BODY_FIELD,
            MaskingExceptionService.MAX_JSON_BYTES, true,
            UniverseConfig::getMaskingException, UniverseConfig::setMaskingException);
    private static final Spot DOMAINS = new Spot(TextStoreEntityType.NOTIFICATION_MAIL, DOMAINS_FIELD,
            NotificationMailSettings.MAX_DOMAINS_JSON_BYTES, true,
            UniverseConfig::getNotificationMailAllowedDomains, UniverseConfig::setNotificationMailAllowedDomains);
    private static final Spot MAPPING = new Spot(TextStoreEntityType.ATTRIBUTE_MAPPING, BODY_FIELD,
            AttributeMappingService.MAX_JSON_BYTES, false,
            UniverseConfig::getAttributeMapping, UniverseConfig::setAttributeMapping);

    private final TextStoreService textStoreService;
    private final UniverseConfigRepository universeConfigRepository;
    private final UniverseRepository universeRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    // 끝 표시는 서면 지워지지 않는다 — 한 번 본 뒤에는 다시 묻지 않는다.
    private volatile boolean markerSeen;

    /**
     * 이 Universe 의 Masking Exception 이 아직 옛 칸에만 있을 수 있는가 — 끝 표시가 서기 전이고 옛 칸이 있을 때다. 읽는 쪽은 이때
     * 컬럼의 빈 값을 "Masking Exception 없음" 으로 읽지 말아야 한다 — 그렇게 읽으면 가림으로 둔 역할이 기본 판정으로 열린다. 변환이
     * 실패한 기동, 웹 서버가 뜬 뒤 변환이 끝나기까지의 구간이 여기 든다.
     */
    public boolean maskingExceptionInOldPlace(Long universeId) {
        return universeId != null
                && inOldPlace(TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(universeId), BODY_FIELD);
    }

    /** {@link #maskingExceptionInOldPlace} 와 같다 — 빈 컬럼을 "제한 없음" 으로 읽으면 허용 도메인 잠금이 풀린다. */
    public boolean allowedDomainsInOldPlace() {
        return inOldPlace(TextStoreEntityType.NOTIFICATION_MAIL, DEPLOYMENT_ENTITY_ID, DOMAINS_FIELD);
    }

    private boolean inOldPlace(TextStoreEntityType type, String entityId, String field) {
        if (markerSeen) {
            return false;
        }
        if (startupCorrections.done(MARKER_ID)) {
            markerSeen = true;
            return false;
        }
        return textStoreService.exists(type, entityId, field);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[SettingColumns] 설정 {}칸을 Universe 설정 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 Masking Exception·허용 도메인은 옛 칸이 남은 동안 잠근 쪽으로
            // 서고(maskingExceptionInOldPlace·allowedDomainsInOldPlace), 나머지 둘은 저장한 적 없을 때처럼 선다.
            log.error("[SettingColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.MASKING_EXCEPTION, BODY_FIELD).entrySet()) {
            Long universeId = liveUniverse(e.getKey());
            if (universeId == null) {
                textStoreService.deleteByField(TextStoreEntityType.MASKING_EXCEPTION, e.getKey(), BODY_FIELD);
            } else {
                moved += move(MASKING, e.getKey(), universeId, e.getValue());
            }
        }
        moved += move(DOMAINS, DEPLOYMENT_ENTITY_ID);
        moved += move(MAPPING, MAPPING_ENTITY_ID);
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private int move(Spot spot, String entityId) {
        String value = textStoreService.read(spot.type(), entityId, spot.field());
        return value == null ? 0 : move(spot, entityId, UniverseConfig.DEPLOYMENT_ROW_ID, value);
    }

    private int move(Spot spot, String entityId, long rowId, String value) {
        UniverseConfig row = universeConfigRepository.findById(rowId)
                .orElseGet(() -> UniverseConfig.builder().universeId(rowId).build());
        boolean free = spot.column().apply(row) == null;
        if (value == null || value.isBlank()) {
            textStoreService.deleteByField(spot.type(), entityId, spot.field());
            return 0;
        }
        if (Utf8Text.exceedsBytes(value, spot.maxBytes())) {
            log.warn("[SettingColumns] {}/{}/{} 가 {} byte 칸보다 길어 옮기지 못함 — 옛 칸을 남긴다{}", spot.type(), entityId,
                    spot.field(), spot.maxBytes(), spot.lockWhenUnmoved() ? ", 다시 저장할 때까지 못 읽는 값으로 선다" : "");
            if (free && spot.lockWhenUnmoved()) {
                spot.set().accept(row, StartupCorrections.UNMOVED);
                universeConfigRepository.save(row);
            }
            return 0;
        }
        int moved = 0;
        if (free) {
            spot.set().accept(row, value);
            universeConfigRepository.save(row);
            moved = 1;
        }
        textStoreService.deleteByField(spot.type(), entityId, spot.field());
        return moved;
    }

    private Long liveUniverse(String key) {
        Long universeId;
        try {
            universeId = Long.valueOf(key.strip());
        } catch (NumberFormatException e) {
            return null;
        }
        if (universeId == UniverseConfig.DEPLOYMENT_ROW_ID
                || universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
            return null;
        }
        return universeId;
    }
}
