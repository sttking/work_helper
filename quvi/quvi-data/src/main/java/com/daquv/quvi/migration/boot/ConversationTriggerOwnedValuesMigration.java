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
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Conversation Trigger 의 짧은 값 둘을 text_store(CONVERSATION_TRIGGER) 에서 한 번 옮기고 옛 칸을 지운다 — Universe 의 무인 발화
 * 한도는 그 Universe 설정 행의 컬럼으로, 배포의 꺼짐 기록은 Universe 설정의 배포 행 컬럼으로. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지
 * 않는다. 한 트랜잭션이다 — 칸이 Universe 마다 하나라 적다.
 *
 * <p>이미 값이 있으면 덮지 않는다 — 새 코드가 먼저 쓴 값이다. 없는 Universe·해체 중인 Universe 의 한도는 옮기지 않고 지운다(옮기면
 * 주인 없는 설정 행이 생긴다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConversationTriggerOwnedValuesMigration implements ApplicationRunner {

    static final String MARKER_ID = "conversation-trigger-owned-values";

    // 옛 text_store 칸의 entityId 와 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LIMITS_FIELD = "limits";
    static final String OFF_ENTITY = "deployment";
    static final String OFF_FIELD = "offUntil";
    // 옛 칸의 "끝을 모른다".
    static final String OFF_UNTIL_UNKNOWN = "?";
    private static final TextStoreEntityType TYPE = TextStoreEntityType.CONVERSATION_TRIGGER;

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
            log.info("[ConversationTriggerOwnedValues] Conversation Trigger 의 값 {}개를 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[ConversationTriggerOwnedValues] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e : textStoreService.readAllByField(TYPE, LIMITS_FIELD).entrySet()) {
            moved += moveLimits(e.getKey(), e.getValue());
            textStoreService.deleteByField(TYPE, e.getKey(), LIMITS_FIELD);
        }
        String off = textStoreService.read(TYPE, OFF_ENTITY, OFF_FIELD);
        if (off != null && !off.isBlank()) {
            UniverseConfig row = universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID)
                    .orElseGet(() -> UniverseConfig.builder().universeId(UniverseConfig.DEPLOYMENT_ROW_ID).build());
            if (row.getTriggerOffMarked() == null) {
                row.setTriggerOffMarked(Boolean.TRUE);
                row.setTriggerOffUntil(offUntil(off));
                universeConfigRepository.save(row);
                moved++;
            }
            textStoreService.deleteByField(TYPE, OFF_ENTITY, OFF_FIELD);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private int moveLimits(String universeKey, String json) {
        Long universeId = longOf(universeKey);
        if (universeId == null || universeId == UniverseConfig.DEPLOYMENT_ROW_ID
                || universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
            return 0;
        }
        Integer cron = positiveAt(json, "minCronIntervalMinutes");
        Integer interval = positiveAt(json, "apiMinIntervalSeconds");
        Integer perHour = positiveAt(json, "apiMaxPerHour");
        if (cron == null && interval == null && perHour == null) {
            return 0;
        }
        UniverseConfig row = universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
        if (row.getTriggerMinCronIntervalMinutes() != null || row.getTriggerApiMinIntervalSeconds() != null
                || row.getTriggerApiMaxPerHour() != null) {
            return 0;
        }
        row.setTriggerMinCronIntervalMinutes(cron);
        row.setTriggerApiMinIntervalSeconds(interval);
        row.setTriggerApiMaxPerHour(perHour);
        universeConfigRepository.save(row);
        return 1;
    }

    // 끝을 모르거나 읽지 못하면 null — 옛 코드도 끝을 모르는 꺼짐으로 읽었다.
    private static LocalDateTime offUntil(String text) {
        if (OFF_UNTIL_UNKNOWN.equals(text.strip())) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Integer positiveAt(String json, String key) {
        try {
            JsonNode node = JsonMappers.DEFAULT.readTree(json).path(key);
            return node.isInt() && node.asInt() > 0 ? node.asInt() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static Long longOf(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
