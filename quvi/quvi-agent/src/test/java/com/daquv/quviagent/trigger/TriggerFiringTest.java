package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.session.TriggerTurns;
import com.daquv.quviagent.store.FinishedTurns.PersonTurn;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SubSessionStore;

/**
 * invariant — a Conversation Trigger fires at most once per event, however many instances see the event at the same
 * moment. Each fire checks its owner again at that moment: an owner whose account cannot be used gets no turn, and a
 * turn event the owner may not read (another person's turn, the owner neither a System Admin nor a Universe Admin
 * reaching its Universe) is skipped. A refused fire neither adds to the trigger's failures nor clears them, whatever
 * refused it. Five failures in a row switch the trigger off and say why, and the owner is told of the first of them and
 * of the switching off, not of each — of the first even when the trigger was already off as its turn ended, as a
 * one-time trigger always is. A turn a server restart cut off is not one of them: the fire waits for the turn that
 * continues it and takes that turn's end. A trigger opens its conversation on the orchestrator it holds, or on the
 * deployment's default when it holds none.
 *
 * Rule: AGH-C16, PTG-I9, PTG-I18, DEP-D26
 */
@SpringBootTest
class TriggerFiringTest extends TriggerRig {

    private TriggerService service;

    @BeforeEach
    void fresh() {
        clean();
        service = service(Clock.systemUTC());
    }

