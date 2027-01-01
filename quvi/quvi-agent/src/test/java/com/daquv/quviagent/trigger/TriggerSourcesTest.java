package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.relay.TestClock;

/**
 * invariant — switching a trigger on never fires an event that happened before: a person's turn that ended before the
 * trigger was created or switched on, or while it was off, is never read, and a scheduled time that passed while it
 * was off never fires; saving does not fire either. A time missed while the server was down fires once, however many
 * passed. A turn a Conversation Trigger opened is not a person's question and never fires a TURN_ENDED trigger, so a
 * trigger cannot feed on its own turns. Each ended turn is read once. A one-time trigger its owner moves to a later time
 * or switches off after a look has read it does not fire at the old time, and a new time given while it fires still comes.
 *
 * Rule: PTG-I19
 */
@SpringBootTest
class TriggerSourcesTest extends TriggerRig {

    @BeforeEach
    void fresh() {
        clean();
    }

    @Test
    void onlyTurnsThatEndAfterSwitchingOnAreRead_once_andNeverTheTriggersOwnTurns() {
        String before = turn(OWNER, UNIVERSE, "sales before", true, null);
        QuringTrigger trigger = service(Clock.systemUTC()).create(OWNER, UNIVERSE,
                draft(TriggerSourceKind.TURN_ENDED, TurnScope.MINE, null)).trigger();
        String after = turn(OWNER, UNIVERSE, "sales after", true, null);
        String own = turn(OWNER, UNIVERSE, "the trigger's first message", true, trigger.getTriggerId());
        String running = turn(OWNER, UNIVERSE, "still running", false, null);
        TriggerSource source = source(TriggerSourceKind.TURN_ENDED);
        LocalDateTime later = utcNow().plusMinutes(1);

        TriggerSource.Polled polled = source.poll(records().find(trigger.getTriggerId()).orElseThrow(), later, 20);

        assertThat(polled.events()).extracting(TriggerSource.TriggerEvent::key).containsExactly("turn:" + after)
                .doesNotContain("turn:" + before, "turn:" + own, "turn:" + running);
        assertThat(polled.events().get(0).turn().userId()).isEqualTo(OWNER);
        records().advance(trigger.getTriggerId(), polled);
        assertThat(source.poll(records().find(trigger.getTriggerId()).orElseThrow(), later.plusMinutes(1), 20)
                .events()).as("read once").isEmpty();
    }

