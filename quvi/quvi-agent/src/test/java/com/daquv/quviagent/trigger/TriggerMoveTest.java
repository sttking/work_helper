package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.ZoneId;

/**
 * invariant — a Conversation Trigger of quvi-data is moved once to quring's trigger with its Universe, owner, name,
 * first message, event and on or off; one that cannot be carried is left with its reason, and what has no counterpart is
 * named, never dropped silently. A schedule is not fired by the move, a one-time trigger fires once and switches itself
 * off, and a call trigger answers at its former id with its old key in either header. The original is never changed, and
 * running the move again moves nothing twice.
 *
 * Rule: PTG-I12, PTG-I13, PTG-C5, PTG-A4
 */
@SpringBootTest
class TriggerMoveTest extends TriggerRig {

    private static final String TYPE = "CONVERSATION_TRIGGER";

    private TriggerMove move;
    private String callKey;
    private final String cronId = id();
    private final String denseId = id();
    private final String onceId = id();
    private final String pastOnceId = id();
    private final String apiId = id();
    private final String botId = id();
    private final String recipientsId = id();
    private final String noOwnerId = id();

    @BeforeEach
    void fresh() {
        clean();
        jdbc.update("DELETE FROM quvi_text_store WHERE entity_type = ?", TYPE);
        jdbc.update("DELETE FROM quvi_conversation_trigger_run");
        move = new TriggerMove(jdbc, records(), JsonMappers.DEFAULT, Clock.systemUTC());
        callKey = CallKeys.issue().key();
    }

    @Test
    void whatCanBeCarriedMoves_theRestIsLeftWithItsReason_andNothingIsDroppedSilently() throws Exception {
        store(List.of(
                def(cronId, "Morning check", "CRON", d -> d.put("cron", "0 0 9 * * *")),
                def(denseId, "Every five", "CRON", d -> d.put("cron", "0 */5 * * * *")),
                def(onceId, "Remind me", "ONCE", d -> d.put("fireAt", "2099-01-01T10:00:00")),
                def(pastOnceId, "Too late", "ONCE", d -> d.put("fireAt", "2020-01-01T10:00:00")),
                def(apiId, "From the ERP", "API", d -> {
                    d.put("apiKeyHash", CallKeys.hash(callKey));
                    d.put("apiKeyTail", callKey.substring(callKey.length() - 4));
                    d.put("passRequestBody", false);
                }),
                def(botId, "Tidy the layer", "CRON", d -> {
                    d.put("cron", "0 0 3 * * *");
                    d.put("agent", "QUVI_BOT");
                }),
                def(recipientsId, "Tell the team", "CRON", d -> {
                    d.put("cron", "0 30 8 * * *");
                    d.put("recipientIds", List.of("r1"));
                    d.put("responsePrompt", "Did you handle it?");
                }),
                def(noOwnerId, "Nobody's", "CRON", d -> {
                    d.put("cron", "0 0 8 * * *");
                    d.remove("ownerUserId");
                })));
        run(cronId, "2026-12-17T09:00:00", "workflow-old-1", "COMPLETED");

        TriggerMove.Counts counts = move.run();

        assertThat(counts).isEqualTo(new TriggerMove.Counts(5, 3, 0));
        QuringTrigger cron = movedTrigger(cronId);
        assertThat(cron.getOwnerId()).isEqualTo(OWNER);
        assertThat(cron.getUniverseId()).isEqualTo(UNIVERSE);
        assertThat(cron.getName()).isEqualTo("Morning check");
        assertThat(cron.getSourceKind()).isEqualTo(TriggerSourceKind.SCHEDULE);
        assertThat(cron.getCron()).isEqualTo("0 0 9 * * *");
        assertThat(cron.getSkill()).as("a moved trigger has no Skill").isNull();
        assertThat(cron.on()).isTrue();
        assertThat(cron.getNextFireAt()).as("the move never fires; the first time is after it").isAfter(utcNow());
        assertThat(records().message(cron.getTriggerId())).isEqualTo("Check yesterday's sales.");
        assertThat(records().latest(cron.getTriggerId(), 5)).singleElement().satisfies(f -> {
            assertThat(f.getStatus()).isEqualTo(FireStatus.DONE);
            assertThat(f.getWorkflowId()).isEqualTo("workflow-old-1");
            assertThat(f.getFiredAt()).as("KST read as KST").isEqualTo(LocalDateTime.of(2026, 12, 17, 0, 0));
        });

        QuringTrigger dense = movedTrigger(denseId);
        assertThat(dense.on()).isFalse();
        assertThat(dense.getDisabledReason()).contains("15 minutes");

        QuringTrigger once = movedTrigger(onceId);
        assertThat(once.getSourceKind()).isEqualTo(TriggerSourceKind.ONCE);
        assertThat(once.getNextFireAt()).isEqualTo(LocalDateTime.of(2099, 1, 1, 1, 0));

        QuringTrigger api = movedTrigger(apiId);
        assertThat(api.getSourceKind()).isEqualTo(TriggerSourceKind.CALL);
        assertThat(api.getCallKeyHash()).isEqualTo(CallKeys.hash(callKey));
        assertThat(api.getCallKeyLast4()).isEqualTo(callKey.substring(callKey.length() - 4));
        assertThat(api.readsBody()).isFalse();

        assertThat(left(botId)).contains("console conversation");
        assertThat(left(pastOnceId)).contains("passed");
        assertThat(left(noOwnerId)).contains("no owner");
        assertThat(triggers.findByLegacyId(botId)).isEmpty();

        QuringTriggerMove recipients = moveRow(recipientsId);
        assertThat(recipients.getOutcome()).isEqualTo(QuringTriggerMove.Outcome.MOVED);
        assertThat(recipients.getLeftOut()).contains("recipientIds").contains("responsePrompt");

        JsonNode listed = JsonMappers.DEFAULT.readTree(new ListTriggersTool(service(Clock.systemUTC()), OWNER,
                ZoneId.of("Asia/Seoul")).execute(null, "c1", ListTriggersTool.NAME, Map.of())).path("data");
        assertThat(listed.path("triggers")).hasSize(5);
        JsonNode former = listed.path("movedFromConversationTrigger");
        assertThat(former).as("the owner reads what became of each original, left ones included").hasSize(7);
        assertThat(former.toString()).contains("console conversation").contains("settingsNotCarried");
    }

