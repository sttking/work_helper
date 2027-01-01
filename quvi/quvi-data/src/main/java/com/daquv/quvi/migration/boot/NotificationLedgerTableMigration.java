package com.daquv.quvi.migration.boot;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.notification.NotificationLedger;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Notification 장부를 text_store(NOTIFICATION, "ledger")의 Universe 한 칸에서 받는 곳마다의 행으로 한 번 옮기고 옛 칸을 지운다.
 * 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 오늘(KST)이 아닌 날의 수는 옮기지 않는다 — 다음 자리 잡기가
 * 어차피 걷는다. 중복 판정 기간이 지난 지문도 다음 자리 잡기가 걷는다.
 *
 * <p>함정: 안 옮기면 업그레이드한 날 중복 억제와 하루 상한이 한 번 풀리고, 아직 보고하지 않은 보류 건수가 사라진다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 장부가 옮겨지지 못한다. 모든
 * instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationLedgerTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "notification-ledger-tables";
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String LEDGER_FIELD = "ledger";

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final NotificationLedger ledger;
    private final NamedLock lock;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = migrate(Instant.now());
            if (moved != null && moved > 0) {
                log.info("[NotificationLedgerTable] Universe {}개의 Notification 장부를 표로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 옮긴 값과 지운 칸은 함께 물러났다.
            log.error("[NotificationLedgerTable] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    // 잠금을 먼저 잡고 표시를 다시 본다 — 동시에 뜬 다른 instance 가 끝낸 뒤라면, 그쪽이 옮긴 수에 한 번 더 더하지 않는다.
    Integer migrate(Instant now) {
        return lock.inLock(SchedulerLock.LOCK_NOTIFICATION, () -> {
            if (startupCorrections.done(MARKER_ID)) {
                return 0;
            }
            LocalDate today = LocalDate.ofInstant(now, ProductZone.ZONE);
            int moved = 0;
            for (Map.Entry<String, String> cell
                    : textStoreService.readAllByField(TextStoreEntityType.NOTIFICATION, LEDGER_FIELD).entrySet()) {
                Long universeId = parseLong(cell.getKey());
                JsonNode recipients = parse(cell.getValue()).path("recipients");
                if (universeId != null && recipients.isObject()) {
                    recipients.fields().forEachRemaining(r -> restore(universeId, r.getKey(), r.getValue(), today));
                    moved++;
                }
                // 읽지 못하는 칸도 지운다 — 옛 코드도 그런 장부는 새로 시작했다.
                textStoreService.deleteByField(TextStoreEntityType.NOTIFICATION, cell.getKey(), LEDGER_FIELD);
            }
            startupCorrections.markDone(MARKER_ID);
            return moved;
        });
    }

    private void restore(Long universeId, String recipientKey, JsonNode rs, LocalDate today) {
        int count = today.toString().equals(rs.path("day").asText(null)) ? Math.max(rs.path("count").asInt(0), 0) : 0;
        Map<String, Instant> sent = new LinkedHashMap<>();
        rs.path("sent").fields().forEachRemaining(e -> {
            if (e.getValue().canConvertToLong()) {
                sent.put(e.getKey(), Instant.ofEpochMilli(e.getValue().asLong()));
            }
        });
        Map<Reason, Integer> held = new EnumMap<>(Reason.class);
        rs.path("held").fields().forEachRemaining(e -> {
            Reason reason = reasonOf(e.getKey());
            if (reason != null && e.getValue().asInt(0) > 0) {
                held.put(reason, e.getValue().asInt());
            }
        });
        ledger.restore(universeId, recipientKey, today, count, sent, held);
    }

    private static Long parseLong(String raw) {
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static JsonNode parse(String json) {
        try {
            JsonNode node = json == null ? null : JsonMappers.DEFAULT.readTree(json);
            return node == null ? JsonMappers.DEFAULT.missingNode() : node;
        } catch (Exception e) {
            return JsonMappers.DEFAULT.missingNode();
        }
    }

    // 걷힌 사유의 옛 수는 옮기지 않는다.
    private static Reason reasonOf(String name) {
        try {
            return Reason.valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
