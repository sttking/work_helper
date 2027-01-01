package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
import com.daquv.quviagent.store.SessionStore.ListSignal;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.Shared;

/**
 * invariant — a person's read mark of a Session is theirs alone, never goes backwards and never runs ahead of the server;
 * a row is unread only while an agent answer the person can see — one shared after it completed counts for the others from
 * the share — came after it, never through people's words; the pin is
 * the person's, and leaving takes it. A list signal reaches the person's open lists: a read only when the mark moved, a
 * change when a Workflow ends, and — on another instance — through the poll, a deletion included. A write confirmation
 * waiting on a person makes the row asking for that person only, and its start and end change the row. Pages of the list
 * hold every Session once, however close together they moved.
 *
 * Rule: CVL-I1, CVL-I2, CVL-I3, CVL-I4, CVL-I5, CVL-I6, CVL-I7
 */
@SpringBootTest
class SessionListMarksTest {

    private static final String ADAPTER = "nativeloop";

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

    private DbSessionStore instance(String name) {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance(name, "boot-" + name));
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    // 사람 키는 시험마다 새로 짓는다 — 같은 DB 를 쓰는 다른 시험의 줄이 이 사람의 목록에 섞이지 않게.
    private static String person(String name) {
        return "person:" + name + "-" + id();
    }