    @Test
    void anOriginalIsMovedOnce_whateverTheNumberOfStarts_andIsNeverChanged() {
        store(List.of(def(cronId, "Morning check", "CRON", d -> d.put("cron", "0 0 9 * * *")),
                def(botId, "Tidy", "CRON", d -> d.put("agent", "QUVI_BOT"))));
        String before = jdbc.queryForList("SELECT content FROM quvi_text_store WHERE entity_type = ? AND "
                + "field_name = 'triggers' ORDER BY seq", String.class, TYPE).toString();

        TriggerMove.Counts first = move.run();
        TriggerMove.Counts second = new TriggerMove(jdbc, records(), JsonMappers.DEFAULT, Clock.systemUTC()).run();

        assertThat(first).isEqualTo(new TriggerMove.Counts(1, 1, 0));
        assertThat(second).isEqualTo(new TriggerMove.Counts(0, 0, 2));
        assertThat(triggers.countByOwnerId(OWNER)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT content FROM quvi_text_store WHERE entity_type = ? AND "
                + "field_name = 'triggers' ORDER BY seq", String.class, TYPE).toString()).isEqualTo(before);
    }

    @Test
    void aMovedCallTriggerAnswersAtItsFormerId_withTheOldKeyInEitherHeader() {
        store(List.of(def(apiId, "From the ERP", "API", d -> {
            d.put("apiKeyHash", CallKeys.hash(callKey));
            d.put("apiKeyTail", callKey.substring(callKey.length() - 4));
            d.put("passRequestBody", false);
        })));
        move.run();
        QuringTrigger moved = movedTrigger(apiId);
        TriggerCalls calls = new TriggerCalls(records(), firing(), JsonMappers.DEFAULT, Clock.systemUTC());

        TriggerCalls.Answer wrong = calls.call(apiId, CallKeys.issue().key(), () -> new byte[0]);
        TriggerCalls.Answer unknown = calls.call(id(), callKey, () -> new byte[0]);
        // the old setting passed no body, so a body that is not JSON is not read and answers 202 like before
        TriggerCalls.Answer answer = calls.call(apiId, callKey, () -> "not json".getBytes(StandardCharsets.UTF_8));

        assertThat(wrong.status()).isEqualTo(401);
        assertThat(unknown).isEqualTo(wrong);
        assertThat(answer.status()).isEqualTo(202);
        assertThat(answer.moved()).isTrue();
        assertThat(answer.workflowId()).isNotNull();
        assertThat(opened.starts).singleElement().satisfies(s -> {
            assertThat(s.owner()).isEqualTo(OWNER);
            assertThat(s.triggerId()).isEqualTo(moved.getTriggerId());
            assertThat(s.text()).doesNotContain("not json").doesNotContain("Skill");
        });
        assertThat(calls.call(String.valueOf(moved.getTriggerId()), callKey, () -> new byte[0]).status())
                .as("the new id answers too; the 60 seconds of one call each applies").isEqualTo(429);
    }

    @Test
    void theOldKeyIsReadFromAuthorizationBearerAsQuviDataCallersSendIt() {
        store(List.of(def(apiId, "From the ERP", "API", d -> d.put("apiKeyHash", CallKeys.hash(callKey)))));
        move.run();
        TriggerCallController controller = new TriggerCallController(new TriggerCalls(records(), firing(),
                JsonMappers.DEFAULT, Clock.systemUTC()));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/triggers/" + apiId + "/fire");
        request.setContent("{}".getBytes(StandardCharsets.UTF_8));

        var wrongScheme = controller.fire(apiId, null, "Basic " + callKey, request);
        var accepted = controller.fire(apiId, null, "Bearer " + callKey, request);

        assertThat(wrongScheme.getStatusCode().value()).isEqualTo(401);
        assertThat(accepted.getStatusCode().value()).isEqualTo(202);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) accepted.getBody();
        assertThat(body).containsEntry("success", true).containsKeys("fireId", "workflowId", "data");
    }

    @Test
    void aMovedScheduleIsNotFiredByTheMove_andAMovedOneTimeFiresOnceThenSwitchesItselfOff() {
        store(List.of(def(cronId, "Morning check", "CRON", d -> d.put("cron", "0 0 9 * * *")),
                def(onceId, "Remind me", "ONCE", d -> d.put("fireAt", "2099-01-01T10:00:00"))));
        move.run();
        TriggerScheduler scheduler = new TriggerScheduler(records(), TriggerConfig.sources(finished), firing(),
                TriggerScheduler.Lease.ALWAYS, Clock.systemUTC(), 20, 0, 60_000);

        scheduler.runTick();
        assertThat(opened.starts).as("nothing fires on the move").isEmpty();

        QuringTrigger once = movedTrigger(onceId);
        jdbc.update("UPDATE quring_trigger SET next_fire_at = ? WHERE trigger_id = ?", utcNow().minusMinutes(1),
                once.getTriggerId());
        scheduler.runTick();
        scheduler.runTick();

        assertThat(opened.starts).as("one time, once").singleElement()
                .satisfies(s -> assertThat(s.triggerId()).isEqualTo(once.getTriggerId()));
        assertThat(movedTrigger(onceId).on()).isFalse();
        assertThat(movedTrigger(onceId).getDisabledReason()).contains("one time");
    }

    // ===== 받침 =====

    private QuringTrigger movedTrigger(String legacyId) {
        return triggers.findByLegacyId(legacyId).orElseThrow(() -> new AssertionError("not moved: " + legacyId));
    }

    private QuringTriggerMove moveRow(String legacyId) {
        return records().movesOf(OWNER).stream().filter(m -> m.getLegacyId().equals(legacyId)).findFirst()
                .orElseThrow(() -> new AssertionError("no result: " + legacyId));
    }

    private String left(String legacyId) {
        QuringTriggerMove row = jdbc.query("SELECT outcome, reason FROM quring_trigger_move WHERE legacy_id = ?",
                rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    return QuringTriggerMove.builder().outcome(QuringTriggerMove.Outcome.valueOf(rs.getString(1)))
                            .reason(rs.getString(2)).build();
                }, legacyId);
        assertThat(row).as("a result for " + legacyId).isNotNull();
        assertThat(row.getOutcome()).isEqualTo(QuringTriggerMove.Outcome.LEFT);
        return row.getReason();
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private Map<String, Object> def(String id, String name, String mode, java.util.function.Consumer<Map<String, Object>> more) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", id);
        d.put("name", name);
        d.put("ownerUserId", OWNER);
        d.put("enabled", true);
        d.put("fireMode", mode);
        d.put("question", "Check yesterday's sales.");
        more.accept(d);
        return d;
    }

    // 정의 배열을 한 Universe 의 긴 글 칸에 4000 자 안의 조각으로 쓴다 — quvi-data 가 쓰는 꼴이다.
    private void store(List<Map<String, Object>> defs) {
        try {
            String text = JsonMappers.DEFAULT.writeValueAsString(defs);
            List<String> pieces = new ArrayList<>();
            for (int i = 0; i < text.length(); i += 3000) {
                pieces.add(text.substring(i, Math.min(text.length(), i + 3000)));
            }
            for (int seq = 0; seq < pieces.size(); seq++) {
                jdbc.update("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content) "
                        + "VALUES (?, ?, 'triggers', ?, ?)", TYPE, String.valueOf(UNIVERSE), seq, pieces.get(seq));
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private void run(String triggerId, String lastAttemptKst, String workflowId, String result) {
        jdbc.update("INSERT INTO quvi_conversation_trigger_run (trigger_id, universe_id, revision, last_attempt_at, "
                + "last_workflow_id, last_result, skipped_since_last_run) VALUES (?, ?, 0, ?, ?, ?, 0)", triggerId,
                UNIVERSE, java.sql.Timestamp.valueOf(LocalDateTime.parse(lastAttemptKst)), workflowId, result);
    }
}
