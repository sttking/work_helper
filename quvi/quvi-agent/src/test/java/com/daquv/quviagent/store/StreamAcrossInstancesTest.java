package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.LongStream;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import jakarta.persistence.EntityManagerFactory;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * invariant — a stream attached to one instance gets what another instance writes: from the entry log, once and in order,
 * filtered to what the viewer may see and numbered by what that viewer has seen, so a hidden entry leaves no hole and no
 * trace. The polling that finds it is one read per process, whatever the number of connections.
 */
@SpringBootTest
class StreamAcrossInstancesTest {

    private static final String ADAPTER = "nativeloop";
    private static final String ADA = "person:ada";
    private static final String BOB = "person:bob";
    private static final String SECRET = "rows only Ada's access rule lets through";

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
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private DbSessionStore instance(String name) {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance(name, "boot-" + name));
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private String twoPeople(DbSessionStore store) {
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        store.addPerson(session, BOB, "Bob");
        return session;
    }

    /** One workflow the way the loop writes it: a question, a tool call with its result, the answer. */
    private static String workflow(DbSessionStore store, String session, String person, String question) {
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, person, e -> {
        });
        String call = "call-" + id();
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), question, false)));
        Entry.ToolCall running = new Entry.ToolCall(call, "lookup", Map.of("q", "x"), "running", null, Instant.now(), null,
                null, null);
        log.emit(new OrchestratorEvent.EntryStarted(workflow, running));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall(call, "lookup", Map.of("q", "x"),
                "completed", SECRET, running.startedAt(), Instant.now(), null, null)));
        log.message(LlmMessage.assistant("the answer " + question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "the answer " + question)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        return workflow;
    }

    private static List<Long> numbers(List<FeedEvent> events) {
        return events.stream().filter(e -> e.event() != null).map(e -> e.seq() >> SessionFeed.SUB_BITS).toList();
    }

    private static List<String> kinds(List<FeedEvent> events) {
        return events.stream().map(e -> e.event() instanceof OrchestratorEvent.EntryCompleted c
                ? "completed:" + c.entry().getClass().getSimpleName()
                : e.event() instanceof OrchestratorEvent.EntryStarted s ? "started:" + s.entry().getClass().getSimpleName()
                : e.event() == null ? "state:" + e.state() : e.event().getClass().getSimpleName()).toList();
    }

    @Test
    void aStreamOnOneInstanceGetsWhatAnotherInstanceWritesWithinThePollingInterval() throws Exception {
        DbSessionStore writer = instance("a");
        DbSessionStore server = instance("b");
        String session = "conv-" + id();
        writer.open(session, null, ADAPTER, ADA);
        List<FeedEvent> got = new CopyOnWriteArrayList<>();
        server.attach(session, ADA, 0, got::add);
        SessionTail tail = new SessionTail(server, 25);
        tail.start();
        try {
            workflow(writer, session, ADA, "who sold most?");

            long deadline = System.currentTimeMillis() + 5_000;
            while (!kinds(got).contains("WorkflowCompleted") && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
        } finally {
            tail.stop();
        }

        assertThat(kinds(got)).contains("WorkflowStarted", "completed:UserMessage", "completed:ToolCall",
                "completed:AgentMessage", "WorkflowCompleted");
        assertThat(numbers(got)).as("numbers only grow, each event once").isSorted().doesNotHaveDuplicates();
    }

    @Test
    void aMissedPollIsCaughtUpByTheNextOneWithNothingTwiceOrOutOfOrder() {
        DbSessionStore writer = instance("a");
        DbSessionStore server = instance("b");
        String session = "conv-" + id();
        writer.open(session, null, ADAPTER, ADA);
        List<FeedEvent> got = new CopyOnWriteArrayList<>();
        server.attach(session, ADA, 0, got::add);
        SessionTail tail = new SessionTail(server, 0);

        workflow(writer, session, ADA, "first");
        // the signal for the first workflow is lost: no poll runs before the second workflow is written
        workflow(writer, session, ADA, "second");
        assertThat(got).as("nothing arrived without a poll").isEmpty();

        assertThat(tail.pollOnce()).isEqualTo(1);
        List<String> afterOnePoll = kinds(got);
        assertThat(afterOnePoll.stream().filter("WorkflowStarted"::equals)).hasSize(2);
        assertThat(afterOnePoll.stream().filter("completed:AgentMessage"::equals)).hasSize(2);
        assertThat(numbers(got)).as("in the order written, each once").isSorted().doesNotHaveDuplicates();

        assertThat(tail.pollOnce()).as("a poll with nothing new delivers nothing").isZero();
        assertThat(kinds(got)).isEqualTo(afterOnePoll);
    }

    @Test
    void whatTheServingInstanceWritesItselfComesAfterWhatTheOtherOneHadAlreadyWritten() {
        DbSessionStore other = instance("a");
        DbSessionStore server = instance("b");
        String session = twoPeopleSharing(other);
        List<FeedEvent> got = new CopyOnWriteArrayList<>();
        server.attach(session, BOB, 0, got::add);

        other.recordPersonMessage(session, ADA, "from the other instance");
        server.recordPersonMessage(session, BOB, "from the serving instance");

        assertThat(got).extracting(e -> e.event() instanceof OrchestratorEvent.EntryCompleted c
                && c.entry() instanceof Entry.UserMessage m ? m.text() : null).filteredOn(t -> t != null)
                .containsExactly("from the other instance", "from the serving instance");
        assertThat(numbers(got)).containsExactly(1L, 2L);
    }

    private String twoPeopleSharing(DbSessionStore store) {
        return twoPeople(store);
    }

    @Test
    void aTurnAfterTheOtherInstancesTurnIsNumberedAfterIt() {
        DbSessionStore first = instance("a");
        DbSessionStore second = instance("b");
        String session = "conv-" + id();
        first.open(session, null, ADAPTER, ADA);

        // Deployed and rolled back: the first instance still remembers the number it had reached itself.
        List<String> turns = List.of(workflow(first, session, ADA, "one"), workflow(second, session, ADA, "two"),
                workflow(first, session, ADA, "three"));

        List<FeedEvent> read = instance("c").attach(session, ADA, 0, e -> { }).replay();
        assertThat(read.stream().filter(e -> e.event() instanceof OrchestratorEvent.WorkflowStarted
                || e.event() instanceof OrchestratorEvent.WorkflowCompleted).map(e -> e.event().workflowId()).toList())
                .as("no turn stands among another's events")
                .containsExactly(turns.get(0), turns.get(0), turns.get(1), turns.get(1), turns.get(2), turns.get(2));
        assertThat(numbers(read)).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void theOtherPersonsStreamGetsNoRequesterEntryAndNoHoleInItsNumbers() {
        DbSessionStore writer = instance("a");
        DbSessionStore server = instance("b");
        String session = twoPeople(writer);
        List<FeedEvent> ada = new CopyOnWriteArrayList<>();
        List<FeedEvent> bob = new CopyOnWriteArrayList<>();
        server.attach(session, ADA, 0, ada::add);
        server.attach(session, BOB, 0, bob::add);
        SessionTail tail = new SessionTail(server, 0);

        String adasWorkflow = workflow(writer, session, ADA, "ada asks");
        writer.recordPersonMessage(session, BOB, "bob remarks");
        tail.pollOnce();

        assertThat(kinds(ada)).contains("completed:ToolCall", "completed:AgentMessage", "WorkflowStarted");
        assertThat(kinds(bob)).as("Bob sees what is for the conversation and nothing Ada's turn made")
                .doesNotContain("completed:ToolCall", "started:ToolCall", "completed:AgentMessage", "WorkflowStarted",
                        "WorkflowCompleted");
        assertThat(bob.toString()).doesNotContain(SECRET);
        assertThat(numbers(bob)).as("Bob's numbers are his own count")
                .containsExactlyElementsOf(LongStream.rangeClosed(1, numbers(bob).size()).boxed().toList());
        assertThat(bob).extracting(FeedEvent::state).as("no state tells Bob an Ada-only wait").doesNotContain("asking");

        // once Ada shares, the agent's answer reaches Bob, continuing his count
        long bobsLast = numbers(bob).get(numbers(bob).size() - 1);
        assertThat(writer.share(session, adasWorkflow, ADA).outcome()).isEqualTo(SessionStore.Shared.Outcome.SHARED);
        tail.pollOnce();
        assertThat(kinds(bob)).contains("completed:AgentMessage").doesNotContain("completed:ToolCall");
        assertThat(numbers(bob).get(numbers(bob).size() - 1)).isEqualTo(bobsLast + 1);
    }

    @Test
    void theNumberOfPollingQueriesDoesNotGrowWithTheNumberOfStreams() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        DbSessionStore server = instance("b");
        DbSessionStore writer = instance("a");
        SessionTail tail = new SessionTail(server, 0);
        String first = "conv-" + id();
        writer.open(first, null, ADAPTER, ADA);
        server.attach(first, ADA, 0, e -> {
        });
        statistics.clear();
        tail.pollOnce();
        long withOneStream = statistics.getPrepareStatementCount();

        for (int c = 0; c < 12; c++) {
            String session = "conv-" + id();
            writer.open(session, null, ADAPTER, ADA);
            for (int viewers = 0; viewers < 5; viewers++) {
                server.attach(session, ADA, 0, e -> {
                });
            }
        }
        statistics.clear();
        tail.pollOnce();
        long withManyStreams = statistics.getPrepareStatementCount();

        assertThat(withOneStream).isPositive();
        assertThat(withManyStreams).isEqualTo(withOneStream);
        assertThat(new SessionTail(instance("idle"), 0).pollOnce()).as("no stream, no read").isZero();
    }
}
