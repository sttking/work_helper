package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.store.SessionStore.HandedCard;

/**
 * invariant — the cards that wait on a person stand in one line, the session's own and those of their other sessions together,
 * by when each began to wait and not by when it was read or last written; cards of the same moment keep one order, inside a
 * session the order they were asked in; and every instance gives the same line. One that ended leaves it, and an answered one
 * is in the record of what was answered.
 *
 * Rule: SBS-C7, SBS-C15
 */
@SpringBootTest
class WaitingCardsTest {

    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringNodeRepository nodes;
    @Autowired
    private QuringSessionMemberRepository members;
    @Autowired
    private QuringEventRepository events;
    @Autowired
    private QuringGenerationRepository generations;
    @Autowired
    private QuringTextStoreRepository texts;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private final String ada = "person:ada-" + id();
    private final HandClock clock = new HandClock();

    @Test
    void theOneThatBeganToWaitFirstIsAtTheFront_whicheverSessionItIsOf_onEveryInstance() {
        DbSessionStore one = instance("one");
        DbSessionStore two = instance("two");
        Turn chat = begin(one, "b");
        Turn work = begin(two, "a");
        Turn other = begin(one, "c");
        clock.pass();
        other.confirm("c1");
        clock.pass();
        chat.confirm("c2");
        clock.pass();
        work.ask("q3");
        clock.pass();
        chat.confirm("c4");

        for (DbSessionStore store : List.of(one, two)) {
            assertThat(ids(store.waitingCards(ada, chat.session, true))).containsExactly("c1", "c2", "q3", "c4");
            assertThat(ids(store.waitingCards(ada, chat.session, false))).as("its own only").containsExactly("c2", "c4");
        }
        assertThat(one.waitingCards(ada, chat.session, true)).extracting(HandedCard::at).isSorted();

        other.decided("c1", "approved");
        clock.pass();
        other.confirm("c5");
        assertThat(ids(two.waitingCards(ada, chat.session, true))).containsExactly("c2", "q3", "c4", "c5");
    }

    @Test
    void cardsOfOneMomentKeepTheOrderTheyWereAskedIn_andOneOrderBetweenSessions() {
        DbSessionStore store = instance("one");
        Turn chat = begin(store, "b");
        Turn work = begin(store, "a");
        for (int i = 0; i < 6; i++) {
            chat.confirm("c" + i);
            work.confirm("w" + i);
        }

        assertThat(ids(store.waitingCards(ada, chat.session, true)))
                .containsExactly("w0", "w1", "w2", "w3", "w4", "w5", "c0", "c1", "c2", "c3", "c4", "c5");
    }

    @Test
    void aCardThatEndedLeavesTheLine_andOnlyWhatThePersonAnsweredIsInTheRecord() {
        DbSessionStore store = instance("one");
        Turn chat = begin(store, "b");
        Turn work = begin(store, "a");
        for (String id : List.of("yes", "no", "late", "stopped")) {
            work.confirm(id);
        }
        work.ask("q");
        clock.pass();
        work.decided("no", "rejected");
        clock.pass();
        work.answered("q", "March");
        clock.pass();
        work.decided("yes", "approved");
        work.decided("yes", "done");
        work.decided("late", "expired");
        work.decided("stopped", "cancelled");
        chat.confirm("own");
        chat.decided("own", "approved");

        assertThat(store.waitingCards(ada, chat.session, true)).isEmpty();
        assertThat(ids(store.handedCardsAnswered(ada, chat.session, 10))).containsExactly("no", "q", "yes");
        assertThat(ids(store.handedCardsAnswered(ada, chat.session, 2))).as("the latest ones").containsExactly("q", "yes");
    }

    @Test
    void aTurnThatEndedLeavesNoCardWaiting_butAQuestionItDidNotWaitOnStays() {
        DbSessionStore store = instance("one");
        Turn chat = begin(store, "b");
        chat.confirm("c1");
        chat.askLater("q1");
        chat.end();

        assertThat(ids(store.waitingCards(ada, chat.session, false))).containsExactly("q1");
        assertThat(store.waitingCards("person:bob", chat.session, false)).as("another person").isEmpty();
    }

    @Test
    void aQuestionWhoseTurnWasStoppedIsRecordedWithNoAnswer() {
        DbSessionStore store = instance("one");
        Turn chat = begin(store, "b");
        Turn work = begin(store, "a");
        work.ask("q");
        clock.pass();
        work.answered("q", null);
        work.log.emit(new OrchestratorEvent.WorkflowCompleted(work.workflow, WorkflowStatus.INTERRUPTED, null));

        assertThat(store.waitingCards(ada, chat.session, true)).isEmpty();
        assertThat(store.handedCardsAnswered(ada, chat.session, 10)).singleElement()
                .satisfies(c -> assertThat(((Entry.Question) c.entry()).answer()).isNull());
    }

    private static List<String> ids(List<HandedCard> cards) {
        return cards.stream().map(c -> c.entry().id()).toList();
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private DbSessionStore instance(String name) {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, transactionManager,
                clock, new AgentInstance(name, "boot-" + name));
    }

    /** @param rank 세션 id 의 차례 */
    private Turn begin(DbSessionStore store, String rank) {
        String session = "conv-" + rank + "-" + id();
        store.open(session, null, "nativeloop", ada);
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ada, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        return new Turn(session, workflow, log);
    }

    private record Turn(String session, String workflow, WorkflowLog log) {

        void confirm(String id) {
            log.emit(new OrchestratorEvent.EntryStarted(workflow, confirmation(id, "waiting")));
        }

        void decided(String id, String state) {
            log.emit(new OrchestratorEvent.EntryCompleted(workflow, confirmation(id, state)));
        }

        void ask(String id) {
            log.emit(new OrchestratorEvent.EntryStarted(workflow, question(id, null, false)));
        }

        void answered(String id, String answer) {
            log.emit(new OrchestratorEvent.EntryCompleted(workflow, question(id, answer, false)));
        }

        void askLater(String id) {
            log.emit(new OrchestratorEvent.EntryCompleted(workflow, question(id, null, true)));
        }

        void end() {
            log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        }

        private static Entry.Confirmation confirmation(String id, String state) {
            return new Entry.Confirmation(id, "SendMail", List.of("Send it"), null, Long.MAX_VALUE, state, List.of());
        }

        private static Entry.Question question(String id, String answer, boolean async) {
            return new Entry.Question(id, "Which month?", List.of(), true, List.of(), answer, async);
        }
    }

    // 초 단위로만 간다 — 때를 초까지만 두는 DBMS 에서도 앞뒤가 갈린다.
    private static final class HandClock extends Clock {

        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void pass() {
            now = now.plusSeconds(1);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
