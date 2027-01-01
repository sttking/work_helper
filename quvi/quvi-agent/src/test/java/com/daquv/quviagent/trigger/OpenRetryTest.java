package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.session.TriggerTurns;

/**
 * incident — 2026-12-25 (#12493): one exception while a trigger opened its conversation dropped the event for good and
 * left only the exception's class name. An event whose turn surely did not start is tried again until it runs once, is
 * tried a set number of times at most, and never runs twice; one whose turn may have started is not tried again. The
 * reason that is left names the causes and carries no secret.
 *
 * Rule: PTG-I23, DEP-D26
 */
@SpringBootTest
class OpenRetryTest extends TriggerRig {

    private final TestClock clock = new TestClock(Instant.now());
    private TriggerFiring firing;

    @BeforeEach
    void fresh() {
        clean();
        firing = firing(opened, clock);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anEventWhoseFirstTryFailsRunsOnceAndCountsNoFailure(boolean target) {
        QuringTrigger trigger = trigger(target);
        opened.breaks = notOpened();
        TriggerFiring.Fired fired = event(trigger, 1);
        opened.breaks = null;

        assertThat(fired.outcome()).isEqualTo(TriggerFiring.Outcome.QUEUED);
        assertThat(fire(fired).getReason()).contains("tried again").contains("no sandbox");
        firing.serveQueues();
        assertThat(opened.starts).as("not before its time").isEmpty();

        clock.advance(TriggerFiring.RETRY_AFTER.get(0));
        // 다른 인스턴스도 같은 DB 를 본다.
        firing(opened, clock).serveQueues();
        for (int i = 0; i < 5; i++) {
            firing.serveQueues();
            clock.advance(Duration.ofMinutes(10));
        }

        assertThat(opened.starts).singleElement().satisfies(s -> assertThat(s.text()).contains("\"n\":1"));
        assertThat(opened.nexts).isEmpty();
        assertThat(fire(fired)).satisfies(f -> {
            assertThat(f.getStatus()).isEqualTo(FireStatus.STARTED);
            assertThat(f.getSessionId()).isEqualTo("c-trigger-1");
            assertThat(f.getReason()).isNull();
            assertThat(f.getRetryAt()).isNull();
        });
        assertThat(failures(trigger)).isZero();
        assertThat(told).isEmpty();
        assertThat(blocks()).isZero();
        assertThat(event(trigger, 1).outcome()).isEqualTo(TriggerFiring.Outcome.ALREADY);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anEventThatKeepsFailingEndsAsOneFailureWhoseCauseTheOwnerIsTold(boolean target) {
        QuringTrigger trigger = trigger(target);
        opened.breaks = notOpened();
        TriggerFiring.Fired fired = event(trigger, 1);
        for (Duration wait : TriggerFiring.RETRY_AFTER) {
            assertThat(fire(fired).getStatus()).isEqualTo(FireStatus.QUEUED);
            clock.advance(wait);
            firing.serveQueues();
        }

        assertThat(fire(fired).getStatus()).isEqualTo(FireStatus.FAILED);
        String reason = fire(fired).getReason();
        assertThat(reason).contains("in 5 tries").contains("IllegalStateException: the session did not open")
                .contains("SandboxGone: no sandbox").doesNotContain("abc123");
        assertThat(failures(trigger)).isEqualTo(1);
        assertThat(told).singleElement().satisfies(t -> {
            assertThat(t.code()).isEqualTo(Entry.SystemMessage.TRIGGER_FAILED);
            assertThat(t.reason()).isEqualTo(reason);
        });
        opened.breaks = null;
        clock.advance(Duration.ofHours(1));
        firing.serveQueues();
        assertThat(opened.starts).isEmpty();
        assertThat(blocks()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aTurnThatMayHaveStartedIsNotOpenedAgain(boolean target) {
        QuringTrigger trigger = trigger(target);
        opened.breaks = new IllegalStateException("say was not answered");
        TriggerFiring.Fired fired = event(trigger, 1);
        opened.breaks = null;
        clock.advance(Duration.ofHours(1));
        firing.serveQueues();

        assertThat(fired.outcome()).isEqualTo(TriggerFiring.Outcome.FAILED);
        assertThat(fire(fired).getReason()).contains("IllegalStateException: say was not answered");
        assertThat(opened.starts).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anInstanceThatLosesThePlaceWhileItOpensThemLeavesTheRestToTheOther(boolean target) {
        opened.breaks = notOpened();
        event(trigger(target), 1);
        event(trigger(target), 1);
        opened.breaks = null;
        clock.advance(TriggerFiring.RETRY_AFTER.get(0));
        TriggerFiring losing = firing(opened, clock);
        losing.onlyWhile(() -> opened.starts.isEmpty());

        losing.serveQueues();
        assertThat(opened.starts).hasSize(1);

        firing.serveQueues();
        assertThat(opened.starts).hasSize(2);
    }

    @Test
    void laterEventsOfTheTargetWaitBehindTheOneThatIsTriedAgain() {
        QuringTrigger trigger = trigger(true);
        opened.breaks = notOpened();
        event(trigger, 1);
        opened.breaks = null;

        assertThat(event(trigger, 2).outcome()).isEqualTo(TriggerFiring.Outcome.QUEUED);
        clock.advance(TriggerFiring.RETRY_AFTER.get(0));
        firing.serveQueues();

        assertThat(opened.starts).singleElement()
                .satisfies(s -> assertThat(s.text()).containsSubsequence("\"n\":1", "\"n\":2"));
    }

    @Test
    void anEventWaitingToBeTriedAgainIsRefusedWhenItsTriggerIsSwitchedOff() {
        QuringTrigger trigger = trigger(false);
        opened.breaks = notOpened();
        TriggerFiring.Fired fired = event(trigger, 1);
        opened.breaks = null;
        service(clock).disable(OWNER, trigger.getTriggerId());
        service(clock).enable(OWNER, trigger.getTriggerId());
        clock.advance(Duration.ofHours(1));
        firing.serveQueues();

        assertThat(fire(fired).getStatus()).isEqualTo(FireStatus.REFUSED);
        assertThat(opened.starts).isEmpty();
        assertThat(blocks()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anEventWhoseOwnerLosesTheAccountBeforeTheNextTryIsRefusedAndCountsNoFailure(boolean target) {
        QuringTrigger trigger = trigger(target);
        opened.breaks = notOpened();
        TriggerFiring.Fired fired = event(trigger, 1);
        opened.breaks = null;
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", OWNER);
        clock.advance(TriggerFiring.RETRY_AFTER.get(0));
        firing.serveQueues();

        assertThat(fire(fired).getStatus()).isEqualTo(FireStatus.REFUSED);
        assertThat(opened.starts).isEmpty();
        assertThat(failures(trigger)).isZero();
        assertThat(told).isEmpty();
    }

    /**
     * The database goes away at every point of the opening in turn, and comes back: the event runs once or its owner is
     * told, whichever write was lost, and it never runs twice.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anEventWhoseOpeningADatabaseFaultCutsIsRunOnceOrToldWhereverTheFaultFalls(boolean target) {
        int ranAgain = 0;
        int toldOnly = 0;
        for (int writes = 0; ; writes++) {
            clean();
            opened.starts.clear();
            told.clear();
            QuringTrigger trigger = trigger(target);
            FailingAfter db = new FailingAfter(transactions, writes);
            boolean cut = false;
            try {
                event(firing(records(db), opened, clock), trigger, 1);
            } catch (CannotCreateTransactionException | TriggerTurns.NotOpened e) {
                cut = true;
            }
            cut |= db.failed;
            if (!cut) {
                break;
            }
            int before = opened.starts.size();
            // 읽는 출처는 자리를 옮기지 못했으니 같은 사건을 다시 낸다.
            event(trigger, 1);
            for (int i = 0; i < 5; i++) {
                clock.advance(TriggerFiring.WAIT_FOR_OPENING.plusMinutes(1));
                firing.settle();
                firing.serveQueues();
            }

            QuringTriggerFire fire = records().fire(trigger.getTriggerId(), "call:1").orElseThrow();
            assertThat(opened.starts).as("cut after %d", writes).hasSizeLessThanOrEqualTo(1);
            if (fire.getStatus() == FireStatus.FAILED) {
                assertThat(before).as("cut after %d", writes).isEqualTo(1);
                assertThat(fire.getReason()).contains("may have started");
                assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED);
                assertThat(failures(trigger)).isEqualTo(1);
                toldOnly++;
            } else {
                assertThat(opened.starts).as("cut after %d", writes).hasSize(1);
                assertThat(opened.starts.get(0).text()).contains("\"n\":1");
                assertThat(told).isEmpty();
                assertThat(failures(trigger)).isZero();
                ranAgain += before == 0 ? 1 : 0;
            }
            assertThat(blocks()).as("cut after %d", writes).isZero();
        }
        assertThat(ranAgain).isPositive();
        assertThat(toldOnly).isPositive();
    }

    @Test
    void laterEventsOfTheTargetWaitBehindTheOneWhoseOpeningWasCut() {
        QuringTrigger trigger = trigger(true);
        cutWhileOpening(trigger);
        // 줄의 차례는 인스턴스 사이에서 시각이 가른다.
        clock.advance(Duration.ofSeconds(1));

        assertThat(event(trigger, 2).outcome()).isEqualTo(TriggerFiring.Outcome.QUEUED);
        assertThat(opened.starts).isEmpty();
        clock.advance(TriggerFiring.WAIT_FOR_OPENING.plusMinutes(1));
        firing.serveQueues();
        clock.advance(TriggerFiring.RETRY_AFTER.get(0));
        firing.serveQueues();

        assertThat(opened.starts).singleElement()
                .satisfies(s -> assertThat(s.text()).containsSubsequence("\"n\":1", "\"n\":2"));
    }

    @Test
    void anOpeningTakenOverBecauseItTookTooLongNeverHandsItsWordsOver() {
        QuringTrigger trigger = trigger(false);
        TriggerFiring other = firing(opened, clock);
        opened.opening = () -> {
            opened.opening = () -> {
            };
            clock.advance(TriggerFiring.WAIT_FOR_OPENING.plusMinutes(1));
            other.serveQueues();
        };

        TriggerFiring.Fired fired = event(trigger, 1);
        assertThat(opened.starts).isEmpty();
        assertThat(fire(fired).getStatus()).isEqualTo(FireStatus.QUEUED);
        assertThat(fire(fired).failuresToOpen()).isEqualTo(1);

        clock.advance(TriggerFiring.RETRY_AFTER.get(0));
        firing.serveQueues();
        assertThat(opened.starts).hasSize(1);
    }

    private void cutWhileOpening(QuringTrigger trigger) {
        FailingAfter db = new FailingAfter(transactions, Integer.MAX_VALUE);
        opened.opening = () -> db.left.set(0);
        opened.breaks = notOpened();
        try {
            event(firing(records(db), opened, clock), trigger, 1);
        } catch (CannotCreateTransactionException e) {
            // 되돌려 놓는 쓰기도 실패했다.
        }
        opened.opening = () -> {
        };
        opened.breaks = null;
        assertThat(db.failed).isTrue();
    }

    private TriggerRecords records(PlatformTransactionManager db) {
        return new TriggerRecords(triggers, fires, moves, targets, texts, db);
    }

    /** 트랜잭션을 정한 수만큼 열어 준 뒤로는 열지 못하는 DB. */
    private static final class FailingAfter implements PlatformTransactionManager {

        private final PlatformTransactionManager real;
        private final AtomicInteger left;
        private boolean failed;

        FailingAfter(PlatformTransactionManager real, int transactions) {
            this.real = real;
            this.left = new AtomicInteger(transactions);
        }

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            if (left.getAndDecrement() <= 0) {
                left.set(0);
                failed = true;
                throw new CannotCreateTransactionException("the database is gone");
            }
            return real.getTransaction(definition);
        }

        @Override
        public void commit(TransactionStatus status) {
            real.commit(status);
        }

        @Override
        public void rollback(TransactionStatus status) {
            real.rollback(status);
        }
    }

    @Test
    void aReasonKeepsWhatFailedAndHidesSecretsAndPaths() {
        String reason = OpenFailure.reason(new IllegalStateException("open failed", new RuntimeException(
                "GET https://bob:hunter2@host/v1?key=k123 Authorization: Bearer t0k.en api_key=\"q w\" password: p4ss"
                        + " sk-ant-" + "abcdefgh1234 eyJhbGciOi.eyJzdWIi.c2ln at /srv/state/x.json refused\nsecond line")));

        assertThat(reason).startsWith("IllegalStateException: open failed <- RuntimeException: GET https://***@host")
                .doesNotContain("hunter2", "k123", "t0k", "q w", "p4ss", "abcdefgh", "c2ln", "/srv", "second line");
        assertThat(OpenFailure.reason(new IllegalStateException())).isEqualTo("IllegalStateException");
    }

    private static final class SandboxGone extends RuntimeException {
        SandboxGone() {
            super("no sandbox; token=abc123");
        }
    }

    private static TriggerTurns.NotOpened notOpened() {
        return new TriggerTurns.NotOpened(new IllegalStateException("the session did not open", new SandboxGone()));
    }

    private QuringTrigger trigger(boolean target) {
        return service(clock).create(OWNER, UNIVERSE, new TriggerService.Draft("CI", TriggerSourceKind.CALL, null, null,
                null, "Handle it.", null, null, target ? "/issue" : null, null)).trigger();
    }

    private TriggerFiring.Fired event(QuringTrigger trigger, int n) {
        return event(firing, trigger, n);
    }

    private static TriggerFiring.Fired event(TriggerFiring firing, QuringTrigger trigger, int n) {
        return firing.fire(trigger, new TriggerSource.TriggerEvent("call:" + n, TriggerSource.item("issue", "7"),
                TriggerMessages.callBlock("{\"n\":" + n + "}"), null));
    }

    private QuringTriggerFire fire(TriggerFiring.Fired fired) {
        return records().fire(fired.fireId()).orElseThrow();
    }

    private int failures(QuringTrigger trigger) {
        return records().find(trigger.getTriggerId()).orElseThrow().failures();
    }

    private int blocks() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'trigger-fire'",
                Integer.class);
    }
}