    @Test
    void turnsThatEndWhileTheTriggerIsOffAreNeverRead() {
        TriggerService service = service(Clock.systemUTC());
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.TURN_ENDED,
                TurnScope.MINE, null)).trigger();
        service.disable(OWNER, trigger.getTriggerId());
        turn(OWNER, UNIVERSE, "asked while off", true, null);

        QuringTrigger on = service.enable(OWNER, trigger.getTriggerId());

        assertThat(source(TriggerSourceKind.TURN_ENDED).poll(on, utcNow().plusMinutes(1), 20).events()).isEmpty();
    }

    @Test
    void aTurnTriggerAtTheBudgetLeavesTheRestForTheNextTick() {
        QuringTrigger trigger = service(Clock.systemUTC()).create(OWNER, UNIVERSE,
                draft(TriggerSourceKind.TURN_ENDED, TurnScope.MINE, null)).trigger();
        String first = turn(OWNER, UNIVERSE, "q1", true, null);
        String second = turn(OWNER, UNIVERSE, "q2", true, null);
        jdbc.update("UPDATE quring_workflow SET workflow_end = ? WHERE workflow_id = ?",
                utcNow().plusSeconds(1), first);
        jdbc.update("UPDATE quring_workflow SET workflow_end = ? WHERE workflow_id = ?",
                utcNow().plusSeconds(2), second);
        TriggerSource source = source(TriggerSourceKind.TURN_ENDED);
        LocalDateTime later = utcNow().plusMinutes(1);

        TriggerSource.Polled one = source.poll(records().find(trigger.getTriggerId()).orElseThrow(), later, 1);
        records().advance(trigger.getTriggerId(), one);
        TriggerSource.Polled next = source.poll(records().find(trigger.getTriggerId()).orElseThrow(), later, 1);

        assertThat(one.events()).extracting(TriggerSource.TriggerEvent::key).containsExactly("turn:" + first);
        assertThat(next.events()).extracting(TriggerSource.TriggerEvent::key).containsExactly("turn:" + second);
    }

    @Test
    void savingDoesNotFire_aMissedTimeFiresOnce_andTimesPassedWhileOffNeverFire() {
        // 2026-12-16 09:00:30 KST
        TestClock clock = new TestClock(ZonedDateTime.of(2026, 12, 16, 9, 0, 30, 0, TriggerSchedules.ZONE)
                .toInstant());
        TriggerService service = service(clock);
        QuringTrigger trigger = service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.SCHEDULE, null,
                "0 0 * * * *")).trigger();
        TriggerSource source = source(TriggerSourceKind.SCHEDULE);
        LocalDateTime saved = LocalDateTime.now(clock);

        assertThat(source.poll(trigger, saved, 20).events()).as("saving does not fire").isEmpty();
        assertThat(TriggerSchedules.seoul(trigger.getNextFireAt())).isEqualTo(LocalDateTime.of(2026, 12, 16, 10, 0));

        // 서버가 세 시간 멈췄다 — 10·11·12시가 지났다.
        LocalDateTime back = saved.plusHours(3);
        TriggerSource.Polled missed = source.poll(trigger, back, 20);
        assertThat(missed.events()).hasSize(1);
        assertThat(TriggerSchedules.seoul(missed.nextFireAt())).isEqualTo(LocalDateTime.of(2026, 12, 16, 13, 0));
        records().advance(trigger.getTriggerId(), missed);
        assertThat(source.poll(records().find(trigger.getTriggerId()).orElseThrow(), back, 20).events()).isEmpty();

        service.disable(OWNER, trigger.getTriggerId());
        clock.advance(Duration.ofHours(6));
        QuringTrigger on = service.enable(OWNER, trigger.getTriggerId());
        assertThat(source.poll(on, LocalDateTime.now(clock), 20).events()).as("times passed while off").isEmpty();
        assertThat(on.getNextFireAt()).isAfter(LocalDateTime.now(clock));
    }

    @Test
    void aOneTimeTriggerMovedDuringALookFiresOnlyAtItsNewTime() {
        TestClock clock = onTheHour();
        TriggerService service = service(clock);
        QuringTrigger trigger = once(service, LocalDateTime.now(clock).plusMinutes(10));
        clock.advance(Duration.ofMinutes(11));
        LocalDateTime later = LocalDateTime.now(clock).plusHours(1);

        look(clock, () -> service.update(OWNER, trigger.getTriggerId(), at(later)));

        assertThat(opened.starts).as("the old time").isEmpty();
        assertThat(records().find(trigger.getTriggerId())).get().satisfies(t -> {
            assertThat(t.on()).isTrue();
            assertThat(t.getNextFireAt()).isEqualTo(later);
        });

        clock.advance(Duration.ofMinutes(61));
        look(clock, () -> {
        });
        assertThat(opened.starts).as("the new time").hasSize(1);
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().on()).isFalse();
    }

    @Test
    void aOneTimeTriggerSwitchedOffDuringALookDoesNotFire() {
        TestClock clock = onTheHour();
        TriggerService service = service(clock);
        QuringTrigger trigger = once(service, LocalDateTime.now(clock).plusMinutes(10));
        clock.advance(Duration.ofMinutes(11));

        look(clock, () -> service.disable(OWNER, trigger.getTriggerId()));

        assertThat(opened.starts).isEmpty();
        assertThat(records().latest(trigger.getTriggerId(), 1)).isEmpty();
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getDisabledReason())
                .isEqualTo("switched off by its owner");
    }

    @Test
    void aNewTimeGivenWhileTheOneTimeTriggerFiresStillComes() {
        TestClock clock = onTheHour();
        TriggerService service = service(clock);
        QuringTrigger trigger = once(service, LocalDateTime.now(clock).plusMinutes(10));
        clock.advance(Duration.ofMinutes(11));
        LocalDateTime later = LocalDateTime.now(clock).plusHours(1);
        opened.meanwhile = () -> service.update(OWNER, trigger.getTriggerId(), at(later));

        look(clock, () -> {
        });

        assertThat(opened.starts).hasSize(1);
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().on()).isTrue();

        opened.meanwhile = () -> {
        };
        clock.advance(Duration.ofMinutes(61));
        look(clock, () -> {
        });
        assertThat(opened.starts).hasSize(2);
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().on()).isFalse();
    }

    private static TestClock onTheHour() {
        return new TestClock(ZonedDateTime.of(2026, 12, 16, 9, 0, 0, 0, TriggerSchedules.ZONE).toInstant());
    }

    private static QuringTrigger once(TriggerService service, LocalDateTime fireAt) {
        return service.create(OWNER, UNIVERSE, new TriggerService.Draft("Closing", TriggerSourceKind.ONCE, null, null,
                null, "Say again that the closing is due.", null, null, null, null, fireAt)).trigger();
    }

    private static TriggerService.Draft at(LocalDateTime fireAt) {
        return new TriggerService.Draft(null, null, null, null, null, null, null, null, null, null, fireAt);
    }

    /** tick 하나 — {@code afterRead} 는 켜진 트리거를 읽은 뒤, 발화하기 전에 일어난다. */
    private void look(Clock clock, Runnable afterRead) {
        TriggerScheduler.Lease lease = new TriggerScheduler.Lease() {
            @Override
            public boolean tryAcquire() {
                afterRead.run();
                return true;
            }

            @Override
            public boolean tryRenew() {
                return true;
            }

            @Override
            public void release() {
            }
        };
        new TriggerScheduler(records(), TriggerConfig.sources(finished), firing(opened, clock), lease, clock, 20, 0,
                60_000).runTick();
    }
}
