package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.session.TriggerTurns;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a trigger with a target key holds one conversation per target: events of a target whose conversation has a
 * turn running wait in line, and the next turn takes them together in the order they came, 20 at most. When the owner
 * deleted that conversation the line opens a new one. A trigger that is switched off opens nothing for those in line.
 * Two instances serving the same line open one turn. The owner is told when a conversation they already have takes an
 * event, not when a new one opens. The title an event gives its conversation goes through the line with it. An event that
 * says its target is over runs no turn: it deletes the conversation of that target when nothing before it is left, and
 * nothing at all when another event came after it or the owner removed the end path while it waited.
 *
 * Rule: PTG-I16, PTG-I20, PTG-I21
 */
@SpringBootTest
class TargetQueueTest extends TriggerRig {

    private final TestClock clock = new TestClock(Instant.now());
    private TriggerFiring firing;
    private QuringTrigger trigger;

    @BeforeEach
    void fresh() {
        clean();
        firing = firing(opened, clock);
        trigger = service(clock).create(OWNER, UNIVERSE, new TriggerService.Draft("Follow each issue",
                TriggerSourceKind.CALL, null, null, null, "Handle it.", null, null, "/issue", null)).trigger();
    }

    @Test
    void eventsOfABusyConversationWaitAndTheNextTurnsTakeThemInOrderTwentyAtATime() {
        assertThat(event(0, "7").outcome()).isEqualTo(TriggerFiring.Outcome.STARTED);
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        for (int i = 1; i <= 25; i++) {
            assertThat(event(i, "7").outcome()).isEqualTo(TriggerFiring.Outcome.QUEUED);
        }
        assertThat(event(100, "8").outcome()).as("another target does not wait").isEqualTo(TriggerFiring.Outcome.STARTED);
        later();
        firing.serveQueues();
        assertThat(opened.nexts).isEmpty();

        opened.reach.clear();
        firing.serveQueues();
        firing.serveQueues();
        assertThat(opened.nexts).as("the turn just opened is still running").hasSize(1);
        later();
        firing.serveQueues();

        assertThat(opened.starts).hasSize(2);
        assertThat(opened.nexts).hasSize(2).allMatch(n -> n.session().equals("c-trigger-1"));
        assertThat(numbersIn(opened.nexts.get(0).text())).isEqualTo(IntStream.rangeClosed(1, 20).boxed().toList());
        assertThat(numbersIn(opened.nexts.get(1).text())).isEqualTo(IntStream.rangeClosed(21, 25).boxed().toList());
        assertThat(told).as("an event that ran is told by its answer").isEmpty();
        assertThat(blocks()).as("the text of an event that ran is not kept").isZero();
    }

    @Test
    void theTitleTheEventGivesTravelsWithItThroughTheLine_andWithoutOneTheTriggersNameStands() {
        trigger = titledFrom("/name");

        titled(0, "7", "\"#7 shop\\n issue\"");
        titled(1, "8", "\" \"");
        titled(2, "9", "{\"a\":1}");
        titled(6, "11", "true");
        event(3, "10");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        titled(4, "7", "\"" + "x".repeat(70) + "\"");
        event(5, "7");
        opened.reach.clear();
        later();
        firing.serveQueues();

        assertThat(opened.starts).extracting(Opened.Start::title)
                .containsExactly("#7 shop issue", "Follow each issue", "Follow each issue", "Follow each issue",
                        "Follow each issue");
        assertThat(opened.nexts).singleElement().satisfies(n -> {
            assertThat(n.named()).isEqualTo("Follow each issue");
            assertThat(n.title()).isEqualTo("x".repeat(60));
        });
        assertThatThrownBy(() -> titledFrom("name")).isInstanceOf(TriggerRefused.class);
        assertThat(titledFrom("").getTitlePath()).as("an empty path removes it").isNull();
    }

    @Test
    void aDeletedConversationIsReplacedByANewOneThatTakesTheWholeLine() {
        event(0, "7");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        event(1, "7");
        event(2, "7");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.GONE);

        firing.serveQueues();
        later();
        event(3, "7");

