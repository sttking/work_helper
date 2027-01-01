package com.daquv.quviagent.trigger;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.CardLines;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import java.util.function.Function;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a person sees and changes only their own Conversation Triggers: another person's trigger id answers as
 * one that does not exist, and ListTriggers never lists another person's. One person holds at most 20. A schedule that
 * fires closer than 15 minutes apart anywhere in the coming year is refused. A call key is stored only as its SHA-256
 * and last four characters; the key itself goes only to the person who pressed the card that made it, never to the tool's
 * result, the stream or the Audit Log. A one-time trigger fires once at its time and stays off until it is given a new
 * one; minutes are counted from the approval.
 *
 * Rule: PTG-C2, PTG-I7, PTG-I19, PTG-I22, SEC-I9
 */
@SpringBootTest
@ExtendWith(InEnglish.class)
class TriggerServiceTest extends TriggerRig {

    private TriggerService service;

    @BeforeEach
    void fresh() {
        clean();
        service = service(Clock.systemUTC());
    }

    @Test
    void aPersonSeesAndChangesOnlyTheirOwnTriggers() throws Exception {
        QuringTrigger mine = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        QuringTrigger theirs = service.create(OTHER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();

        assertThat(service.list(OWNER)).extracting(QuringTrigger::getTriggerId)
                .containsExactly(mine.getTriggerId());
        for (Runnable touch : List.<Runnable>of(() -> service.owned(OWNER, theirs.getTriggerId()),
                () -> service.delete(OWNER, theirs.getTriggerId()),
                () -> service.disable(OWNER, theirs.getTriggerId()),
                () -> service.rotateKey(OWNER, theirs.getTriggerId()))) {
            assertThatThrownBy(touch::run).isInstanceOf(TriggerRefused.class)
                    .extracting(e -> ((TriggerRefused) e).code()).isEqualTo(TriggerRefused.NOT_FOUND);
        }
        assertThat(records().find(theirs.getTriggerId())).get().satisfies(t -> assertThat(t.on()).isTrue());

        String listed = new ListTriggersTool(service, OWNER, ZoneId.of("Asia/Seoul")).execute(null, "c1",
                ListTriggersTool.NAME, Map.of());
        JsonNode triggers = JsonMappers.DEFAULT.readTree(listed).path("data").path("triggers");
        assertThat(triggers).hasSize(1);
        assertThat(triggers.get(0).path("triggerId").asText()).isEqualTo(String.valueOf(mine.getTriggerId()));
        assertThat(listed).doesNotContain(String.valueOf(theirs.getTriggerId()));
    }

    @Test
    void onePersonHoldsAtMostTwenty() {
        for (int i = 0; i < TriggerService.MAX_PER_PERSON; i++) {
            service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null));
        }

