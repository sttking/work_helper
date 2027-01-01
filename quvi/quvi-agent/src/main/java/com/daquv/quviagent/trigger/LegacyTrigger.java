package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * quvi-data 의 Conversation Trigger 정의 하나(그 Universe 의 JSON 배열의 한 항목)를 읽어, 옮길 트리거와 그 마지막 실행 한 줄, 또는
 * 옮기지 않는 까닭으로 바꾼다 — DB 를 건드리지 않는다. 옛 시각은 KST, 새 시각은 UTC 벽시계다.
 *
 * <p>대응이 없는 설정(알림 받는 곳·응답 카드·보고서 공유)은 옮기지 않고 그 이름을 {@link Plan#leftOut} 에 적는다.
 */
final class LegacyTrigger {

    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

    /** 옛 쪽의 마지막 실행 상태 — 없으면 모든 칸이 null. 시각은 KST. */
    record Run(LocalDateTime lastAttemptAt, String lastWorkflowId, String lastResult, String lastErrorReason) {

        static final Run NONE = new Run(null, null, null, null);

        Run withError(String reason) {
            return new Run(lastAttemptAt, lastWorkflowId, lastResult, reason);
        }
    }

    /**
     * @param trigger 옮길 트리거. 옮기지 않으면 null
     * @param message 그 트리거의 첫 말
     * @param last    옮길 마지막 실행의 발화 줄. 없으면 null
     * @param reason  옮기지 않은 까닭, 또는 옮기되 끈 까닭. 그냥 옮겼으면 null
     * @param leftOut 옮기지 않은 설정의 이름들. 없으면 null
     */
    record Plan(String legacyId, Long universeId, String name, String ownerId, QuringTrigger trigger, String message,
                QuringTriggerFire last, String reason, String leftOut) {

        boolean moved() {
            return trigger != null;
        }
    }

    private LegacyTrigger() {
    }

    /** @return 정의에 id 가 없으면 null — 어느 줄로도 남길 수 없다 */
    static Plan plan(JsonNode def, long universeId, Run run, LocalDateTime nowUtc) {
        String id = text(def, "id");
        if (id == null || id.length() > 36) {
            return null;
        }
        String owner = text(def, "ownerUserId");
        String name = text(def, "name");
        String shown = name == null ? "Conversation Trigger " + id.substring(0, Math.min(8, id.length())) : name;
        shown = TriggerRecords.cut(shown, TriggerService.MAX_NAME);
        if ("QUVI_BOT".equals(text(def, "agent"))) {
            return left(id, universeId, shown, owner, "a trigger of the console conversation screen opens a turn "
                    + "there, which this agent has no counterpart of; it stays in the data agent");
        }
        if (owner == null) {
            return left(id, universeId, shown, owner, "it has no owner");
        }
        String question = text(def, "question");
        if (question == null) {
            return left(id, universeId, shown, owner, "it has no first message");
        }
        if (question.length() > TriggerService.MAX_MESSAGE) {
            return left(id, universeId, shown, owner, "its first message is over " + TriggerService.MAX_MESSAGE
                    + " characters");
        }
        boolean enabled = def.path("enabled").asBoolean(false);
        String mode = text(def, "fireMode");
        TriggerSourceKind kind;
        String cron = null;
        LocalDateTime next = null;
        String keyHash = null;
        String keyLast4 = null;
        String why = null;
        switch (mode == null ? "CRON" : mode) {
            case "CRON" -> {
                kind = TriggerSourceKind.SCHEDULE;
                cron = text(def, "cron");
                if (cron == null || !TriggerSchedules.valid(cron)) {
                    return left(id, universeId, shown, owner, "its cron is not a 6-field cron");
                }
                cron = cron.strip().replaceAll("\\s+", " ");
                if (cron.length() > 100 || TriggerSchedules.next(cron, nowUtc) == null) {
                    return left(id, universeId, shown, owner, "its cron never fires again");
                }
                String dense = TriggerSchedules.tooDense(cron, nowUtc);
                if (dense != null) {
                    enabled = false;
                    why = "switched off when moved: " + dense;
                }
                next = TriggerSchedules.next(cron, nowUtc);
            }
            case "ONCE" -> {
                kind = TriggerSourceKind.ONCE;
                LocalDateTime at = kst(def.get("fireAt"));
                if (at == null) {
                    return left(id, universeId, shown, owner, "its time is not readable");
                }
                if (!enabled || !at.isAfter(nowUtc)) {
                    return left(id, universeId, shown, owner, "its one time has passed or it was already off — it ran "
                            + "or was switched off in the data agent");
                }
                next = at;
            }
            case "API" -> {
                kind = TriggerSourceKind.CALL;
                keyHash = text(def, "apiKeyHash");
                if (keyHash == null || !SHA256_HEX.matcher(keyHash).matches()) {
                    return left(id, universeId, shown, owner, "its call key is not kept in a form that can be moved");
                }
                String tail = text(def, "apiKeyTail");
                keyLast4 = tail != null && tail.length() == 4 ? tail : null;
            }
            default -> {
                return left(id, universeId, shown, owner, "its event is not one this agent knows: " + mode);
            }
        }
        QuringTrigger trigger = QuringTrigger.builder().triggerId(Ids.newLong()).ownerId(owner).universeId(universeId)
                .name(shown).sourceKind(kind).cron(cron).callKeyHash(keyHash).callKeyLast4(keyLast4).legacyId(id)
                .passBody(kind == TriggerSourceKind.CALL ? (def.path("passRequestBody").asBoolean(false) ? 1 : 0) : null)
                .enabled(enabled).enabledAt(enabled ? nowUtc : null).nextFireAt(enabled ? next : null)
                .disabledReason(enabled || why == null ? null : why).failureCount(0).createdAt(nowUtc).updatedAt(nowUtc)
                .build();
        if (kind == TriggerSourceKind.CALL) {
            trigger.setNextFireAt(null);
        }
        return new Plan(id, universeId, shown, owner, trigger, question.strip(), last(trigger, run, nowUtc), why,
                leftOut(def));
    }

    private static Plan left(String id, long universeId, String name, String owner, String reason) {
        return new Plan(id, universeId, name, owner, null, null, null, reason, null);
    }

    // 옛 쪽에 마지막 실행이 있으면 발화 한 줄로 옮긴다 — 옛 쪽은 마지막 한 번만 들고 있어 이력은 이것 하나다.
    private static QuringTriggerFire last(QuringTrigger trigger, Run run, LocalDateTime nowUtc) {
        if (run.lastAttemptAt() == null && run.lastResult() == null) {
            return null;
        }
        String result = run.lastResult() == null ? "" : run.lastResult();
        FireStatus status;
        String reason = run.lastErrorReason();
        switch (result) {
            case "COMPLETED" -> status = FireStatus.DONE;
            case "FAILED" -> status = FireStatus.FAILED;
            case "SKIPPED" -> {
                status = FireStatus.REFUSED;
                reason = reason != null ? reason : "skipped: the turn before it was still running";
            }
            default -> {
                status = FireStatus.UNKNOWN;
                reason = reason != null ? reason : "its result was " + (result.isEmpty() ? "not known" : result)
                        + " when the trigger was moved from the data agent";
            }
        }
        LocalDateTime at = run.lastAttemptAt() == null ? nowUtc : utc(run.lastAttemptAt());
        String workflow = run.lastWorkflowId();
        return QuringTriggerFire.builder().fireId(Ids.newLong()).triggerId(trigger.getTriggerId())
                .eventKey(LEGACY_LAST).status(status).reason(TriggerRecords.cut(reason, 1000))
                .workflowId(workflow == null || workflow.length() > 64 ? null : workflow).firedAt(at).endedAt(at).build();
    }

    /** 옮긴 마지막 실행의 열쇠 — 이 트리거의 발화 가운데 옛 쪽에서 온 것은 이 하나다. */
    static final String LEGACY_LAST = "legacy:last";

    private static String leftOut(JsonNode def) {
        List<String> left = new ArrayList<>();
        if (def.path("recipientIds").isArray() && def.path("recipientIds").size() > 0) {
            left.add("recipientIds");
        }
        if (text(def, "responsePrompt") != null) {
            left.add("responsePrompt");
        }
        if (def.has("responseCard") && !def.path("responseCard").isNull() && !def.path("responseCard").asBoolean(true)) {
            left.add("responseCard");
        }
        if (def.path("reportShareUserIds").isArray() && def.path("reportShareUserIds").size() > 0) {
            left.add("reportShareUserIds");
        }
        JsonNode nodes = def.path("nodeOverrides");
        if (nodes.isObject() && nodes.size() > 0) {
            left.add("nodeOverrides");
        }
        return left.isEmpty() ? null : String.join(", ", left);
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull() || !v.isValueNode()) {
            return null;
        }
        String s = v.asText().strip();
        return s.isEmpty() ? null : s;
    }

    // 옛 시각을 KST 글("2026-12-18T10:00:00") 또는 [년,월,일,시,분(,초)] 로 읽어 UTC 로.
    private static LocalDateTime kst(JsonNode v) {
        try {
            if (v == null || v.isNull()) {
                return null;
            }
            if (v.isTextual()) {
                return utc(LocalDateTime.parse(v.asText().strip()));
            }
            if (v.isArray() && v.size() >= 5) {
                return utc(LocalDateTime.of(v.get(0).asInt(), v.get(1).asInt(), v.get(2).asInt(), v.get(3).asInt(),
                        v.get(4).asInt(), v.size() > 5 ? v.get(5).asInt() : 0));
            }
        } catch (RuntimeException unreadable) {
            return null;
        }
        return null;
    }

    private static LocalDateTime utc(LocalDateTime kst) {
        return kst.atZone(TriggerSchedules.ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