    @Test
    void twoInstancesSeeingTheSameEventOpenOneTurn() throws Exception {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        TriggerSource.TriggerEvent event = new TriggerSource.TriggerEvent("call:1", "Event: a call.", null);
        TriggerFiring a = firing();
        TriggerFiring b = firing();
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<TriggerFiring.Fired>> both = new ArrayList<>();
            for (TriggerFiring instance : List.of(a, b)) {
                Callable<TriggerFiring.Fired> fire = () -> {
                    go.await();
                    return instance.fire(trigger, event);
                };
                both.add(pool.submit(fire));
            }
            go.countDown();
            List<TriggerFiring.Outcome> outcomes = new ArrayList<>();
            for (Future<TriggerFiring.Fired> f : both) {
                outcomes.add(f.get().outcome());
            }
            assertThat(outcomes).containsExactlyInAnyOrder(TriggerFiring.Outcome.STARTED,
                    TriggerFiring.Outcome.ALREADY);
        } finally {
            pool.shutdownNow();
        }
        assertThat(opened.starts).hasSize(1);
        assertThat(records().claim(trigger, QuringTriggerFire.builder().fireId(1L)
                .triggerId(trigger.getTriggerId()).eventKey("call:1").status(FireStatus.STARTED).firedAt(utcNow()).build(),
                "x")).as("the event's row is taken")
                .isEmpty();
        assertThat(a.fire(trigger, event).outcome()).isEqualTo(TriggerFiring.Outcome.ALREADY);
        assertThat(opened.starts).hasSize(1);
    }

    @Test
    void theTurnRunsAsTheOwnerInTheTriggersUniverse_withTheSkillFirstThenTheMessageThenTheEvent() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();

        firing().fire(trigger, new TriggerSource.TriggerEvent("call:1", "Event: a call.", null));

        TriggerRig.Opened.Start start = opened.starts.get(0);
        assertThat(start.owner()).isEqualTo(OWNER);
        assertThat(start.universeId()).isEqualTo(UNIVERSE);
        assertThat(start.title()).isEqualTo("Read each turn");
        assertThat(start.text()).contains("Read each turn").contains("load the Skill \"Prospector\"");
        assertThat(start.text().indexOf("Prospector")).isLessThan(start.text().indexOf("Leave Suggestions."));
        assertThat(start.text().indexOf("Leave Suggestions.")).isLessThan(start.text().indexOf("Event: a call."));
    }

    @Test
    void aTriggerOpensItsConversationOnTheOrchestratorItHoldsAndOtherwiseOnTheDeploymentsDefault() {
        TriggerService.Draft onClaude = new TriggerService.Draft("Read each turn", TriggerSourceKind.CALL, null, null,
                "Prospector", "Leave Suggestions.", "Claude");
        QuringTrigger holding = service.create(OWNER, UNIVERSE, onClaude).trigger();
        QuringTrigger plain = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();

        firing().fire(holding, new TriggerSource.TriggerEvent("call:1", "x", null));
        firing().fire(plain, new TriggerSource.TriggerEvent("call:1", "x", null));

        assertThat(holding.getOrchestrator()).isEqualTo("claude");
        assertThat(opened.starts).extracting(TriggerRig.Opened.Start::orchestrator).containsExactly("claude", null);
    }

    @Test
    void anOrchestratorIsChangedAndSetBackToTheDefaultOnlyToAValueTheAppKnows() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();

        QuringTrigger changed = service.update(OWNER, trigger.getTriggerId(),
                new TriggerService.Draft(null, null, null, null, null, null, "codex"));
        assertThat(changed.getOrchestrator()).isEqualTo("codex");

        QuringTrigger back = service.update(OWNER, trigger.getTriggerId(),
                new TriggerService.Draft(null, null, null, null, null, null, "default"));
        assertThat(back.getOrchestrator()).isNull();

        assertThatThrownBy(() -> service.create(OWNER, UNIVERSE,
                new TriggerService.Draft("x", TriggerSourceKind.CALL, null, null, "Prospector", "m", "gemini")))
                .isInstanceOf(TriggerRefused.class);
    }

    @Test
    void anOwnerWhoseAccountCannotBeUsedGetsNoTurn() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", OWNER);

        TriggerFiring.Fired fired = firing().fire(trigger, new TriggerSource.TriggerEvent("call:1", "x", null));

        assertThat(fired.outcome()).isEqualTo(TriggerFiring.Outcome.REFUSED);
        assertThat(opened.starts).isEmpty();
        assertThat(records().fire(fired.fireId())).get().satisfies(f -> {
            assertThat(f.getStatus()).isEqualTo(FireStatus.REFUSED);
            assertThat(f.getReason()).contains("account");
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusalsOfTheOwnerNeverSwitchTheTriggerOff_whetherItsEventsNameATargetOrNot(boolean target) {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, new TriggerService.Draft("CI", TriggerSourceKind.CALL,
                null, null, null, "Handle it.", null, null, target ? "/issue" : null, null)).trigger();
        TriggerFiring firing = firing();
        opened.breaks = new IllegalStateException("down");
        firing.fire(trigger, onIssue("failed"));
        assertThat(failures(trigger)).isEqualTo(1);
        opened.breaks = null;

        opened.refuse = new TriggerTurns.Refused("universe.notYours", "the owner does not reach the Universe");
        for (int i = 0; i < TriggerService.FAILURE_LIMIT; i++) {
            assertThat(firing.fire(trigger, onIssue("universe-" + i)).outcome())
                    .isEqualTo(TriggerFiring.Outcome.REFUSED);
        }
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", OWNER);
        for (int i = 0; i < TriggerService.FAILURE_LIMIT; i++) {
            assertThat(firing.fire(trigger, onIssue("account-" + i)).outcome())
                    .isEqualTo(TriggerFiring.Outcome.REFUSED);
        }

        assertThat(failures(trigger)).as("a refusal neither adds nor clears").isEqualTo(1);
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().on()).isTrue();
        assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED);
    }

    @Test
    void aTurnTheOwnerMayNotReadIsSkipped_andAUniverseAdminReachingItsUniverseReadsIt() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.TURN_ENDED,
                TurnScope.UNIVERSE, null)).trigger();
        String others = turn(OTHER, UNIVERSE, "branch sales last month", true, null);
        PersonTurn turn = finished.personTurn(others).orElseThrow();
        TriggerFiring firing = firing();

        TriggerFiring.Fired skipped = firing.fire(trigger, new TriggerSource.TriggerEvent("turn:" + others, "x", turn));

        assertThat(skipped.outcome()).isEqualTo(TriggerFiring.Outcome.REFUSED);
        assertThat(opened.starts).isEmpty();
        assertThat(records().find(trigger.getTriggerId())).get()
                .satisfies(t -> assertThat(t.getFailureCount()).as("a turn out of sight is not a failure").isZero());

        TestPermissions.role(jdbc, OWNER, "UNIVERSE_ADMIN");
        String another = turn(OTHER, UNIVERSE, "branch sales this month", true, null);
        TriggerFiring.Fired read = firing.fire(trigger, new TriggerSource.TriggerEvent("turn:" + another, "x",
                finished.personTurn(another).orElseThrow()));

        assertThat(read.outcome()).isEqualTo(TriggerFiring.Outcome.STARTED);
        assertThat(opened.starts).hasSize(1);
    }

    @Test
    void fiveFailedFiresInARowSwitchTheTriggerOffAndSayWhy() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        opened.refuse = new TriggerTurns.Refused("session.invalid", "the conversation cannot open");
        TriggerFiring firing = firing();

        for (int i = 1; i <= TriggerService.FAILURE_LIMIT - 1; i++) {
            assertThat(firing.fire(trigger, new TriggerSource.TriggerEvent("call:" + i, "x", null)).outcome())
                    .isEqualTo(TriggerFiring.Outcome.FAILED);
        }
        assertThat(records().find(trigger.getTriggerId())).get().satisfies(t -> assertThat(t.on()).isTrue());

        firing.fire(trigger, new TriggerSource.TriggerEvent("call:last", "x", null));

        assertThat(records().find(trigger.getTriggerId())).get().satisfies(t -> {
            assertThat(t.on()).isFalse();
            assertThat(t.getDisabledReason()).contains("5 failures in a row").contains("session.invalid");
        });
        assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED,
                Entry.SystemMessage.TRIGGER_OFF);
    }

    @Test
    void aTurnThatEndsCompletedClearsTheFailures_andOneThatNeverReportsAnEndBecomesUnknown() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        opened.breaks = new IllegalStateException("down");
        TriggerFiring firing = firing();
        firing.fire(trigger, new TriggerSource.TriggerEvent("call:1", "x", null));
        opened.breaks = null;
        String done = turn(OWNER, UNIVERSE, "q", true, trigger.getTriggerId());
        TriggerFiring.Fired fired = firing.fire(trigger, new TriggerSource.TriggerEvent("call:2", "x", null));
        records().started(fired.fireId(), "c", done);

        firing.settle();

        assertThat(records().fire(fired.fireId())).get()
                .satisfies(f -> assertThat(f.getStatus()).isEqualTo(FireStatus.DONE));
        assertThat(records().find(trigger.getTriggerId())).get()
                .satisfies(t -> assertThat(t.getFailureCount()).isZero());

        String running = turn(OWNER, UNIVERSE, "q", false, trigger.getTriggerId());
        TriggerFiring.Fired waiting = firing.fire(trigger, new TriggerSource.TriggerEvent("call:3", "x", null));
        records().started(waiting.fireId(), "c", running);
        jdbc.update("UPDATE quring_trigger_fire SET fired_at = ? WHERE fire_id = ?",
                utcNow().minus(TriggerFiring.WAIT_FOR_END).minusMinutes(1), waiting.fireId());

        firing.settle();

        assertThat(records().fire(waiting.fireId())).get()
                .satisfies(f -> assertThat(f.getStatus()).isEqualTo(FireStatus.UNKNOWN));
    }

    @Test
    void aTurnARestartCutOffIsNoFailure_theFireTakesTheEndOfTheTurnThatContinuesIt() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        TriggerFiring firing = firing();
        for (boolean completes : new boolean[] {true, false}) {
            String session = "conv-cut-" + completes;
            store.open(session, null, "nativeloop", OWNER);
            long fire = fireOn(firing, trigger, session, turnIn(session, OWNER, "q", false, trigger.getTriggerId()));
            for (int cuts = 0; cuts < 2; cuts++) {
                end(records().fire(fire).orElseThrow().getWorkflowId(), "interrupted", "owner_lost");
                opened.continuing.add(session);
                firing.settle();
                assertThat(records().fire(fire).orElseThrow().getStatus()).as("about to go on")
                        .isEqualTo(FireStatus.STARTED);

                opened.continuing.remove(session);
                String next = continued(session, trigger);
                firing.settle();
                assertThat(records().fire(fire).orElseThrow()).satisfies(f -> {
                    assertThat(f.getStatus()).isEqualTo(FireStatus.STARTED);
                    assertThat(f.getWorkflowId()).isEqualTo(next);
                });
            }
            assertThat(failures(trigger)).isZero();

            end(records().fire(fire).orElseThrow().getWorkflowId(), completes ? "completed" : "failed", null);
            firing.settle();

            assertThat(records().fire(fire).orElseThrow().getStatus())
                    .isEqualTo(completes ? FireStatus.DONE : FireStatus.FAILED);
            assertThat(failures(trigger)).isEqualTo(completes ? 0 : 1);
        }
    }

    @Test
    void cutsThatAreNotContinuedNeverSwitchTheTriggerOff_evenWhenThePersonGoesOnInstead() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        TriggerFiring firing = firing();
        for (int i = 0; i <= TriggerService.FAILURE_LIMIT; i++) {
            String session = "conv-left-" + i;
            store.open(session, null, "nativeloop", OWNER);
            String cut = turnIn(session, OWNER, "q", false, trigger.getTriggerId());
            long fire = fireOn(firing, trigger, session, cut);
            end(cut, "interrupted", "restarted");
            if (i == 0) {
                turnIn(session, OWNER, "never mind", true, null);
            }

            firing.settle();

            assertThat(records().fire(fire).orElseThrow().getStatus()).isEqualTo(FireStatus.UNKNOWN);
        }
        assertThat(failures(trigger)).isZero();
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().on()).isTrue();
        assertThat(told).isEmpty();
    }

    @Test
    void turnsAPersonStoppedNeitherCountNorClearTheFailures() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        TriggerFiring firing = firing();
        assertThat(endedAs(firing, trigger, "conv-failed", "failed").getStatus()).isEqualTo(FireStatus.FAILED);
        assertThat(failures(trigger)).isEqualTo(1);

        for (int i = 0; i < TriggerService.FAILURE_LIMIT; i++) {
            assertThat(endedAs(firing, trigger, "conv-stopped-" + i, "interrupted")).satisfies(f -> {
                assertThat(f.getStatus()).isEqualTo(FireStatus.DONE);
                assertThat(f.getReason()).contains("stopped");
            });
        }

        assertThat(failures(trigger)).isEqualTo(1);
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().on()).isTrue();
        assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED);
    }

    @Test
    void aOneTimeTriggersFailedTurnIsToldToItsOwnerThoughTheTriggerIsAlreadyOff() {
        LocalDateTime fireAt = utcNow().plusMinutes(1);
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, new TriggerService.Draft("Closing",
                TriggerSourceKind.ONCE, null, null, null, "Say again that the closing is due.", null, null, null, null,
                fireAt)).trigger();
        Clock due = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(2));
        new TriggerScheduler(records(), TriggerConfig.sources(finished), firing(opened, due),
                TriggerScheduler.Lease.ALWAYS, due, 20, 0, 60_000).runTick();
        assertThat(opened.starts).hasSize(1);
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().on()).isFalse();

        failTurnOf(records().latest(trigger.getTriggerId(), 1).get(0).getFireId(), trigger, "conv-once");
        firing().settle();
        firing().settle();

        assertThat(told).containsExactly(new Told(Entry.SystemMessage.TRIGGER_FAILED, trigger.getTriggerId(),
                "conv-once", "the turn ended failed"));
    }

    @Test
    void anInstanceThatLosesThePlaceDuringATickLeavesTheRestToTheOther() {
        LocalDateTime fireAt = utcNow().plusMinutes(1);
        for (String name : List.of("First", "Second")) {
            service.create(OWNER, UNIVERSE, new TriggerService.Draft(name, TriggerSourceKind.ONCE, null, null, null,
                    "Say that the closing is due.", null, null, null, null, fireAt));
        }
        Clock due = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(2));
        TriggerScheduler losing = new TriggerScheduler(records(), TriggerConfig.sources(finished), firing(opened, due),
                TriggerScheduler.Lease.ALWAYS, due, 20, 0, 60_000);
        losing.onlyWhile(() -> opened.starts.isEmpty());

        losing.runTick();
        assertThat(opened.starts).hasSize(1);

        new TriggerScheduler(records(), TriggerConfig.sources(finished), firing(opened, due),
                TriggerScheduler.Lease.ALWAYS, due, 20, 0, 60_000).runTick();
        assertThat(opened.starts).extracting(Opened.Start::title).containsExactlyInAnyOrder("First", "Second");
    }

    @Test
    void turnsThatFailAfterTheOwnerSwitchedTheTriggerOffAreToldOnce() {
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null)).trigger();
        TriggerFiring firing = firing();
        long first = firing.fire(trigger, new TriggerSource.TriggerEvent("call:1", "x", null)).fireId();
        long second = firing.fire(trigger, new TriggerSource.TriggerEvent("call:2", "x", null)).fireId();
        records().switchOff(trigger, "its owner switched it off", utcNow());

        failTurnOf(first, trigger, "conv-off-1");
        firing.settle();
        failTurnOf(second, trigger, "conv-off-2");
        firing.settle();

        assertThat(failures(trigger)).isEqualTo(2);
        assertThat(told).extracting(Told::code, Told::session)
                .containsExactly(tuple(Entry.SystemMessage.TRIGGER_FAILED, "conv-off-1"));
    }

    private void failTurnOf(long fire, QuringTrigger trigger, String session) {
        store.open(session, null, "nativeloop", OWNER);
        String workflow = turnIn(session, OWNER, "q", false, trigger.getTriggerId());
        records().started(fire, session, workflow);
        end(workflow, "failed", null);
    }

    private static TriggerSource.TriggerEvent onIssue(String key) {
        return new TriggerSource.TriggerEvent("call:" + key, TriggerSource.item("issue", key), "x", null);
    }

    private QuringTriggerFire endedAs(TriggerFiring firing, QuringTrigger trigger, String session, String status) {
        store.open(session, null, "nativeloop", OWNER);
        String workflow = turnIn(session, OWNER, "q", false, trigger.getTriggerId());
        long fire = fireOn(firing, trigger, session, workflow);
        end(workflow, status, null);
        firing.settle();
        return records().fire(fire).orElseThrow();
    }

    private long fireOn(TriggerFiring firing, QuringTrigger trigger, String session, String workflow) {
        long fire = firing.fire(trigger, new TriggerSource.TriggerEvent("call:" + workflow, "x", null)).fireId();
        records().started(fire, session, workflow);
        return fire;
    }

    private String continued(String session, QuringTrigger trigger) {
        store.stampNextStarter(session, new SessionStore.TurnStarter(SubSessionStore.STARTED_BY_RESTART, null));
        return turnIn(session, OWNER, "carry on", false, trigger.getTriggerId());
    }

    private void end(String workflow, String status, String reason) {
        jdbc.update("UPDATE quring_workflow SET workflow_status = ?, interrupted_reason = ?, workflow_end = ?"
                + " WHERE workflow_id = ?", status, reason, utcNow(), workflow);
    }

    private int failures(QuringTrigger trigger) {
        return records().find(trigger.getTriggerId()).orElseThrow().getFailureCount();
    }
}
