package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.BrokenSessionQuery;
import com.daquv.quviagent.store.FinishedTurns;
import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionWaitStore;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * invariant — a Conversation Trigger's turn is an ordinary turn of its owner: it opens a new conversation in the
 * owner's list, titled with the trigger's name and standing in the trigger's Universe, and the owner is the one who
 * speaks. A turn that asks the owner a question waits for the owner — it is not stopped for want of a person. The turn
 * is marked as the trigger's, so it never counts as a person's finished turn. An owner whose account cannot be used,
 * or who no longer reaches that Universe, is refused and is left no conversation. A later event of the same target is the
 * next turn of that conversation: it never joins a turn that is running or that the owner's words are just opening, a conversation the owner deleted takes none, and
 * a conversation another instance ran a turn of is opened again so that turn is not missing from it. One still titled with
 * the trigger's name takes the title a later event gives; a title a person gave stays. When its target is over the
 * conversation is deleted, unless a turn runs or waits in it, it waits for something outside, another person is in it, or the owner has not seen the
 * answer to their own words or what went wrong. A fault before the words are handed to the orchestrator says that no turn
 * started, whichever step it came from, so the event can be tried again; one at the hand-over does not say so. What the
 * system has to say of a trigger that never ran reaches its owner even when the trigger's orchestrator cannot stand.
 *
 * Rule: PTG-I16, PTG-I18, PTG-I20, PTG-I21, PTG-I22, PTG-I23
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class TriggerTurnsTest {

    private static final String OWNER = "owner1";

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        Scripted scriptedAdapter(SessionStore store) {
            return new Scripted(store);
        }

        @Bean
        static BrokenSessionQuery brokenQuery() {
            return new BrokenSessionQuery();
        }
    }

    @Autowired
    private TriggerTurns turns;
    @Autowired
    private SessionService sessions;
    @Autowired
    private Scripted adapter;
    @Autowired
    private BrokenSessionQuery broken;
    @Autowired
    private SessionStore store;
    @Autowired
    private SessionWaitStore waits;
    @Autowired
    private FinishedTurns finished;
    @Autowired
    private SessionMergeBlocks mergeBlocks;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void owner() {
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.account(jdbc, OWNER);
        GroupRows.reach(jdbc, OWNER, 7);
        GroupRows.reach(jdbc, OWNER, 8);
        adapter.asks = false;
        adapter.released = false;
        adapter.openBreaks = null;
        adapter.sayBreaks = null;
        adapter.opening = null;
        broken.query = null;
    }

    @Test
    void theTurnOpensAListedConversationOfTheOwner_namedAfterTheTrigger_andIsMarkedAsTheTriggers() throws Exception {
        TriggerTurns.Started started = turns.start(OWNER, "Owner One", 8L, 42L, "Nightly read", "Load the Skill.");

        assertThat(store.list(OWNER, null, null, 100)).extracting(SessionStore.SessionInfo::id)
                .contains(started.sessionId());
        assertThat(store.find(started.sessionId(), OWNER)).get()
                .satisfies(s -> assertThat(s.title()).isEqualTo("Nightly read"));
        assertThat(store.universe(started.sessionId())).contains(8L);
        assertThat(adapter.speakers).containsOnly(OWNER);
        String workflow = awaitEnded(started.sessionId());
        assertThat(jdbc.queryForObject("SELECT trigger_id FROM quring_workflow WHERE workflow_id = ?",
                Long.class, workflow)).isEqualTo(42L);
        assertThat(finished.personTurn(workflow)).as("not a person's finished turn").isEmpty();
    }

    @Test
    void aBlockedTriggersConversationIsBlocked_andAnUnblockedOnesIsNot() {
        TriggerTurns.Started blocked = turns.start(OWNER, null, 8L, 54L, "Watch", "x", null, null, null, true);
        TriggerTurns.Started open = turns.start(OWNER, null, 8L, 55L, "Ship", "x");

        assertThat(mergeBlocks.isOn(blocked.sessionId())).isTrue();
        assertThat(mergeBlocks.isOn(open.sessionId())).isFalse();
    }

    @Test
    void aTurnThatAsksTheOwnerWaitsForThem() throws Exception {
        adapter.asks = true;

        TriggerTurns.Started started = turns.start(OWNER, null, 8L, 43L, "Asks", "Load the Skill.");
        Thread.sleep(500);

        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE session_id = ?",
                String.class, started.sessionId())).isEqualTo("running");
        assertThat(adapter.interrupted.get()).isZero();
        adapter.release();
    }

    @Test
    void anOwnerWhoCannotBeUsedOrNoLongerReachesTheUniverseIsRefusedAndLeftNoConversation() {
        int before = store.list(OWNER, null, null, 100).size();

        assertThatThrownBy(() -> turns.start(OWNER, null, 9L, 44L, "Elsewhere", "x"))
                .isInstanceOf(TriggerTurns.Refused.class)
                .satisfies(e -> assertThat(((TriggerTurns.Refused) e).owners()).isTrue());
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", OWNER);
        assertThatThrownBy(() -> turns.start(OWNER, null, 8L, 45L, "Gone", "x"))
                .isInstanceOf(TriggerTurns.Refused.class)
                .satisfies(e -> assertThat(((TriggerTurns.Refused) e).owners()).isTrue());

        TestPermissions.account(jdbc, OWNER);
        assertThat(store.list(OWNER, null, null, 100)).hasSize(before);
    }

    @Test
    void aConversationThatDoesNotOpenIsLeftToNobody_andOnlyAFailureBeforeTheWordsWentSaysNoTurnStarted() {
        int before = store.list(OWNER, null, null, 100).size();
        adapter.openBreaks = new IllegalStateException("no sidecar");
        assertThatThrownBy(() -> turns.start(OWNER, null, 8L, 71L, "Broken", "x"))
                .isInstanceOf(TriggerTurns.NotOpened.class).hasCause(adapter.openBreaks);
        adapter.openBreaks = null;
        assertThat(store.list(OWNER, null, null, 100)).hasSize(before);

        adapter.sayBreaks = new IllegalStateException("say was not answered");
        assertThatThrownBy(() -> turns.start(OWNER, null, 8L, 72L, "Unsure", "x")).isSameAs(adapter.sayBreaks);
        adapter.sayBreaks = null;
        assertThat(store.list(OWNER, null, null, 100)).hasSize(before);
    }

    @Test
    void theCallerHearsOfTheConversationRightBeforeTheWordsGo_andCanStopThem() throws Exception {
        List<String> heard = new CopyOnWriteArrayList<>();
        int spoken = adapter.speakers.size();
        adapter.openBreaks = new IllegalStateException("no sidecar");
        assertThatThrownBy(() -> turns.start(OWNER, null, 8L, 76L, "Broken", "x", null, null, null, false, heard::add))
                .isInstanceOf(TriggerTurns.NotOpened.class);
        adapter.openBreaks = null;
        assertThat(heard).as("the words had not gone").isEmpty();

        IllegalStateException stop = new IllegalStateException("taken over");
        assertThatThrownBy(() -> turns.start(OWNER, null, 8L, 76L, "Broken", "x", null, null, null, false, session -> {
            throw stop;
        })).isInstanceOf(TriggerTurns.NotOpened.class).hasCause(stop);
        assertThat(adapter.speakers).hasSize(spoken);

        String id = turns.start(OWNER, null, 8L, 76L, "Follow", "First.", null, null, null, false, heard::add).sessionId();
        assertThat(heard).containsExactly(id);
        awaitReach(id, TriggerTurns.Reach.IDLE);
        spoken = adapter.speakers.size();
        assertThatThrownBy(() -> turns.next(id, OWNER, 76L, "Follow", null, "Second.", session -> {
            throw stop;
        })).isInstanceOf(TriggerTurns.NotOpened.class).hasCause(stop);
        assertThat(adapter.speakers).hasSize(spoken);
    }

    // 머지 차단 · 말을 받기 전의 정리 · 턴을 열기 전의 확인
    @ParameterizedTest
    @ValueSource(strings = {"blockMerge", "clearLimitStop",
            "existsBySessionIdAndAgentsClosedAtIsNotNull"})
    void aFaultOnceTheConversationIsMadeButBeforeTheWordsWentSaysNoTurnStarted(String query) {
        int before = store.list(OWNER, null, null, 100).size();
        int spoken = adapter.speakers.size();
        broken.query = query;

        assertThatThrownBy(() -> turns.start(OWNER, null, 8L, 74L, "Broken", "x", null, null, null, true))
                .isInstanceOf(TriggerTurns.NotOpened.class).hasCause(BrokenSessionQuery.FAULT);

        assertThat(store.list(OWNER, null, null, 100)).hasSize(before);
        assertThat(adapter.speakers).hasSize(spoken);
    }

    // 머지 차단 · 제목 · 말을 받기 전의 정리 · 턴을 열기 전의 확인
    @ParameterizedTest
    @ValueSource(strings = {"blockMerge", "replaceTitleIf", "clearLimitStop",
            "existsBySessionIdAndAgentsClosedAtIsNotNull"})
    void aFaultBeforeTheWordsOfANextTurnWentSaysNoTurnStarted(String query) throws Exception {
        String id = turns.start(OWNER, null, 8L, 75L, "Follow", "First.").sessionId();
        awaitReach(id, TriggerTurns.Reach.IDLE);
        int spoken = adapter.speakers.size();
        broken.query = query;

        assertThatThrownBy(() -> {
            turns.block(id);
            turns.next(id, OWNER, 75L, "Follow", "#7 shop issue", "Second.");
        }).isInstanceOf(TriggerTurns.NotOpened.class).hasCause(BrokenSessionQuery.FAULT);

        assertThat(adapter.speakers).hasSize(spoken);
        broken.query = null;
        turns.next(id, OWNER, 75L, "Follow", "#7 shop issue", "Second.");
        awaitReach(id, TriggerTurns.Reach.IDLE);
    }

    @Test
    void aNextTurnWhoseSessionDoesNotOpenAgainSaysNoTurnStarted() throws Exception {
        String id = turns.start(OWNER, null, 8L, 73L, "Follow", "First.").sessionId();
        awaitReach(id, TriggerTurns.Reach.IDLE);
        WorkflowLog elsewhere = store.beginWorkflow(id, "elsewhere-73", OWNER, e -> {
        });
        elsewhere.emit(new OrchestratorEvent.WorkflowStarted("elsewhere-73"));
        elsewhere.emit(new OrchestratorEvent.WorkflowCompleted("elsewhere-73", WorkflowStatus.COMPLETED, null));

        adapter.openBreaks = new IllegalStateException("no sidecar");
        assertThatThrownBy(() -> turns.next(id, OWNER, 73L, "Follow", null, "Second."))
                .isInstanceOf(TriggerTurns.NotOpened.class).hasCause(adapter.openBreaks);
        adapter.openBreaks = null;

        turns.next(id, OWNER, 73L, "Follow", null, "Second.");
        awaitReach(id, TriggerTurns.Reach.IDLE);
    }

    @Test
    void theNextTurnStandsInTheSameConversation_andNeverJoinsARunningTurn() throws Exception {
        TriggerTurns.Started first = turns.start(OWNER, null, 8L, 46L, "Follow", "First.");
        awaitReach(first.sessionId(), TriggerTurns.Reach.IDLE);

        adapter.asks = true;
        TriggerTurns.Started second = turns.start(OWNER, null, 8L, 47L, "Asks", "Wait.");
        awaitReach(second.sessionId(), TriggerTurns.Reach.RUNNING);
        assertThatThrownBy(() -> turns.next(second.sessionId(), OWNER, 47L, "Asks", null, "More."))
                .isInstanceOf(TriggerTurns.Refused.class)
                .satisfies(e -> assertThat(((TriggerTurns.Refused) e).code()).isEqualTo("session.busy"));
        adapter.release();
        adapter.asks = false;

        TriggerTurns.Started next = turns.next(first.sessionId(), OWNER, 46L, "Follow", null, "Second.");

        assertThat(next.sessionId()).isEqualTo(first.sessionId());
        awaitReach(first.sessionId(), TriggerTurns.Reach.IDLE);
        assertThat(jdbc.queryForList("SELECT trigger_id FROM quring_workflow WHERE session_id = ?", Long.class,
                first.sessionId())).containsExactly(46L, 46L);
    }

    @Test
    void theNextTurnDoesNotJoinATurnTheOwnersWordsAreJustOpening_norMarkItAsTheTriggers() throws Exception {
        adapter.asks = true;
        String id = turns.start(OWNER, null, 8L, 67L, "Follow", "First.").sessionId();
        adapter.release();
        awaitReach(id, TriggerTurns.Reach.IDLE);
        adapter.released = false;
        int spoken = adapter.speakers.size();
        CountDownLatch opening = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        adapter.opening = opening;
        adapter.goOn = goOn;
        CompletableFuture<Void> typed = CompletableFuture.runAsync(() -> sessions.say(id, OWNER, "And the other branch?", null));
        assertThat(opening.await(10, TimeUnit.SECONDS)).isTrue();

        List<Throwable> refused = new CopyOnWriteArrayList<>();
        Thread event = new Thread(() -> {
            try {
                turns.next(id, OWNER, 67L, "Follow", null, "Second.");
            } catch (RuntimeException e) {
                refused.add(e);
            }
        }, "next-event");
        event.start();
        // 사건이 살핌을 지나 차례를 기다릴 때까지 — 기다리지 않는 코드에서는 사건의 턴이 먼저 끝나거나 시간이 다 된다.
        for (int i = 0; i < 200 && event.isAlive() && event.getState() != Thread.State.BLOCKED; i++) {
            Thread.sleep(10);
        }
        goOn.countDown();
        typed.get(10, TimeUnit.SECONDS);
        event.join(10_000);

        assertThat(refused).singleElement().isInstanceOfSatisfying(TriggerTurns.Refused.class,
                e -> assertThat(e.code()).isEqualTo("session.busy"));
        assertThat(adapter.speakers).as("only the owner's words went").hasSize(spoken + 1);
        adapter.release();
        awaitReach(id, TriggerTurns.Reach.IDLE);
        assertThat(jdbc.queryForList("SELECT trigger_id FROM quring_workflow WHERE session_id = ?", Long.class, id))
                .containsExactlyInAnyOrder(67L, null);

        adapter.released = true;
        turns.next(id, OWNER, 67L, "Follow", null, "Second.");
        awaitReach(id, TriggerTurns.Reach.IDLE);
        assertThat(jdbc.queryForList("SELECT trigger_id FROM quring_workflow WHERE session_id = ?", Long.class, id))
                .containsExactlyInAnyOrder(67L, null, 67L);
    }

    @Test
    void aConversationAnotherInstanceMovedOnIsOpenedAgain_andADeletedOneIsGone() throws Exception {
        TriggerTurns.Started first = turns.start(OWNER, null, 8L, 48L, "Follow", "First.");
        awaitEnded(first.sessionId());
        awaitReach(first.sessionId(), TriggerTurns.Reach.IDLE);
        int opens = adapter.opens.get();

        turns.next(first.sessionId(), OWNER, 48L, "Follow", null, "Second.");
        awaitReach(first.sessionId(), TriggerTurns.Reach.IDLE);
        assertThat(adapter.opens.get()).as("its own turns do not open it again").isEqualTo(opens);

        WorkflowLog elsewhere = store.beginWorkflow(first.sessionId(), "elsewhere-1", OWNER, e -> {
        });
        elsewhere.emit(new OrchestratorEvent.WorkflowStarted("elsewhere-1"));
        elsewhere.emit(new OrchestratorEvent.WorkflowCompleted("elsewhere-1", WorkflowStatus.COMPLETED, null));
        turns.next(first.sessionId(), OWNER, 48L, "Follow", null, "Third.");
        awaitReach(first.sessionId(), TriggerTurns.Reach.IDLE);
        assertThat(adapter.opens.get()).isEqualTo(opens + 1);

        sessions.delete(first.sessionId(), OWNER);
        assertThat(turns.reach(first.sessionId(), OWNER)).isEqualTo(TriggerTurns.Reach.GONE);
    }

    @Test
    void aConversationStillNamedAfterTheTriggerTakesTheEventsTitle_andOneAPersonNamedKeepsTheirs() throws Exception {
        String longName = "Every issue of the shop, ".repeat(4);
        String id = turns.start(OWNER, null, 8L, 49L, longName, "First.").sessionId();
        awaitReach(id, TriggerTurns.Reach.IDLE);

        turns.next(id, OWNER, 49L, longName, null, "Second.");
        awaitReach(id, TriggerTurns.Reach.IDLE);
        assertThat(title(id)).isEqualTo(longName.substring(0, 60));

        turns.next(id, OWNER, 49L, longName, "#7 shop issue", "Third.");
        awaitReach(id, TriggerTurns.Reach.IDLE);
        assertThat(title(id)).isEqualTo("#7 shop issue");

        sessions.rename(id, OWNER, "Broken login");
        turns.next(id, OWNER, 49L, longName, "#7 shop issue", "Fourth.");
        assertThat(title(id)).isEqualTo("Broken login");
        awaitReach(id, TriggerTurns.Reach.IDLE);
    }

    @Test
    void aConversationWhoseTargetIsOverIsDeletedOnceNothingInItWaitsForTheOwner() throws Exception {
        String quiet = turns.start(OWNER, null, 8L, 61L, "Follow", "First.").sessionId();
        awaitReach(quiet, TriggerTurns.Reach.IDLE);
        assertThat(turns.end(quiet, OWNER)).as("an unread answer of its own turn holds nothing")
                .isEqualTo(TriggerTurns.End.DELETED);
        assertThat(turns.reach(quiet, OWNER)).isEqualTo(TriggerTurns.Reach.GONE);
        assertThat(turns.end(quiet, OWNER)).isEqualTo(TriggerTurns.End.GONE);

        adapter.asks = true;
        String asking = turns.start(OWNER, null, 8L, 62L, "Asks", "Wait.").sessionId();
        awaitReach(asking, TriggerTurns.Reach.RUNNING);
        assertThat(turns.end(asking, OWNER)).isEqualTo(TriggerTurns.End.WAITS);
        adapter.release();
        adapter.asks = false;
        awaitReach(asking, TriggerTurns.Reach.IDLE);

        sessions.say(asking, OWNER, "And the other branch?", null);
        awaitReach(asking, TriggerTurns.Reach.IDLE);
        assertThat(turns.end(asking, OWNER)).as("the answer to the owner's words is unseen")
                .isEqualTo(TriggerTurns.End.WAITS);
        store.markRead(asking, OWNER, null);
        assertThat(turns.end(asking, OWNER)).isEqualTo(TriggerTurns.End.DELETED);
    }

    @Test
    void aConversationThatWaitsForSomethingOutsideIsNotDeletedUntilItsWaitIsToldOrCancelled() throws Exception {
        adapter.asks = true;
        String told = turns.start(OWNER, null, 8L, 65L, "Follow", "First.").sessionId();
        awaitReach(told, TriggerTurns.Reach.RUNNING);
        waitIn(told, "w-told");
        adapter.release();
        awaitReach(told, TriggerTurns.Reach.IDLE);
        assertThat(turns.end(told, OWNER)).isEqualTo(TriggerTurns.End.WAITS);
        waits.ready("w-told", SessionWaitStore.MET);
        assertThat(turns.end(told, OWNER)).as("over, but the conversation has not heard of it")
                .isEqualTo(TriggerTurns.End.WAITS);
        adapter.released = false;
        turns.next(told, OWNER, 65L, "Follow", null, "News.");
        awaitReach(told, TriggerTurns.Reach.RUNNING);
        waits.told(List.of("w-told"), "news");
        assertThat(turns.end(told, OWNER)).as("the turn of the news runs").isEqualTo(TriggerTurns.End.WAITS);
        adapter.release();
        awaitReach(told, TriggerTurns.Reach.IDLE);
        assertThat(turns.end(told, OWNER)).isEqualTo(TriggerTurns.End.DELETED);
        adapter.asks = false;

        String cancelled = turns.start(OWNER, null, 8L, 66L, "Follow", "First.").sessionId();
        awaitReach(cancelled, TriggerTurns.Reach.IDLE);
        waitIn(cancelled, "w-cancelled");
        assertThat(turns.end(cancelled, OWNER)).isEqualTo(TriggerTurns.End.WAITS);
        assertThat(waits.cancel("w-cancelled", cancelled, OWNER)).isTrue();
        assertThat(turns.end(cancelled, OWNER)).isEqualTo(TriggerTurns.End.DELETED);
    }

    private void waitIn(String sessionId, String waitId) {
        waits.add(new SessionWaitStore.Wait(waitId, sessionId, OWNER, 8L, "the merge", "outside", "read_state", "{}",
                "/state", "[\"merged\"]", "open", 1, waits.now().plusMinutes(1), waits.now().plusDays(1), null, null, null, waits.now()));
    }

    @Test
    void aSharedConversationStays_andOneWithAnUnseenFailureWaits() throws Exception {
        String shared = turns.start(OWNER, null, 8L, 63L, "Follow", "First.").sessionId();
        awaitReach(shared, TriggerTurns.Reach.IDLE);
        store.addPerson(shared, "user2", "Two");
        assertThat(turns.end(shared, OWNER)).isEqualTo(TriggerTurns.End.SHARED);
        assertThat(turns.reach(shared, OWNER)).isEqualTo(TriggerTurns.Reach.IDLE);

        String failed = turns.start(OWNER, null, 8L, 64L, "Follow", "First.").sessionId();
        awaitReach(failed, TriggerTurns.Reach.IDLE);
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'failed' WHERE session_id = ?", failed);
        assertThat(turns.end(failed, OWNER)).as("the last turn left no answer").isEqualTo(TriggerTurns.End.WAITS);
        store.markRead(failed, OWNER, null);
        turns.tell(OWNER, null, 8L, 64L, "Follow", null, failed, Entry.SystemMessage.TRIGGER_FAILED, "no model");
        assertThat(turns.end(failed, OWNER)).as("the system's words are unseen").isEqualTo(TriggerTurns.End.WAITS);
        store.markRead(failed, OWNER, null);
        assertThat(turns.end(failed, OWNER)).isEqualTo(TriggerTurns.End.DELETED);
    }

    private String title(String sessionId) {
        return store.find(sessionId, OWNER).orElseThrow().title();
    }

    @Test
    void whatTheSystemHasToSayStandsWhereTheTriggerRan_orInAConversationNamedAfterIt() throws Exception {
        TriggerTurns.Started ran = turns.start(OWNER, null, 8L, 51L, "Nightly", "First.");
        awaitReach(ran.sessionId(), TriggerTurns.Reach.IDLE);

        turns.tell(OWNER, null, 8L, 51L, "Nightly", null, null, Entry.SystemMessage.TRIGGER_OFF, "failed 5 times");
        turns.tell(OWNER, null, 8L, 52L, "Never ran", null, null, Entry.SystemMessage.TRIGGER_FAILED, "no model");
        turns.tell(OWNER, null, 9L, 53L, "Out of reach", null, "gone", Entry.SystemMessage.TRIGGER_FAILED, "no Universe");

        assertThat(lastWords(ran.sessionId())).isEqualTo("trigger.off");
        for (long trigger : new long[] {52L, 53L}) {
            String opened = store.sessionOfTrigger(OWNER, trigger).orElseThrow();
            assertThat(store.find(opened, OWNER).orElseThrow().title()).isEqualTo(trigger == 52L ? "Never ran"
                    : "Out of reach");
            assertThat(lastWords(opened)).isEqualTo("trigger.failed");
            assertThat(store.toCheck(OWNER)).extracting(c -> c.session().id()).contains(opened);
        }
        assertThat(turns.reach(store.sessionOfTrigger(OWNER, 53L).orElseThrow(), OWNER))
                .as("the owner can open it").isEqualTo(TriggerTurns.Reach.IDLE);
    }

    @Test
    void whatTheSystemHasToSayIsSaidEvenWhenTheTriggersOrchestratorCannotStand() {
        assertThatThrownBy(() -> turns.start(OWNER, null, 8L, 95L, "On Claude", "x", "claude"))
                .isInstanceOfSatisfying(TriggerTurns.Refused.class,
                        e -> assertThat(e.code()).isEqualTo("orchestrator.notAvailable"));

        turns.tell(OWNER, null, 8L, 95L, "On Claude", "claude", null, Entry.SystemMessage.TRIGGER_FAILED, "no account");

        String opened = store.sessionOfTrigger(OWNER, 95L).orElseThrow();
        assertThat(store.find(opened, OWNER).orElseThrow().title()).isEqualTo("On Claude");
        assertThat(lastWords(opened)).isEqualTo("trigger.failed");
        assertThat(sessions.universe(opened)).as("only the orchestrator gives way").isEqualTo(8L);

        turns.tell(OWNER, null, 8L, 95L, "On Claude", "claude", null, Entry.SystemMessage.TRIGGER_OFF, "failed 5 times");
        assertThat(lastWords(opened)).as("the switch-off follows in the same conversation").isEqualTo("trigger.off");
    }

    private String lastWords(String sessionId) {
        List<SessionStore.StoredEntry> entries = store.entries(sessionId, OWNER, null, 50);
        return ((Entry.SystemMessage) entries.get(entries.size() - 1).entry()).code();
    }

    private void awaitReach(String sessionId, TriggerTurns.Reach wanted) throws InterruptedException {
        for (int i = 0; i < 200 && turns.reach(sessionId, OWNER) != wanted; i++) {
            Thread.sleep(25);
        }
        assertThat(turns.reach(sessionId, OWNER)).isEqualTo(wanted);
    }

    private String awaitEnded(String sessionId) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            List<String> ended = jdbc.queryForList("SELECT workflow_id FROM quring_workflow WHERE session_id = ?"
                    + " AND workflow_end IS NOT NULL", String.class, sessionId);
            if (!ended.isEmpty()) {
                return ended.get(0);
            }
            Thread.sleep(25);
        }
        throw new AssertionError("the turn did not end");
    }

    /** 턴 하나를 대본대로 저장소에 쓴다 — 묻는 대본은 풀어 줄 때까지 기다린다. */
    static final class Scripted implements OrchestratorAdapter {

        private final SessionStore store;
        private final AtomicInteger workflows = new AtomicInteger();
        final List<String> speakers = new CopyOnWriteArrayList<>();
        final AtomicInteger interrupted = new AtomicInteger();
        final AtomicInteger opens = new AtomicInteger();
        volatile boolean asks;
        volatile RuntimeException openBreaks;
        volatile RuntimeException sayBreaks;
        /** 있으면 다음 말 하나가 턴을 세우기 전에 알리고 {@link #goOn} 을 기다린다. */
        volatile CountDownLatch opening;
        volatile CountDownLatch goOn;
        private volatile boolean released;

        Scripted(SessionStore store) {
            this.store = store;
        }

        void release() {
            released = true;
        }

        @Override
        public String id() {
            return "nativeloop";
        }

        @Override
        public Capabilities capabilities() {
            return new Capabilities(true, true, true, true, true, false, true, true, false, false, "interpreter");
        }

        @Override
        public OrchestratorSession open(OpenRequest request) {
            opens.incrementAndGet();
            store.open(request.sessionId(), null, id(), request.owner());
            if (openBreaks != null) {
                throw openBreaks;
            }
            return new Session(request.sessionId(), asks);
        }

        private final class Session implements OrchestratorSession {

            private final String sessionId;
            private final boolean asks;
            private final SubmissionPublisher<OrchestratorEvent> publisher = new SubmissionPublisher<>();
            private volatile String running;

            Session(String sessionId, boolean asks) {
                this.sessionId = sessionId;
                this.asks = asks;
            }

            @Override
            public String orchestratorSessionId() {
                return sessionId;
            }

            @Override
            public SayMode say(UserInput input) {
                if (sayBreaks != null) {
                    throw sayBreaks;
                }
                CountDownLatch told = opening;
                if (told != null) {
                    opening = null;
                    told.countDown();
                    try {
                        goOn.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                speakers.add(input.speaker());
                String workflowId = "turn-" + workflows.incrementAndGet();
                running = workflowId;
                Thread thread = new Thread(() -> run(workflowId, input), "scripted-trigger-turn");
                thread.setDaemon(true);
                thread.start();
                return SayMode.STARTED;
            }

            @Override
            public Optional<String> runningWorkflowId() {
                return Optional.ofNullable(running);
            }

            private void run(String workflowId, UserInput input) {
                WorkflowLog log = store.beginWorkflow(sessionId, workflowId, input.speaker(), publisher::submit);
                log.emit(new OrchestratorEvent.WorkflowStarted(workflowId));
                log.emit(new OrchestratorEvent.EntryCompleted(workflowId,
                        new Entry.UserMessage("u-" + workflowId, input.text(), false)));
                if (asks) {
                    log.emit(new OrchestratorEvent.EntryStarted(workflowId, new Entry.Question("q-" + workflowId,
                            "Which branch?", List.of("Seoul"), true, List.of(), null)));
                    long deadline = System.currentTimeMillis() + 15_000;
                    while (!released && System.currentTimeMillis() < deadline) {
                        try {
                            Thread.sleep(10);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
                log.emit(new OrchestratorEvent.EntryCompleted(workflowId,
                        new Entry.AgentMessage("a-" + workflowId, "Done.")));
                log.emit(new OrchestratorEvent.WorkflowCompleted(workflowId, WorkflowStatus.COMPLETED, null));
                running = null;
            }

            @Override
            public void answer(String questionId, Answer answer) {
            }

            @Override
            public void interrupt() {
                interrupted.incrementAndGet();
            }

            @Override
            public Flow.Publisher<OrchestratorEvent> events() {
                return publisher;
            }

            @Override
            public void close() {
            }
        }
    }
}