        assertThat(opened.starts).hasSize(2);
        assertThat(numbersIn(opened.starts.get(1).text())).containsExactly(1, 2);
        assertThat(opened.nexts).singleElement().satisfies(n -> assertThat(n.session()).isEqualTo("c-trigger-2"));
    }

    @Test
    void switchingOffOpensNothingForThoseInLine_andSwitchingOnDoesNotBringThemBack() {
        event(0, "7");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        TriggerFiring.Fired waiting = event(1, "7");

        service(clock).disable(OWNER, trigger.getTriggerId());
        opened.reach.clear();
        service(clock).enable(OWNER, trigger.getTriggerId());
        later();
        firing.serveQueues();

        assertThat(opened.nexts).isEmpty();
        assertThat(records().fire(waiting.fireId())).get().satisfies(f -> {
            assertThat(f.getStatus()).isEqualTo(FireStatus.REFUSED);
            assertThat(f.getReason()).contains("switched off");
        });
        assertThat(blocks()).isZero();
    }

    @Test
    void aTurnTheOwnerStartedMeanwhileSendsTheEventBackToItsPlaceInLine() {
        event(0, "7");
        later();
        opened.refuse = new TriggerTurns.Refused("session.busy", "a request is running in this conversation");
        assertThat(event(1, "7").outcome()).isEqualTo(TriggerFiring.Outcome.QUEUED);
        assertThat(event(2, "7").outcome()).isEqualTo(TriggerFiring.Outcome.QUEUED);
        opened.refuse = null;

        firing.serveQueues();

        assertThat(opened.nexts).singleElement().satisfies(n -> assertThat(numbersIn(n.text())).containsExactly(1, 2));
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getFailureCount()).isZero();
    }

    @Test
    void twoInstancesServingOneLineOpenOneTurn() {
        event(0, "7");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        event(1, "7");
        event(2, "7");
        opened.reach.clear();
        later();
        TriggerFiring other = firing(opened, clock);

        CompletableFuture.allOf(CompletableFuture.runAsync(firing::serveQueues),
                CompletableFuture.runAsync(other::serveQueues)).join();
        firing.serveQueues();
        other.serveQueues();

        assertThat(opened.nexts).singleElement().satisfies(n -> assertThat(numbersIn(n.text())).containsExactly(1, 2));
    }

    @Test
    void theTimeSpentInLineIsNotTheTurnsTime() {
        event(0, "7");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        TriggerFiring.Fired waited = event(1, "7");
        clock.advance(TriggerFiring.WAIT_FOR_END.plusHours(1));
        opened.reach.clear();
        firing.serveQueues();

        firing.settle();

        assertThat(records().fire(waited.fireId()).orElseThrow().getStatus()).isEqualTo(FireStatus.STARTED);
    }

    @Test
    void oneFailedTurnIsOneFailureHoweverManyEventsItCarried() {
        event(0, "7");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        List<TriggerFiring.Fired> carried = List.of(event(1, "7"), event(2, "7"), event(3, "7"));
        opened.reach.clear();
        later();
        firing.serveQueues();
        String failed = turn(OWNER, UNIVERSE, "q", false, trigger.getTriggerId());
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'failed', workflow_end = ? WHERE workflow_id = ?",
                utcNow(), failed);
        carried.forEach(f -> records().started(f.fireId(), "c-trigger-1", failed));

        firing.settle();

        assertThat(carried).allSatisfy(f -> assertThat(records().fire(f.fireId()).orElseThrow().getStatus())
                .isEqualTo(FireStatus.FAILED));
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getFailureCount()).isEqualTo(1);
    }

    @Test
    void theEndOfATargetRunsNoTurnAndDeletesItsConversationAfterWhatCameBefore() {
        endsAt("/over");
        event(0, "7");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        event(1, "7");
        TriggerFiring.Fired over = over(2, "7", "true");
        firing.serveQueues();
        assertThat(opened.ended).as("a turn runs").isEmpty();

        opened.reach.clear();
        later();
        firing.serveQueues();
        assertThat(opened.nexts).as("the event before the end has its turn").singleElement()
                .satisfies(n -> assertThat(numbersIn(n.text())).containsExactly(1));
        assertThat(opened.ended).isEmpty();
        later();
        opened.end = TriggerTurns.End.WAITS;
        firing.serveQueues();
        assertThat(records().fire(over.fireId()).orElseThrow().getStatus()).isEqualTo(FireStatus.QUEUED);
        opened.end = null;
        firing.serveQueues();

        assertThat(over.outcome()).isEqualTo(TriggerFiring.Outcome.ENDED);
        assertThat(opened.ended).containsExactly("c-trigger-1");
        assertThat(records().fire(over.fireId()).orElseThrow().getStatus()).isEqualTo(FireStatus.DONE);
        assertThat(opened.starts).hasSize(1);
        assertThat(opened.nexts).hasSize(1);
        assertThat(blocks()).isZero();
        event(3, "7");
        assertThat(opened.starts).as("an event after the deletion opens a new conversation").hasSize(2);
    }

    @Test
    void anEventAfterTheEndKeepsTheConversation() {
        endsAt("/over");
        event(0, "7");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        TriggerFiring.Fired over = over(1, "7", "true");
        event(2, "7");
        opened.reach.clear();
        for (int i = 0; i < 3; i++) {
            later();
            firing.serveQueues();
        }

        assertThat(opened.nexts).hasSize(1);
        assertThat(opened.ended).isEmpty();
        assertThat(records().fire(over.fireId()).orElseThrow().getStatus()).isEqualTo(FireStatus.SKIPPED);
    }

    @Test
    void anEndInLineDeletesNothingOnceTheOwnerRemovedTheEndPath() {
        endsAt("/over");
        event(0, "7");
        event(1, "8");
        opened.reach.put("c-trigger-1", TriggerTurns.Reach.RUNNING);
        opened.reach.put("c-trigger-2", TriggerTurns.Reach.RUNNING);
        TriggerFiring.Fired alone = over(2, "7", "true");
        event(3, "8");
        TriggerFiring.Fired afterAnother = over(4, "8", "true");
        endsAt("");
        firing.serveQueues();
        assertThat(List.of(alone, afterAnother)).as("skipped though a turn still runs").allSatisfy(f ->
                assertThat(records().fire(f.fireId()).orElseThrow().getStatus()).isEqualTo(FireStatus.SKIPPED));

        opened.reach.clear();
        later();
        endsAt("/over");
        firing.serveQueues();
        later();
        firing.serveQueues();

        assertThat(opened.ended).as("setting it again does not bring them back").isEmpty();
        assertThat(opened.nexts).as("the event before the end still has its turn").singleElement()
                .satisfies(n -> assertThat(numbersIn(n.text())).containsExactly(3));
    }

    @Test
    void anEndDeletesNothingWithoutAConversationOrASettingOrTheValueTrue() {
        event(0, "7");
        later();
        assertThat(over(1, "7", "true").outcome()).as("the trigger names no end path")
                .isEqualTo(TriggerFiring.Outcome.STARTED);
        endsAt("/over");
        later();
        assertThat(over(2, "7", "false").outcome()).isEqualTo(TriggerFiring.Outcome.STARTED);
        later();
        assertThat(over(3, "7", "\"true\"").outcome()).isEqualTo(TriggerFiring.Outcome.STARTED);
        int turns = opened.starts.size() + opened.nexts.size();

        assertThat(over(4, "8", "true").outcome()).isEqualTo(TriggerFiring.Outcome.ENDED);
        assertThat(over(5, "null", "true").outcome()).isEqualTo(TriggerFiring.Outcome.ENDED);

        assertThat(opened.ended).isEmpty();
        assertThat(opened.starts.size() + opened.nexts.size()).isEqualTo(turns);
    }

    @Test
    void anEndPathStandsOnlyWithATargetKeyPath() {
        endsAt("/over");
        assertThatThrownBy(() -> service(clock).update(OWNER, trigger.getTriggerId(), new TriggerService.Draft(null, null,
                null, null, null, null, null, null, "", null))).isInstanceOf(TriggerRefused.class);
        endsAt("");
        assertThat(trigger.getEndPath()).isNull();
        assertThatThrownBy(() -> service(clock).create(OWNER, UNIVERSE, new TriggerService.Draft("No target",
                TriggerSourceKind.CALL, null, null, null, "Handle it.", null, null, null, null, null, null, null, null,
                "/over"))).isInstanceOf(TriggerRefused.class);
    }

    private void endsAt(String path) {
        trigger = service(clock).update(OWNER, trigger.getTriggerId(), new TriggerService.Draft(null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, path));
    }

    private TriggerFiring.Fired over(int n, String issue, String value) {
        String json = "{\"n\":" + n + ",\"issue\":" + issue + ",\"over\":" + value + "}";
        try {
            return firing.fire(trigger, new TriggerSource.TriggerEvent("call:" + n, JsonMappers.DEFAULT.readTree(json),
                    TriggerMessages.callBlock(json), null));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private TriggerFiring.Fired event(int n, String issue) {
        String json = "{\"n\":" + n + ",\"issue\":" + issue + "}";
        return firing.fire(trigger, new TriggerSource.TriggerEvent("call:" + n, TriggerSource.item("n", "x")
                .put("n", n).put("issue", issue), TriggerMessages.callBlock(json), null));
    }

    private void titled(int n, String issue, String name) {
        JsonNode item;
        try {
            item = JsonMappers.DEFAULT.readTree("{\"issue\":" + issue + ",\"name\":" + name + "}");
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
        firing.fire(trigger, new TriggerSource.TriggerEvent("call:" + n, item, TriggerMessages.callBlock(
                item.toString()), null));
    }

    private QuringTrigger titledFrom(String path) {
        return service(clock).update(OWNER, trigger.getTriggerId(), new TriggerService.Draft(null, null, null, null,
                null, null, null, null, null, null, null, null, null, path, null));
    }

    // 방금 연 턴은 1분 동안 도는 것으로 본다.
    private void later() {
        clock.advance(Duration.ofSeconds(61));
    }

    private static List<Integer> numbersIn(String text) {
        return Pattern.compile("\"n\":(\\d+)").matcher(text).results()
                .map(m -> Integer.valueOf(m.group(1))).toList();
    }

    private int blocks() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'trigger-fire'",
                Integer.class);
    }
}
