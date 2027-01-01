package com.daquv.quvi.migration.boot;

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
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 배포에 한 벌인 설정 둘 — 메일 통로의 SMTP 설정(NOTIFICATION_MAIL, "deployment", "relay")과 Anomaly Watch 의 배포 하한
 * (ANOMALY_WATCH, "floor", "floor") — 을 text_store 칸에서 Universe 설정의 배포 행 컬럼으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝
 * 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>값은 읽어 보지 않고 글자 그대로 옮긴다 — 못 읽는 값도 새 코드가 옛 코드와 같게 읽는다(SMTP 설정은 보낼 수 없다고 말하고, 하한은
 * 기본 하한으로 선다). 컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다.
 *
 * <p>컬럼보다 긴 값은 옮기지 않고 옛 칸에 남긴다(손으로 되살릴 수 있게). 그때 SMTP 설정은 컬럼에 {@link StartupCorrections#UNMOVED} 를
 * 적어 보낼 수 없는 쪽으로 선다 — 비워 두면 env 의 릴레이로 알림이 조용히 나간다. 하한은 비워도 기본 하한(가장 엄격한 쪽)이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeploymentSettingsColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "deployment-settings-columns";

    // 옛 text_store 칸의 entityId·fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String RELAY_ENTITY_ID = "deployment";
    static final String RELAY_FIELD = "relay";
    static final String FLOOR_ENTITY_ID = "floor";
    static final String FLOOR_FIELD = "floor";

    static final int MAX_JSON_BYTES = 4000;

    private final TextStoreService textStoreService;
    private final UniverseConfigRepository universeConfigRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    // 끝 표시는 서면 지워지지 않는다 — 한 번 본 뒤에는 다시 묻지 않는다.
    private volatile boolean markerSeen;

    /**
     * SMTP 설정이 아직 옛 칸에만 있을 수 있는가 — 끝 표시가 서기 전이고 옛 칸이 있을 때다. 읽는 쪽은 이때 컬럼의 빈 값을 "저장한 적
     * 없음" 으로 읽지 말아야 한다 — 그렇게 읽으면 알림이 env 의 릴레이로 조용히 나간다. 변환이 실패한 기동, 웹 서버가 뜬 뒤 변환이
     * 끝나기까지의 구간이 여기 든다.
     */
    public boolean relayInOldPlace() {
        if (markerSeen) {
            return false;
        }
        if (startupCorrections.done(MARKER_ID)) {
            markerSeen = true;
            return false;
        }
        return textStoreService.exists(TextStoreEntityType.NOTIFICATION_MAIL, RELAY_ENTITY_ID, RELAY_FIELD);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[DeploymentSettingsColumns] 배포 설정 {}개를 배포 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 SMTP 설정은 옛 칸이 남은 동안 보낼 수 없는 쪽으로 서고
            // (relayInOldPlace), 하한은 기본 하한으로 선다.
            log.error("[DeploymentSettingsColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = move(TextStoreEntityType.NOTIFICATION_MAIL, RELAY_ENTITY_ID, RELAY_FIELD, true,
                UniverseConfig::getNotificationMailRelay, UniverseConfig::setNotificationMailRelay);
        moved += move(TextStoreEntityType.ANOMALY_WATCH, FLOOR_ENTITY_ID, FLOOR_FIELD, false,
                UniverseConfig::getAnomalyFloor, UniverseConfig::setAnomalyFloor);
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private int move(TextStoreEntityType type, String entityId, String field, boolean lockWhenUnmoved,
                     Function<UniverseConfig, String> current, BiConsumer<UniverseConfig, String> set) {
        String value = textStoreService.read(type, entityId, field);
        if (value == null) return 0;
        UniverseConfig row = universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID)
                .orElseGet(() -> UniverseConfig.builder().universeId(UniverseConfig.DEPLOYMENT_ROW_ID).build());
        boolean free = current.apply(row) == null;
        if (Utf8Text.exceedsBytes(value, MAX_JSON_BYTES)) {
            log.warn("[DeploymentSettingsColumns] {}/{} 가 {} byte 칸보다 길어 옮기지 못함 — 옛 칸을 남긴다{}", type, field,
                    MAX_JSON_BYTES, lockWhenUnmoved ? ", 다시 저장할 때까지 보낼 수 없는 값으로 선다" : "");
            if (free && lockWhenUnmoved) {
                set.accept(row, StartupCorrections.UNMOVED);
                universeConfigRepository.save(row);
            }
            return 0;
        }
        int moved = 0;
        if (free) {
            set.accept(row, value);
            universeConfigRepository.save(row);
            moved = 1;
        }
        textStoreService.deleteByField(type, entityId, field);
        return moved;
    }
}