    private static String open(DbSessionStore store, String owner) {
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, owner);
        return session;
    }

    /** A person's message, then the agent's answer a little later, as a turn writes them. */
    private static String turn(DbSessionStore store, String session, String person) throws InterruptedException {
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, person, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), "how much?",
                false)));
        // 말과 답이 같은 밀리초에 끝나면 둘을 가를 수 없다 — 실제 턴은 그보다 길다.
        Thread.sleep(5);
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "this much")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        return workflow;
    }

    private static SessionInfo row(DbSessionStore store, String session, String person) {
        return store.find(session, person).orElseThrow();
    }

    @Test
    void sessionsThatMovedInTheSameMillisecondAllStandInThePagesOnce() {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        List<String> newestFirst = List.of(open(store, ada), open(store, ada), open(store, ada));
        LocalDateTime moved = LocalDateTime.of(2026, 12, 1, 9, 0, 0, 7_000_000);
        for (int i = 0; i < 3; i++) {
            QuringSession row = sessions.findById(newestFirst.get(i)).orElseThrow();
            row.setUpdatedAt(moved.plusNanos((900 - 400 * i) * 1_000L));
            sessions.save(row);
        }

        List<String> read = new ArrayList<>();
        String cursor = null;
        List<SessionInfo> page;
        do {
            page = store.list(ada, null, cursor, 1);
            read.add(page.get(0).id());
            cursor = page.get(0).cursor();
        } while (page.size() > 1);

        assertThat(read).isEqualTo(newestFirst);
    }

    @Test
    void theReadMarkNeverGoesBackwardsAndAFutureTimeIsTheServersNow() {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String session = open(store, ada);

        long before = System.currentTimeMillis();
        long stored = store.markRead(session, ada, before + 3_600_000L).orElseThrow();
        long after = System.currentTimeMillis();

        assertThat(stored).as("a time ahead of the server is the server's now").isBetween(before, after);
        assertThat(store.markRead(session, ada, before - 60_000L)).as("an earlier time leaves the stored mark")
                .contains(stored);
        assertThat(store.markRead(session, ada, stored)).as("the same time changes nothing").contains(stored);
        assertThat(row(store, session, ada).readAt()).isEqualTo(stored);
        assertThat(store.markRead(session, ada, null).orElseThrow()).as("no time is the server's now")
                .isGreaterThanOrEqualTo(stored);
    }

    @Test
    void aPersonMovesOnlyTheirOwnMarkAndANonParticipantFindsNoSession() {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String bob = person("bob");
        String cal = person("cal");
        String session = open(store, ada);
        store.addPerson(session, bob, "Bob");
        long adas = store.markRead(session, ada, System.currentTimeMillis() - 10_000L).orElseThrow();

        store.markRead(session, bob, null);
        store.pin(session, bob, true);

        assertThat(row(store, session, ada).readAt()).as("Bob's read is not Ada's").isEqualTo(adas);
        assertThat(row(store, session, ada).pinned()).as("Bob's pin is not Ada's").isFalse();
        assertThat(store.markRead(session, cal, null)).as("not a participant").isEmpty();
        assertThat(store.pin(session, cal, true)).isEmpty();
        assertThat(store.markRead("conv-missing-" + id(), ada, null)).as("no such session").isEmpty();
    }

    @Test
    void aRowIsUnreadOnlyWhileAnAnswerTheReaderCanSeeCameAfterTheirMark() throws Exception {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String bob = person("bob");
        String session = open(store, ada);
        assertThat(row(store, session, ada).unread()).as("no answer yet").isFalse();

        turn(store, session, ada);
        SessionInfo answered = row(store, session, ada);
        assertThat(answered.answeredAt()).isNotNull();
        assertThat(answered.readAt()).as("speaking marked it read up to then").isNotNull()
                .isLessThan(answered.answeredAt());
        assertThat(answered.unread()).isTrue();

        store.markRead(session, ada, answered.answeredAt());
        assertThat(row(store, session, ada).unread()).isFalse();

        // people's words never make a row unread — neither one's own nor another participant's
        store.addPerson(session, bob, "Bob");
        store.recordPersonMessage(session, bob, "a remark");
        store.recordPersonMessage(session, ada, "a reply");
        assertThat(row(store, session, ada).unread()).isFalse();
        assertThat(row(store, session, ada).answeredAt()).isEqualTo(answered.answeredAt());

        // with two people Bob's turn is his alone: its answer is not one Ada can see
        turn(store, session, bob);
        assertThat(row(store, session, ada).answeredAt()).isEqualTo(answered.answeredAt());
        assertThat(row(store, session, ada).unread()).isFalse();
        assertThat(row(store, session, bob).unread()).isTrue();
    }

    @Test
    void anAnswerSharedAfterItCompletedIsUnreadForTheOthersButNotForWhoSharedIt() throws Exception {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String bob = person("bob");
        String session = open(store, ada);
        store.addPerson(session, bob, "Bob");
        String workflow = turn(store, session, bob);
        SessionInfo before = row(store, session, bob);
        store.markRead(session, bob, before.answeredAt());
        store.markRead(session, ada, null);
        assertThat(row(store, session, ada).unread()).as("Bob's answer is Bob's alone until shared").isFalse();
        Thread.sleep(5);

        assertThat(store.share(session, workflow, bob).outcome()).isEqualTo(Shared.Outcome.SHARED);

        assertThat(row(store, session, ada).unread()).as("new to Ada from the share").isTrue();
        assertThat(row(store, session, ada).answeredAt()).isGreaterThan(before.answeredAt());
        assertThat(row(store, session, bob).unread()).as("sharing is not news to who shared").isFalse();
        assertThat(row(store, session, bob).answeredAt()).isEqualTo(before.answeredAt());

        store.markRead(session, ada, null);
        assertThat(row(store, session, ada).unread()).as("a mark after the share reads it").isFalse();
    }

    @Test
    void anAnswerWrittenAfterAPersonJoinedTheRunningWorkflowIsNotUnreadForThem() throws Exception {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String bob = person("bob");
        String session = open(store, ada);
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ada, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), "how much?",
                false)));
        store.addPerson(session, bob, "Bob");
        store.markRead(session, bob, null);
        Thread.sleep(5);
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "this much")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        assertThat(store.entries(session, bob, null, 50)).extracting(e -> e.entry())
                .noneMatch(e -> e instanceof Entry.AgentMessage);
        assertThat(row(store, session, bob).answeredAt()).as("Bob cannot see the answer").isNull();
        assertThat(row(store, session, bob).unread()).isFalse();
        assertThat(row(store, session, ada).unread()).isTrue();

        assertThat(store.share(session, workflow, ada).outcome()).isEqualTo(Shared.Outcome.SHARED);
        assertThat(row(store, session, bob).unread()).as("new to Bob from the share").isTrue();
    }

    @Test
    void anAnswerWrittenBeforeAPersonJoinedCountsForThemWhenTheWorkflowEnds() throws Exception {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String bob = person("bob");
        String session = open(store, ada);
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ada, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "this much")));
        store.addPerson(session, bob, "Bob");
        store.markRead(session, bob, null);
        Thread.sleep(5);
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        assertThat(store.entries(session, bob, null, 50)).extracting(e -> e.entry())
                .anyMatch(e -> e instanceof Entry.AgentMessage);
        assertThat(row(store, session, bob).unread()).isTrue();
    }

    @Test
    void thePinIsThePersonsAndLeavingTakesIt() {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String bob = person("bob");
        String session = open(store, ada);
        store.addPerson(session, bob, "Bob");

        assertThat(store.pin(session, bob, true)).contains(true);
        assertThat(store.pin(session, bob, true)).as("pinning twice changes nothing").contains(true);
        assertThat(store.standing(bob, List.of())).extracting(SessionInfo::id).containsExactly(session);
        assertThat(store.pin(session, bob, false)).contains(false);
        assertThat(store.standing(bob, List.of())).isEmpty();

        store.pin(session, bob, true);
        store.removePerson(session, bob);
        store.addPerson(session, bob, "Bob");

        assertThat(row(store, session, bob).pinned()).as("back in, not pinned").isFalse();
    }

    @Test
    void theListStreamGetsAReadOnlyWhenTheMarkMovedAndAChangeWhenAWorkflowEnds() throws Exception {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String session = open(store, ada);
        List<ListSignal> got = new CopyOnWriteArrayList<>();
        Runnable detach = store.watchList(ada, got::add);

        long stored = store.markRead(session, ada, null).orElseThrow();
        store.markRead(session, ada, stored - 1_000L);
        store.markRead(session, ada, stored);

        assertThat(got).containsExactly(new ListSignal(session, stored));

        got.clear();
        turn(store, session, ada);
        assertThat(got).as("start, end, and the speaker's own read").contains(new ListSignal(session, null));
        assertThat(got.get(got.size() - 1)).as("the end comes last").isEqualTo(new ListSignal(session, null));

        detach.run();
        got.clear();
        store.markRead(session, ada, null);
        assertThat(got).as("a closed stream gets nothing").isEmpty();
    }

    @Test
    void aChangeMadeOnAnotherInstanceReachesTheWatchedPersonOnThePoll() throws Exception {
        DbSessionStore here = instance("a");
        DbSessionStore there = instance("b");
        String ada = person("ada");
        String bob = person("bob");
        String session = open(there, ada);
        there.addPerson(session, bob, "Bob");
        List<ListSignal> adas = new CopyOnWriteArrayList<>();
        List<ListSignal> bobs = new CopyOnWriteArrayList<>();
        here.watchList(ada, adas::add);
        here.watchList(bob, bobs::add);
        SessionListTail tail = new SessionListTail(here.listFeed(), 0);
        tail.pollOnce();
        adas.clear();
        bobs.clear();

        long read = there.markRead(session, ada, null).orElseThrow();
        assertThat(adas).as("nothing arrives without a poll").isEmpty();
        assertThat(tail.pollOnce()).isEqualTo(1);
        assertThat(adas).containsExactly(new ListSignal(session, null), new ListSignal(session, read));
        assertThat(bobs).as("Ada's read is hers").isEmpty();

        assertThat(tail.pollOnce()).as("nothing new, nothing sent again").isZero();

        there.pin(session, bob, true);
        tail.pollOnce();
        assertThat(bobs).containsExactly(new ListSignal(session, null));

        adas.clear();
        bobs.clear();
        turn(there, session, ada);
        tail.pollOnce();
        assertThat(adas).contains(new ListSignal(session, null));
        assertThat(bobs).as("a Workflow's end changes the row for every participant")
                .containsExactly(new ListSignal(session, null));

        adas.clear();
        bobs.clear();
        there.removePerson(session, bob);
        tail.pollOnce();
        assertThat(adas).as("a person leaving changes the row of the one who stays, and still reaches the list")
                .contains(new ListSignal(session, null));
        assertThat(bobs).as("and the one who left").contains(new ListSignal(session, null));
    }

    @Test
    void aChangeMadeOnAnotherInstanceBeforeTheFirstPollReachesTheListOnThatPoll() {
        DbSessionStore here = instance("a");
        DbSessionStore there = instance("b");
        String ada = person("ada");
        String session = open(there, ada);
        List<ListSignal> adas = new CopyOnWriteArrayList<>();
        here.watchList(ada, adas::add);

        long read = there.markRead(session, ada, null).orElseThrow();
        new SessionListTail(here.listFeed(), 0).pollOnce();

        assertThat(adas).contains(new ListSignal(session, null), new ListSignal(session, read));
    }

    @Test
    void aChangeMadeOnAnotherInstanceIsNotLostWhenThePersonReadsHereBeforeThePoll() {
        DbSessionStore here = instance("a");
        DbSessionStore there = instance("b");
        String ada = person("ada");
        String session = open(there, ada);
        List<ListSignal> adas = new CopyOnWriteArrayList<>();
        here.watchList(ada, adas::add);
        SessionListTail tail = new SessionListTail(here.listFeed(), 0);
        tail.pollOnce();
        adas.clear();

        there.pin(session, ada, true);
        long read = here.markRead(session, ada, null).orElseThrow();
        assertThat(adas).as("the read is told at once").containsExactly(new ListSignal(session, read));

        tail.pollOnce();
        assertThat(adas).as("the change before the read").contains(new ListSignal(session, null));
        assertThat(tail.pollOnce()).as("told once, not on every poll").isZero();
    }

    @Test
    void aWriteConfirmationWaitingOnThePersonMakesTheirRowAskingAndTheOthersRunning() {
        DbSessionStore store = instance("a");
        String ada = person("ada");
        String bob = person("bob");
        String session = open(store, ada);
        store.addPerson(session, bob, "Bob");
        List<ListSignal> adas = new CopyOnWriteArrayList<>();
        List<ListSignal> bobs = new CopyOnWriteArrayList<>();
        store.watchList(ada, adas::add);
        store.watchList(bob, bobs::add);
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ada, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        adas.clear();
        bobs.clear();

        Entry.Confirmation waiting = new Entry.Confirmation("conf-" + id(), "write_file", List.of("save a file"), null,
                System.currentTimeMillis() + 60_000, "waiting", List.of());
        log.emit(new OrchestratorEvent.EntryStarted(workflow, waiting));

        assertThat(row(store, session, ada).state()).isEqualTo("asking");
        assertThat(row(store, session, bob).state()).as("what Ada is asked is not said to Bob").isEqualTo("running");
        assertThat(adas).contains(new ListSignal(session, null));
        assertThat(bobs).contains(new ListSignal(session, null));

        adas.clear();
        bobs.clear();
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, waiting.withState("approved")));

        assertThat(row(store, session, ada).state()).isEqualTo("running");
        assertThat(adas).contains(new ListSignal(session, null));
        assertThat(bobs).contains(new ListSignal(session, null));
    }
}
