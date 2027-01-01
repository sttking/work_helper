package com.daquv.quvi.migration.boot;

import java.util.Map;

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
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 발화 뽑기의 칸 수와 수확 시간을 text_store(STARTER_QUESTION_DRAW, universeId, "utteranceSlots"·"utteranceSchedule") 칸에서
 * Universe 설정 행의 컬럼으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 없거나 해체 중인 Universe 의 값은 옮기지 않는다(해체가
 * 칸을 지운다). 수확 시간은 읽을 수 있는지 보지 않고 글 그대로 옮긴다 — 읽을 수 없는 값은 옮긴 뒤에도 "모름"으로 읽혀야 한다.
 * 옮기지 못한 값 — 칸보다 긴 수확 시간, 읽을 수 없거나 칸보다 긴 칸 수 — 은 옛 칸에 남기고, 새 자리에는 읽으면 "모름" 인 값
 * ({@link StartupCorrections#UNMOVED}, {@link UtteranceDrawStore#UNKNOWN_SLOTS})을 적는다 — 비워 두면 꺼진 것으로 읽힌다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UtteranceDrawSettingsColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "utterance-draw-settings-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String SLOTS_FIELD = "utteranceSlots";
    static final String SCHEDULE_FIELD = "utteranceSchedule";

    private static final int MAX_SLOTS = 5;
    private static final int MAX_OPERATOR_LENGTH = 100;
    private static final int MAX_SCHEDULE_BYTES = 1200;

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
            log.info("[UtteranceDrawSettingsColumns] 발화 뽑기 설정 {}개를 Universe 설정 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다. 그 사이 뽑기는 꺼진 것으로 읽힌다.
            log.error("[UtteranceDrawSettingsColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.STARTER_QUESTION_DRAW, SLOTS_FIELD).entrySet()) {
            if (moveSlots(e.getKey(), e.getValue())) moved++;
        }
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.STARTER_QUESTION_DRAW, SCHEDULE_FIELD).entrySet()) {
            String body = e.getValue() == null ? "" : e.getValue().strip();
            UniverseConfig row = body.isEmpty() ? null : liveRow(e.getKey());
            if (Utf8Text.exceedsBytes(body, MAX_SCHEDULE_BYTES)) {
                // 옛 칸은 시간대 수에 상한이 없었다 — 옛 칸을 남겨 손으로 되살릴 수 있게 하고, 수확 시간은 모름으로 읽히게 한다.
                log.warn("[UtteranceDrawSettingsColumns] universeId={} 의 수확 시간이 칸보다 길어 옮기지 못함 — 옛 칸을 남긴다",
                        e.getKey());
                if (row != null && row.getUtteranceHarvestSchedule() == null) {
                    row.setUtteranceHarvestSchedule(StartupCorrections.UNMOVED);
                    universeConfigRepository.save(row);
                }
                continue;
            }
            if (row != null && row.getUtteranceHarvestSchedule() == null) {
                row.setUtteranceHarvestSchedule(body);
                universeConfigRepository.save(row);
                moved++;
            }
            textStoreService.deleteByField(TextStoreEntityType.STARTER_QUESTION_DRAW, e.getKey(), SCHEDULE_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private boolean moveSlots(String universeKey, String body) {
        JsonNode n = parse(body);
        String operator = n == null ? null : n.path("operator").asText(null);
        boolean unreadable = n == null && body != null && !body.isBlank();
        if (unreadable || (operator != null && operator.length() > MAX_OPERATOR_LENGTH)) {
            return keepUnknown(universeKey, unreadable ? "읽을 수 없어" : "켠 사람이 칸보다 길어");
        }
        int simple = n == null ? 0 : clamp(n.path("simple").asInt(0));
        int compound = n == null ? 0 : clamp(n.path("compound").asInt(0));
        boolean moved = false;
        UniverseConfig row = simple > 0 || compound > 0 ? liveRow(universeKey) : null;
        if (row != null && row.getUtteranceDrawSimple() == null && row.getUtteranceDrawCompound() == null) {
            row.setUtteranceDrawSimple(simple);
            row.setUtteranceDrawCompound(compound);
            row.setUtteranceDrawOperatorUserId(operator == null || operator.isBlank() ? null : operator);
            universeConfigRepository.save(row);
            moved = true;
        }
        textStoreService.deleteByField(TextStoreEntityType.STARTER_QUESTION_DRAW, universeKey, SLOTS_FIELD);
        return moved;
    }

    // 칸 수는 꺼짐이 아니라 모름이다(읽는 쪽이 뽑기 없이 내보낸다) — 옛 칸을 남겨 손으로 되살릴 수 있게 한다.
    private boolean keepUnknown(String universeKey, String why) {
        UniverseConfig row = liveRow(universeKey);
        if (row == null || row.getUtteranceDrawSimple() != null || row.getUtteranceDrawCompound() != null) {
            textStoreService.deleteByField(TextStoreEntityType.STARTER_QUESTION_DRAW, universeKey, SLOTS_FIELD);
            return false;
        }
        log.warn("[UtteranceDrawSettingsColumns] universeId={} 의 칸 수를 {} 옮기지 못함 — 옛 칸을 남기고 칸 수를 모름으로 둔다",
                universeKey, why);
        row.setUtteranceDrawSimple(UtteranceDrawStore.UNKNOWN_SLOTS);
        row.setUtteranceDrawCompound(UtteranceDrawStore.UNKNOWN_SLOTS);
        universeConfigRepository.save(row);
        return false;
    }

    private UniverseConfig liveRow(String universeKey) {
        Long universeId = parseLong(universeKey);
        if (universeId == null || universeId == UniverseConfig.DEPLOYMENT_ROW_ID
                || universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
            return null;
        }
        return universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
    }

    private static JsonNode parse(String body) {
        if (body == null || body.isBlank()) return null;
        try {
            return JsonMappers.DEFAULT.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static int clamp(int n) {
        return Math.max(0, Math.min(n, MAX_SLOTS));
    }

    private static Long parseLong(String raw) {
        try {
            return raw == null ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
