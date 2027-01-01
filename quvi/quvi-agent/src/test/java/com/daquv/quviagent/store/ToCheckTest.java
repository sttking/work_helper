package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.store.SessionStore.ListSignal;
import com.daquv.quviagent.store.SessionStore.StoredEntry;
import com.daquv.quviagent.store.SessionStore.ToCheck;
import com.daquv.quviagent.store.SessionStore.ToCheck.Why;
import com.daquv.quviagent.store.SessionStore.TurnStarter;

/**
 * invariant — what a person has to check is one row per session, newest first: a session that waits on their answer or
 * approval, until the wait is over and whatever they read; one where another person spoke or shared an answer, and one where
 * their Conversation Trigger answered, failed or was switched off, until they read it. An answer to their own turn is
 * never there. Every instance reads the same list, and each change of it sends a list signal.
 *
 * Rule: CVL-I15, CVL-I16
 */
@SpringBootTest
class ToCheckTest {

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

    private final String ada = person("ada");
    private final String bob = person("bob");

    private DbSessionStore instance(String name) {
        return instance(name, Clock.systemUTC());
    }

    private DbSessionStore instance(String name, Clock clock) {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, transactionManager,
                clock, new AgentInstance(name, "boot-" + name));
    }

    /** 다음 말이 앞의 읽음 표시보다 나중으로 저장될 만큼 기다린다. */
    void later() throws InterruptedException {
        Thread.sleep(5);
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String person(String name) {
        return "person:" + name + "-" + id();
    }

    private static String open(DbSessionStore store, String owner) {
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", owner);
        return session;
    }

    private static WorkflowLog begin(DbSessionStore store, String session, String workflow, String person) {
        WorkflowLog log = store.beginWorkflow(session, workflow, person, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), "how much?",
                false)));
        return log;
    }

    private String turn(DbSessionStore store, String session, String person) throws InterruptedException {
        String workflow = "turn-" + id();
        WorkflowLog log = begin(store, session, workflow, person);
        // 말과 답이 같은 밀리초에 끝나면 둘을 가를 수 없다 — 실제 턴은 그보다 길다.
        later();
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "this much")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        return workflow;
    }

    private static List<String> ids(DbSessionStore store, String person) {
        return store.toCheck(person).stream().map(c -> c.session().id()).toList();
    }

    @Test
    void theAnswerToThePersonsOwnTurnIsNotThere_andATriggersAnswerIsUntilItIsRead() throws Exception {
        DbSessionStore store = instance("a");
        turn(store, open(store, ada), ada);
        String morning = open(store, ada);
        store.stampNextTurn(morning, 7L);
        turn(store, morning, ada);

        assertThat(store.toCheck(ada)).extracting(c -> c.session().id(), ToCheck::why)
                .containsExactly(tuple(morning, Why.TRIGGER));
        assertThat(store.toCheck(bob)).isEmpty();

        store.markRead(morning, ada, store.toCheck(ada).get(0).at());

        assertThat(store.toCheck(ada)).as("reading up to the row's time takes it out").isEmpty();
    }

    @Test
    void aTurnTheTriggerOpensDoesNotReadTheAnswerBeforeIt() throws Exception {
        DbSessionStore store = instance("a");
        String issue = open(store, ada);
        store.stampNextTurn(issue, 7L);
        turn(store, issue, ada);
        later();

        store.stampNextTurn(issue, 7L);
        begin(store, issue, "turn-" + id(), ada);

        assertThat(ids(store, ada)).as("the first answer is still unread while the next turn runs").containsExactly(issue);
    }

    @Test
    void aSessionThatWaitsStaysWhateverIsRead_andLeavesWhenTheWaitIsOver() throws Exception {
        DbSessionStore store = instance("a");
        DbSessionStore other = instance("b");
        String session = open(store, ada);
        String workflow = "turn-" + id();
        WorkflowLog log = begin(store, session, workflow, ada);
        assertThat(store.toCheck(ada)).as("a running session is not there").isEmpty();
        List<ListSignal> signals = new CopyOnWriteArrayList<>();
        store.watchList(ada, signals::add);

        Entry.Question question = new Entry.Question("q-" + id(), "Which month?", List.of(), true);
        log.emit(new OrchestratorEvent.EntryStarted(workflow, question));

        assertThat(signals).extracting(ListSignal::sessionId).contains(session);
        later();
        store.markRead(session, ada, null);
        assertThat(other.toCheck(ada)).extracting(c -> c.session().id(), ToCheck::why)
                .containsExactly(tuple(session, Why.WAITING));

        signals.clear();
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, question.answered("March")));

        assertThat(signals).extracting(ListSignal::sessionId).contains(session);
        assertThat(other.toCheck(ada)).isEmpty();
    }

    @Test
    void aTurnThatStopsWhileItWaitsLeaves() {
        DbSessionStore store = instance("a");
        String session = open(store, ada);
        String workflow = "turn-" + id();
        WorkflowLog log = begin(store, session, workflow, ada);
        log.emit(new OrchestratorEvent.EntryStarted(workflow, new Entry.Question("q-" + id(), "Which?", List.of(), true)));
        assertThat(ids(store, ada)).containsExactly(session);

        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.INTERRUPTED, null));

        assertThat(store.toCheck(ada)).isEmpty();
    }

    @Test
    void anotherPersonsWordsAndSharedAnswersAreThere_andWhatOnlyTheyAreAskedIsNot() throws Exception {
        DbSessionStore store = instance("a");
        String session = open(store, ada);
        store.addPerson(session, ada, "Ada");
        store.addPerson(session, bob, "Bob");
        store.markRead(session, ada, null);
        store.markRead(session, bob, null);
        later();

        store.recordPersonMessage(session, bob, "look at this");
        assertThat(store.toCheck(ada)).extracting(ToCheck::why).containsExactly(Why.WORDS);
        assertThat(store.toCheck(bob)).as("the one who spoke has nothing to check").isEmpty();
        store.markRead(session, ada, null);
        later();

        String workflow = "turn-" + id();
        WorkflowLog log = begin(store, session, workflow, bob);
        store.markRead(session, ada, null);
        later();
        Entry.Question question = new Entry.Question("q-" + id(), "Which month?", List.of(), true);
        log.emit(new OrchestratorEvent.EntryStarted(workflow, question));
        assertThat(store.toCheck(ada)).as("the question waits on the one who asked").isEmpty();
        assertThat(ids(store, bob)).containsExactly(session);

        log.emit(new OrchestratorEvent.EntryCompleted(workflow, question.answered("March")));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "this much")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        assertThat(store.toCheck(ada)).as("an answer only its asker sees").isEmpty();

        store.share(session, workflow, bob);
        List<ToCheck> shared = store.toCheck(ada);
        assertThat(shared).extracting(ToCheck::why).containsExactly(Why.WORDS);
        assertThat(store.toCheck(bob)).isEmpty();

        // 초로 반올림하는 DBMS 에서는 방금 공유한 때가 지금보다 뒤로 적힌다 — 시계가 그만큼 늦은 인스턴스로 읽는다.
        instance("late", Clock.offset(Clock.systemUTC(), Duration.ofMillis(-900)))
                .markRead(session, ada, shared.get(0).at());
        assertThat(store.toCheck(ada)).as("what was read leaves, however late the reader's clock is").isEmpty();
    }

    /** 시험이 옮기는 시계. */
    private static final class Hands extends Clock {
        private volatile Instant now;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    // 초까지만 두는 DBMS 는 0.49 초를 내려, 0.51 초를 올려 적는다 — 턴이 선 때와 그 말의 때 사이에 그 자리가 있다.
    @Test
    void wordsReadRightAfterTheyWereSaidAreRead_alsoWhereTheDbmsKeepsWholeSeconds() {
        Instant second = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Hands hands = new Hands();
        hands.now = second;
        DbSessionStore store = instance("a", hands);
        String session = open(store, ada);
        store.addPerson(session, ada, "Ada");
        store.addPerson(session, bob, "Bob");
        String workflow = "turn-" + id();
        hands.now = second.plusMillis(490);
        WorkflowLog log = store.beginWorkflow(session, workflow, bob, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        hands.now = second.plusMillis(510);
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), "how much?",
                false)));
        assertThat(ids(store, ada)).containsExactly(session);

        hands.now = second.plusMillis(520);
        store.markRead(session, ada, null);

        assertThat(store.toCheck(ada)).isEmpty();
    }

    @Test
    void theFailureOfATriggerStandsInItsSessionAsTheSystemsWords() throws Exception {
        DbSessionStore store = instance("a");
        String session = open(store, ada);
        store.stampNextTurn(session, 7L);
        turn(store, session, ada);
        store.markRead(session, ada, null);
        later();
        assertThat(store.sessionOfTrigger(ada, 7L)).contains(session);
        assertThat(store.sessionOfTrigger(ada, 8L)).isEmpty();
        assertThat(store.sessionOfTrigger(bob, 7L)).as("another person's trigger").isEmpty();

        store.recordTriggerMessage(session, ada, 7L, new Entry.SystemMessage("system-" + id(),
                Entry.SystemMessage.TRIGGER_FAILED, "Morning summary", "the turn ended failed"));

        assertThat(store.toCheck(ada)).extracting(c -> c.session().id(), ToCheck::why)
                .containsExactly(tuple(session, Why.TRIGGER));
        List<StoredEntry> read = store.entries(session, ada, null, 10);
        assertThat(read).last().satisfies(e -> {
            assertThat(e.workflowId()).as("no turn stands behind it").isNull();
            assertThat(e.entry()).isInstanceOfSatisfying(Entry.SystemMessage.class, m -> {
                assertThat(m.code()).isEqualTo("trigger.failed");
                assertThat(m.source()).isEqualTo("Morning summary");
                assertThat(m.detail()).isEqualTo("the turn ended failed");
            });
        });
        assertThat(store.find(session, ada).orElseThrow().unread()).as("no agent answered").isFalse();
    }

    @Test
    void rowsStandNewestFirst_andASessionOfTwoReasonsIsOneRowThatWaits() throws Exception {
        DbSessionStore store = instance("a");
        String first = open(store, ada);
        store.stampNextTurn(first, 7L);
        turn(store, first, ada);
        later();
        String second = open(store, ada);
        store.stampNextTurn(second, 8L);
        turn(store, second, ada);
        assertThat(ids(store, ada)).containsExactly(second, first);
        later();

        String workflow = "turn-" + id();
        store.stampNextTurn(first, 7L);
        begin(store, first, workflow, ada).emit(new OrchestratorEvent.EntryStarted(workflow,
                new Entry.Question("q-" + id(), "Which?", List.of(), true)));

        assertThat(store.toCheck(ada)).extracting(c -> c.session().id(), ToCheck::why)
                .containsExactly(tuple(first, Why.WAITING), tuple(second, Why.TRIGGER));
    }

    @Test
    void aSessionOfBackgroundWorkIsNeverThere() throws Exception {
        DbSessionStore store = instance("a");
        String session = open(store, ada);
        store.unlist(session, "STARTER_VERIFY");
        store.stampNextTurn(session, 7L);
        turn(store, session, ada);

        assertThat(store.toCheck(ada)).isEmpty();
    }

    @Test
    void theDefaultChatsOwnWordsToASubSessionAreNotAnotherPersons() throws Exception {
        DbSessionStore store = instance("a");
        String work = open(store, ada);
        store.stampNextStarter(work, new TurnStarter(SubSessionStore.STARTED_BY_DEFAULT_CHAT, null));
        turn(store, work, ada);

        assertThat(store.toCheck(ada)).as("a finished piece of work is found in the default chat").isEmpty();
    }

    @Test
    void wordsAPersonAddsToATurnTheyDidNotOpenAreThereForTheOthers_andWhatWasPutInForThemIsNot() throws Exception {
        DbSessionStore store = instance("a");
        store.wordsOfAgent(text -> text.startsWith("[agent]"));
        String triggered = open(store, ada);
        String restarted = open(store, ada);
        store.stampNextTurn(triggered, 7L);
        store.stampNextStarter(restarted, new TurnStarter(SubSessionStore.STARTED_BY_RESTART, null));
        for (String session : List.of(triggered, restarted)) {
            store.addPerson(session, ada, "Ada");
            store.addPerson(session, bob, "Bob");
            store.markRead(session, bob, null);
            later();
            String workflow = "turn-" + id();
            WorkflowLog log = begin(store, session, workflow, ada);
            join(log, workflow, "[agent] go on");
            join(log, workflow, OpenableAddresses.appNotice() + " done");
            assertThat(ids(store, bob)).as("nobody has spoken yet").doesNotContain(session);

            // 저장된 글이 여러 조각인 긴 말도 사람의 말이다.
            join(log, workflow, session.equals(triggered) ? "and by region" : "and by region ".repeat(2000));

            assertThat(store.toCheck(bob)).extracting(c -> c.session().id(), ToCheck::why)
                    .contains(tuple(session, Why.WORDS));
            assertThat(ids(store, ada)).as("the one who spoke has nothing to check").doesNotContain(session);
            store.markRead(session, bob, null);
            assertThat(ids(store, bob)).as("reading up to the words takes the row out").doesNotContain(session);
        }
    }

    private static void join(WorkflowLog log, String workflow, String text) {
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), text, true)));
    }
}
