package com.daquv.quviagent.trigger;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * quvi-data 의 Conversation Trigger 를 트리거로 옮긴다 — 같은 DB 의 옛 표를 한 번 읽어 옛 id 마다 한 줄씩 옮기고, 옮긴 결과(옮기지
 * 않은 것과 그 까닭 포함)를 {@link QuringTriggerMove} 에 남긴다. 트리거가 런타임에 quvi-data 의 표를 읽는 길은 이것 하나다.
 *
 * <p>불변식: 원본을 쓰거나 지우지 않는다. 옛 id 마다 결과 줄을 먼저 넣은 쪽만 옮기므로 몇 번 돌든, 인스턴스가 여럿이든 한 트리거는
 * 한 번 옮겨진다 — 옮긴 뒤 옛 쪽에서 고친 것은 따라오지 않는다.
 */
@Slf4j
final class TriggerMove {

    private static final String ENTITY_TYPE = "CONVERSATION_TRIGGER";
    private static final String FIELD = "triggers";

    private final JdbcTemplate jdbc;
    private final TriggerRecords records;
    private final ObjectMapper json;
    private final Clock clock;

    /** @param clock UTC */
    TriggerMove(JdbcTemplate jdbc, TriggerRecords records, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.records = records;
        this.json = json;
        this.clock = clock;
    }

    /** @param moved 이번에 옮긴 수 @param left 이번에 옮기지 않기로 한 수 @param already 이미 결과가 있어 건너뛴 수 */
    record Counts(int moved, int left, int already) {
    }

    Counts run() {
        int moved = 0;
        int left = 0;
        int already = 0;
        for (String universe : universes()) {
            long universeId;
            try {
                universeId = Long.parseLong(universe);
            } catch (NumberFormatException e) {
                continue;
            }
            JsonNode list = definitions(universe);
            if (list == null) {
                continue;
            }
            Map<String, LegacyTrigger.Run> runs = runs(universeId);
            for (JsonNode def : list) {
                String id = def.path("id").asText(null);
                try {
                    LegacyTrigger.Plan plan = LegacyTrigger.plan(def, universeId,
                            runs.getOrDefault(id, LegacyTrigger.Run.NONE).withError(lastError(universe, id)),
                            LocalDateTime.now(clock));
                    if (plan == null) {
                        log.warn("[trigger-move] id 가 없거나 길어 옮길 수 없는 정의를 건너뛴다 (universeId={})", universeId);
                        continue;
                    }
                    switch (store(plan)) {
                        case MOVED -> moved++;
                        case LEFT -> left++;
                        default -> already++;
                    }
                } catch (RuntimeException e) {
                    log.warn("[trigger-move] 옮기지 못했다 — 다음 기동이 다시 본다 (universeId={}, id={}): {}", universeId, id,
                            e.toString());
                }
            }
        }
        if (moved + left > 0) {
            log.info("[trigger-move] quvi-data 의 Conversation Trigger 를 옮겼다 — 옮김 {}, 옮기지 않음 {}, 이미 옮겨 둠 {}",
                    moved, left, already);
        }
        return new Counts(moved, left, already);
    }

    private enum Stored { MOVED, LEFT, ALREADY }

    // 결과 줄을 먼저 넣은 쪽만 옮긴다 — 트리거·첫 말·마지막 발화는 같은 트랜잭션이라 결과 줄 없는 트리거도, 트리거 없는 MOVED 줄도 없다.
    private Stored store(LegacyTrigger.Plan plan) {
        if (records.moved(plan.legacyId())) {
            return Stored.ALREADY;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            records.inOneTransaction(() -> {
                records.addMove(QuringTriggerMove.builder().moveId(Ids.newLong()).legacyId(plan.legacyId())
                        .universeId(plan.universeId()).legacyName(plan.name()).ownerId(plan.ownerId())
                        .outcome(plan.moved() ? QuringTriggerMove.Outcome.MOVED : QuringTriggerMove.Outcome.LEFT)
                        .triggerId(plan.moved() ? plan.trigger().getTriggerId() : null)
                        .reason(TriggerRecords.cut(plan.reason(), 1000)).leftOut(TriggerRecords.cut(plan.leftOut(), 1000))
                        .movedAt(now).build());
                if (plan.moved()) {
                    records.save(plan.trigger(), plan.message());
                    if (plan.last() != null) {
                        records.addFire(plan.last());
                    }
                }
            });
        } catch (DataIntegrityViolationException taken) {
            return Stored.ALREADY;
        }
        return plan.moved() ? Stored.MOVED : Stored.LEFT;
    }

    // ===== 옛 표 읽기 =====

    private List<String> universes() {
        try {
            return jdbc.queryForList("SELECT DISTINCT entity_id FROM quvi_text_store WHERE entity_type = ? "
                    + "AND field_name = ? AND seq = 0", String.class, ENTITY_TYPE, FIELD);
        } catch (DataAccessException e) {
            log.warn("[trigger-move] quvi-data 의 긴 글 표를 읽지 못해 옮길 것이 없다고 본다: {}", e.toString());
            return List.of();
        }
    }

    /** @return 정의의 배열. 읽지 못하거나 배열이 아니면 null — 깨진 저장본은 옮기지 않고 그대로 둔다 */
    private JsonNode definitions(String universe) {
        try {
            String text = longText(universe, FIELD);
            if (text == null || text.isBlank()) {
                return null;
            }
            JsonNode root = json.readTree(text);
            return root.isArray() ? root : null;
        } catch (Exception e) {
            log.warn("[trigger-move] Universe {} 의 저장된 Trigger 를 읽지 못해 옮기지 않는다: {}", universe, e.toString());
            return null;
        }
    }

    private String lastError(String universe, String id) {
        if (id == null) {
            return null;
        }
        try {
            return longText(universe + ":" + id, "lastErrorReason");
        } catch (DataAccessException e) {
            return null;
        }
    }

    private String longText(String entityId, String field) {
        List<String> pieces = jdbc.queryForList("SELECT content FROM quvi_text_store WHERE entity_type = ? AND "
                + "entity_id = ? AND field_name = ? ORDER BY seq", String.class, ENTITY_TYPE, entityId, field);
        return pieces.isEmpty() ? null : String.join("", pieces.stream().map(p -> p == null ? "" : p).toList());
    }

    private Map<String, LegacyTrigger.Run> runs(long universeId) {
        Map<String, LegacyTrigger.Run> out = new HashMap<>();
        try {
            jdbc.query("SELECT trigger_id, last_attempt_at, last_workflow_id, last_result FROM "
                    + "quvi_conversation_trigger_run WHERE universe_id = ?", rs -> {
                Timestamp at = rs.getTimestamp("last_attempt_at");
                out.put(rs.getString("trigger_id"), new LegacyTrigger.Run(at == null ? null : at.toLocalDateTime(),
                        rs.getString("last_workflow_id"), rs.getString("last_result"), null));
            }, universeId);
        } catch (DataAccessException e) {
            // 실행 상태 표가 없는(옛 quvi-data 의) DB 는 상태 없이 옮긴다.
            log.info("[trigger-move] 실행 상태 표를 읽지 못해 마지막 실행 없이 옮긴다: {}", e.toString());
        }
        return out;
    }
}
