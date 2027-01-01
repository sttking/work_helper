package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.function.Consumer;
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

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 발화 뽑기 수확이 읽은 지점과 마지막으로 시작한 시각을 text_store 에서 Universe 설정 행의 컬럼으로 한 번 옮긴다. 다 옮기면 끝
 * 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 행은 지우지 않는다 — Universe 해체가 함께 지운다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 없거나 해체 중인 Universe 의 값, 읽을 수 없는 값은
 * 옮기지 않는다: 옛 코드도 그런 값을 없는 것으로 읽었다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UtteranceHarvestTimesMigration implements ApplicationRunner {

    static final String MARKER_ID = "utterance-harvest-times-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String WATERMARK_FIELD = "utteranceWatermark";
    static final String ATTEMPT_FIELD = "utteranceAttempt";

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final UniverseConfigRepository universeConfigRepository;
    private final UniverseRepository universeRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[UtteranceHarvestTimes] 수확 시각 {}개를 Universe 설정 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[UtteranceHarvestTimes] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값과 끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.STARTER_QUESTION_DRAW, WATERMARK_FIELD).entrySet()) {
            LocalDateTime at = parseTime(e.getValue());
            if (at == null) continue;
            moved += fill(e.getKey(), UniverseConfig::getUtteranceHarvestWatermarkAt,
                    row -> row.setUtteranceHarvestWatermarkAt(at));
        }
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.STARTER_QUESTION_DRAW, ATTEMPT_FIELD).entrySet()) {
            LocalDateTime at = parseTime(e.getValue());
            if (at == null) continue;
            moved += fill(e.getKey(), UniverseConfig::getUtteranceHarvestAttemptAt,
                    row -> row.setUtteranceHarvestAttemptAt(at));
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private int fill(String universeKey, Function<UniverseConfig, LocalDateTime> current,
                     Consumer<UniverseConfig> set) {
        Long universeId = parseLong(universeKey);
        if (universeId == null || universeId == UniverseConfig.DEPLOYMENT_ROW_ID
                || universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
            return 0;
        }
        UniverseConfig row = universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
        if (current.apply(row) != null) {
            return 0;
        }
        set.accept(row);
        universeConfigRepository.save(row);
        return 1;
    }

    private static Long parseLong(String raw) {
        try {
            return raw == null ? null : Long.valueOf(raw.strip());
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