        assertThatThrownBy(() -> service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)))
                .isInstanceOf(TriggerRefused.class).extracting(e -> ((TriggerRefused) e).code())
                .isEqualTo(TriggerRefused.LIMIT);
        assertThat(service.list(OWNER)).hasSize(TriggerService.MAX_PER_PERSON);
    }

    @Test
    void aScheduleCloserThanFifteenMinutesIsRefused_evenWhenOnlyOnePairIsClose() {
        for (String dense : List.of("0 */10 * * * *", "0 0,10 9 * * *", "* * * * * *")) {
            assertThatThrownBy(() -> service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.SCHEDULE, null, dense)))
                    .as(dense).isInstanceOf(TriggerRefused.class).hasMessageContaining("15 minutes");
        }
        for (String fine : List.of("0 */15 * * * *", "0 0 9 * * MON-FRI")) {
            assertThat(service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.SCHEDULE, null, fine)).trigger()
                    .getNextFireAt()).as(fine).isNotNull();
        }
        assertThatThrownBy(() -> service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.SCHEDULE, null,
                "0 9 * * *"))).as("five fields").isInstanceOf(TriggerRefused.class).hasMessageContaining("6-field");
    }

    @Test
    void theCallKeyIsKeptOnlyAsItsHashAndLastFour() {
        TriggerService.Created created = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null));
        String key = created.callKey();

        assertThat(key).startsWith(CallKeys.PREFIX);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM quring_trigger WHERE trigger_id = ?",
                created.trigger().getTriggerId());
        assertThat(row.values()).noneMatch(v -> v != null && v.toString().contains(key));
        assertThat(row.get("CALL_KEY_HASH")).isEqualTo(CallKeys.hash(key));
        assertThat(row.get("CALL_KEY_LAST4")).isEqualTo(key.substring(key.length() - 4));
        assertThat(service.list(OWNER).toString()).doesNotContain(key);

        String renewed = service.rotateKey(OWNER, created.trigger().getTriggerId());
        assertThat(CallKeys.matches(key, records().find(created.trigger().getTriggerId()).orElseThrow()
                .getCallKeyHash())).as("the old key stops working").isFalse();
        assertThat(CallKeys.matches(renewed, records().find(created.trigger().getTriggerId()).orElseThrow()
                .getCallKeyHash())).isTrue();
    }

    @Test
    void aTriggerLoadsOnlyASkillThePersonCanLoadNow() throws Exception {
        EditTriggerTool tool = new EditTriggerTool(service, OWNER, UNIVERSE, null, ZoneId.of("Asia/Seoul"),
                Set.of("Prospector", "Analysis Intent"), () -> false);

        String refused = tool.execute(null, "c1", EditTriggerTool.NAME, Map.of("op", "create", "name", "n",
                "source", "CALL", "skill", "Someone Else's Skill"));

        assertThat(ToolResponse.errorCode(refused)).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(ToolResponse.errorMessage(refused)).contains("Prospector").contains("Nothing was written");
        assertThat(service.list(OWNER)).isEmpty();
    }

    @Test
    void aCallKeyIsShownToThePersonWhoPressedTheCardAndNeverToTheModel() throws Exception {
        String made = pressAndReadKey(Map.of("op", "create", "name", "ERP", "source", "CALL", "message", "m"));
        QuringTrigger trigger = service.list(OWNER).get(0);
        assertThat(CallKeys.matches(made, trigger.getCallKeyHash())).isTrue();

        String renewed = pressAndReadKey(Map.of("op", "rotateKey", "triggerId", String.valueOf(trigger.getTriggerId())));
        assertThat(renewed).isNotEqualTo(made);
        assertThat(CallKeys.matches(renewed, service.owned(OWNER, trigger.getTriggerId()).getCallKeyHash())).isTrue();
    }

    /** Runs one op, approves its card, and returns the key the press was answered with. */
    private String pressAndReadKey(Map<String, Object> arguments) throws Exception {
        List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
        List<String> audit = new CopyOnWriteArrayList<>();
        CompletableFuture<Entry.Confirmation> card = new CompletableFuture<>();
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> audit.add(e.toString()));
        WorkflowControl control = new WorkflowControl("workflow-1", e -> {
            events.add(e);
            if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                card.complete(c);
            }
        });
        EditTriggerTool tool = new EditTriggerTool(service, OWNER, UNIVERSE, relay.gate(OWNER, "conv-1", McpClient.none()),
                ZoneId.of("Asia/Seoul"), Set.of(), () -> false);
        CompletableFuture<String> running = CompletableFuture.supplyAsync(
                () -> tool.execute(control, "c1", EditTriggerTool.NAME, arguments));

        assertThat(String.join("\n", card.get(10, TimeUnit.SECONDS).summary())).as("where it goes and what to do when it is lost")
                .contains("바깥 시스템의 설정에 넣을 값", "놓치면 이 트리거의 호출 key를 새로 바꾸면");
        DecisionResult pressed = relay.decide(card.get(10, TimeUnit.SECONDS).id(), Decision.APPROVE, OWNER);
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(pressed.issued()).as(result).hasSize(1);
        String key = pressed.issued().values().iterator().next();
        assertThat(key).startsWith(CallKeys.PREFIX);
        assertThat(result).doesNotContain(key);
        assertThat(JsonMappers.DEFAULT.readTree(result).path("data").path("trigger").path("callKeyLast4").asText())
                .isEqualTo(key.substring(key.length() - 4));
        assertThat(events.toString()).doesNotContain(key);
        assertThat(audit.toString()).doesNotContain(key);
        return key;
    }

    @Test
    void skillIsOptionalWhenMessageIsGiven() {
        TriggerService.Created created = service.create(OWNER, UNIVERSE, new TriggerService.Draft(
                "Main CI", TriggerSourceKind.CALL, null, null, null, "Check the failed main CI run."));

        assertThat(created.trigger().getSkill()).isNull();
        assertThat(service.message(created.trigger().getTriggerId())).isEqualTo("Check the failed main CI run.");

        assertThatThrownBy(() -> service.create(OWNER, UNIVERSE, new TriggerService.Draft(
                "Empty", TriggerSourceKind.CALL, null, null, null, "")))
                .isInstanceOf(TriggerRefused.class)
                .hasMessageContaining("either skill or message is required");

        assertThatThrownBy(() -> service.update(OWNER, created.trigger().getTriggerId(), new TriggerService.Draft(
                null, null, null, null, null, "")))
                .isInstanceOf(TriggerRefused.class)
                .hasMessageContaining("either skill or message is required");
    }

    @Test
    void aOneTimeTriggerFiresOnceAtItsTime_thenIsOffUntilItIsGivenANewTime() {
        LocalDateTime start = utcNow().truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime due = service.oneTime(null, 15);
        QuringTrigger once = service.create(OWNER, UNIVERSE, once(due)).trigger();
        long id = once.getTriggerId();

        assertThat(due).isBetween(start.plusMinutes(15), start.plusMinutes(16));
        tick(due.minusSeconds(1));
        assertThat(opened.starts).as("not before its time").isEmpty();
        tick(due.plusSeconds(1));
        tick(due.plusMinutes(1));
        assertThat(opened.starts).as("one time, once").singleElement().satisfies(s -> {
            assertThat(s.owner()).isEqualTo(OWNER);
            assertThat(s.text()).contains("Say again that the closing is due.");
        });
        assertThat(records().find(id)).get().satisfies(t -> assertThat(t.on()).isFalse());

        TriggerService later = service(at(due.plusMinutes(2)));
        assertThatThrownBy(() -> later.enable(OWNER, id)).isInstanceOf(TriggerRefused.class)
                .hasMessageContaining("its one time has passed");
        LocalDateTime again = due.plusHours(1);
        later.update(OWNER, id, once(again));
        later.enable(OWNER, id);
        tick(due.plusMinutes(30));
        assertThat(opened.starts).hasSize(1);
        tick(again.plusSeconds(1));
        assertThat(opened.starts).hasSize(2);
    }

    @Test
    void aOneTimeIsReadInSeoulUnlessItCarriesAnOffset_andAPassedOneIsRefusedBeforeAsking() {
        assertThat(service.oneTime("2099-01-31T15:00", null)).isEqualTo("2099-01-31T06:00:00");
        assertThat(service.oneTime("2099-01-31T15:00:00+00:00", null)).isEqualTo("2099-01-31T15:00:00");
        assertThatThrownBy(() -> service.oneTime("tomorrow", null)).isInstanceOf(TriggerRefused.class);
        assertThatThrownBy(() -> service.oneTime("2099-01-31T15:00", 15)).isInstanceOf(TriggerRefused.class);

        EditTriggerTool tool = new EditTriggerTool(service, OWNER, UNIVERSE, null, ZoneId.of("Asia/Seoul"), Set.of(),
                () -> false);
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(
                Map.of("op", "create", "name", "n", "source", "ONCE", "message", "m"),
                Map.of("op", "create", "name", "n", "source", "ONCE", "message", "m", "fireAt", "2020-01-01T09:00"),
                Map.of("op", "create", "name", "n", "source", "ONCE", "message", "m", "afterMinutes", 0),
                Map.of("op", "create", "name", "n", "source", "ONCE", "message", "m", "fireAt", "2999-01-01T09:00"),
                Map.of("op", "create", "name", "n", "source", "CALL", "message", "m", "afterMinutes", 5))) {
            // 관문이 null 이라, 묻기까지 갔으면 거절이 아니라 예외다.
            assertThat(ToolResponse.errorCode(tool.execute(null, "c1", EditTriggerTool.NAME, wrong)))
                    .as(wrong.toString()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
        assertThat(service.list(OWNER)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void minutesAreCountedFromTheApproval_andAGivenTimeStaysAsGiven() throws Exception {
        LocalDateTime start = LocalDateTime.of(2030, 1, 31, 6, 0);
        Clock clock = mock(Clock.class);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(clock.instant()).thenReturn(start.toInstant(ZoneOffset.UTC));
        LocalDateTime approved = start.plusMinutes(20);
        List<List<String>> cards = new ArrayList<>();
        ToolGate gate = mock(ToolGate.class);
        when(gate.confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any())).thenAnswer(asked -> {
            cards.add(CardLines.of((ConfirmCard) asked.getArgument(3)));
            when(clock.instant()).thenReturn(approved.toInstant(ZoneOffset.UTC));
            return ((Function<CardSecrets, String>) asked.getArgument(4)).apply(new CardSecrets(Map.of()));
        });
        TriggerService timed = service(clock);
        EditTriggerTool tool = new EditTriggerTool(timed, OWNER, UNIVERSE, gate, ZoneId.of("Asia/Seoul"), Set.of(),
                () -> false);

        tool.execute(null, "c1", EditTriggerTool.NAME, Map.of("op", "create", "name", "n", "source", "ONCE",
                "message", "m", "afterMinutes", 2));
        QuringTrigger made = timed.list(OWNER).get(0);
        assertThat(made.getNextFireAt()).as("the card waited longer than the minutes").isEqualTo(approved.plusMinutes(2));
        assertThat(cards.get(0)).anyMatch(line -> line.contains("2 min after you approve this"))
                .noneMatch(line -> line.contains("(Asia/Seoul)"));

        when(clock.instant()).thenReturn(start.toInstant(ZoneOffset.UTC));
        String id = String.valueOf(made.getTriggerId());
        tool.execute(null, "c2", EditTriggerTool.NAME, Map.of("op", "update", "triggerId", id, "afterMinutes", 1));
        assertThat(timed.owned(OWNER, made.getTriggerId()).getNextFireAt()).isEqualTo(approved.plusMinutes(1));
        assertThat(cards.get(1)).anyMatch(line -> line.endsWith(" → 1 min after you approve this"));

        when(clock.instant()).thenReturn(start.toInstant(ZoneOffset.UTC));
        String late = tool.execute(null, "c3", EditTriggerTool.NAME, Map.of("op", "update", "triggerId", id,
                "fireAt", "2030-01-31T15:10"));
        assertThat(cards.get(2)).anyMatch(line -> line.contains("2030-01-31 15:10:00 (Asia/Seoul)"));
        assertThat(ToolResponse.errorMessage(late)).as("a time the person set is not moved").contains("has passed");
        assertThat(timed.owned(OWNER, made.getTriggerId()).getNextFireAt()).isEqualTo(approved.plusMinutes(1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBlockedConversationMakesOnlyBlockedTriggers_andUnblocksNone() throws Exception {
        ToolGate gate = mock(ToolGate.class);
        when(gate.confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any()))
                .thenAnswer(asked -> ((Function<CardSecrets, String>) asked.getArgument(4))
                        .apply(new CardSecrets(Map.of())));
        EditTriggerTool open = new EditTriggerTool(service, OWNER, UNIVERSE, gate, ZoneId.of("Asia/Seoul"), Set.of(),
                () -> false);
        EditTriggerTool blocked = new EditTriggerTool(service, OWNER, UNIVERSE, gate, ZoneId.of("Asia/Seoul"),
                Set.of(), () -> true);

        open.execute(null, "c1", EditTriggerTool.NAME, Map.of("op", "create", "name", "open", "source", "CALL",
                "message", "m"));
        QuringTrigger unblocked = service.list(OWNER).get(0);
        assertThat(unblocked.blocksMerge()).as("off unless asked").isFalse();
        String id = String.valueOf(unblocked.getTriggerId());
        blocked.execute(null, "c2", EditTriggerTool.NAME, Map.of("op", "update", "triggerId", id, "message", "merge"));
        assertThat(service.owned(OWNER, unblocked.getTriggerId()).blocksMerge()).isTrue();

        String refused = blocked.execute(null, "c3", EditTriggerTool.NAME, Map.of("op", "update", "triggerId", id,
                "mergeBlocked", false));
        assertThat(ToolResponse.errorCode(refused)).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(service.owned(OWNER, unblocked.getTriggerId()).blocksMerge()).isTrue();

        open.execute(null, "c4", EditTriggerTool.NAME, Map.of("op", "update", "triggerId", id, "mergeBlocked", false));
        assertThat(service.owned(OWNER, unblocked.getTriggerId()).blocksMerge()).isFalse();
        blocked.execute(null, "c5", EditTriggerTool.NAME, Map.of("op", "rotateKey", "triggerId", id));
        assertThat(service.owned(OWNER, unblocked.getTriggerId()).blocksMerge()).isTrue();

        blocked.execute(null, "c6", EditTriggerTool.NAME, Map.of("op", "create", "name", "made", "source", "CALL",
                "message", "m", "mergeBlocked", true));
        assertThat(service.list(OWNER)).allMatch(QuringTrigger::blocksMerge);
    }

    private static TriggerService.Draft once(LocalDateTime fireAt) {
        return new TriggerService.Draft("Closing", TriggerSourceKind.ONCE, null, null, null,
                "Say again that the closing is due.", null, null, null, null, fireAt);
    }

    private static Clock at(LocalDateTime utc) {
        return Clock.fixed(utc.toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
    }

    private void tick(LocalDateTime utc) {
        Clock clock = at(utc);
        new TriggerScheduler(records(), TriggerConfig.sources(finished), firing(opened, clock),
                TriggerScheduler.Lease.ALWAYS, clock, 20, 0, 60_000).runTick();
    }

    @Test
    void aModelAndAnEffortBelongToTheTriggersOrchestratorAndGoWithIt() {
        TriggerService.Draft plain = draft(TriggerSourceKind.CALL, null, null);
        assertThatThrownBy(() -> service.create(OWNER, UNIVERSE, choosing(plain, null, "model-x", null)))
                .isInstanceOf(TriggerRefused.class).hasMessageContaining("name orchestrator");
        assertThatThrownBy(() -> service.create(OWNER, UNIVERSE, choosing(plain, "claude", null, "none")))
                .isInstanceOf(TriggerRefused.class);

        long id = service.create(OWNER, UNIVERSE, choosing(plain, "claude", "model-x", "low")).trigger()
                .getTriggerId();
        assertThat(service.owned(OWNER, id)).extracting(QuringTrigger::getModel, QuringTrigger::getEffort)
                .containsExactly("model-x", "low");

        service.update(OWNER, id, changes(null, "model-y", null));
        assertThat(service.owned(OWNER, id)).extracting(QuringTrigger::getModel, QuringTrigger::getEffort)
                .containsExactly("model-y", "low");

        service.update(OWNER, id, changes(null, "default", null));
        assertThat(service.owned(OWNER, id)).extracting(QuringTrigger::getModel, QuringTrigger::getEffort)
                .containsExactly(null, "low");

        service.update(OWNER, id, changes("codex", null, null));
        assertThat(service.owned(OWNER, id)).extracting(QuringTrigger::getOrchestrator, QuringTrigger::getModel,
                QuringTrigger::getEffort).containsExactly("codex", null, null);

        service.update(OWNER, id, changes(null, "model-z", "high"));
        service.update(OWNER, id, changes("default", null, null));
        assertThat(service.owned(OWNER, id)).extracting(QuringTrigger::getOrchestrator, QuringTrigger::getModel,
                QuringTrigger::getEffort).containsExactly(null, null, null);
    }

    private static TriggerService.Draft choosing(TriggerService.Draft d, String orchestrator, String model,
                                                 String effort) {
        return new TriggerService.Draft(d.name(), d.source(), d.scope(), d.cron(), d.skill(), d.message(), orchestrator,
                null, null, null, null, model, effort);
    }

    private static TriggerService.Draft changes(String orchestrator, String model, String effort) {
        return new TriggerService.Draft(null, null, null, null, null, null, orchestrator, null, null, null, null, model,
                effort);
    }
}
