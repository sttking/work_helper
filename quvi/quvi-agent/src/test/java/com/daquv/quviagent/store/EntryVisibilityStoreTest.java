package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.store.SessionStore.Attachment;
import com.daquv.quviagent.store.SessionStore.Shared;
import com.daquv.quviagent.store.SessionStore.StoredEntry;

/**
 * invariant — in a session with several people what a workflow makes is read by the person who started it alone until they
 * share it: every read (entries, replay, live stream, state, the history the agent gets) leaves the others no trace of it, not
 * even a gap in the numbers they see, and a share shows the agent's messages and never the tool calls and results.
 */
@SpringBootTest
class EntryVisibilityStoreTest {

    private static final String ADAPTER = "nativeloop";
    private static final String ADA = "person:ada";
    private static final String BOB = "person:bob";
    private static final String SECRET_RESULT = "rows only Ada's access rule lets through";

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
    private JdbcTemplate jdbc;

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

    /** A workflow the way the loop writes it: a question, a tool call with its result, the answer. Returns the workflow id. */
    private String workflow(DbSessionStore store, String session, String person, String question) {
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, person, e -> {
        });
        String call = "call-" + id();
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(LlmMessage.user(question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), question, false)));
        Entry.ToolCall running = new Entry.ToolCall(call, "lookup", Map.of("q", "x"), "running", null, Instant.now(), null,
                null, null);
        log.emit(new OrchestratorEvent.EntryStarted(workflow, running));
        log.message(LlmMessage.assistantWithToolCalls(List.of(ToolCall.builder().id(call).name("lookup")
                .arguments(Map.of("q", "x")).build())));
        log.message(LlmMessage.toolResult(call, SECRET_RESULT));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall(call, "lookup", Map.of("q", "x"),
                "completed", SECRET_RESULT, running.startedAt(), Instant.now(), null, null)));
        log.message(LlmMessage.assistant("the answer " + question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "the answer " + question)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        return workflow;
    }

    private static List<String> contents(List<LlmMessage> messages) {
        return messages.stream().map(LlmMessage::getContent).toList();
    }

    @Test
    void aSessionOfOnePersonKeepsEveryEntryForTheWholeSessionAsBefore() {
        DbSessionStore store = instance("a");
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);

        String workflow = workflow(store, session, ADA, "alone");

        assertThat(jdbc.queryForList("SELECT visibility FROM quring_node WHERE workflow_id = ?", String.class,
                workflow)).allMatch(v -> v == null);
        assertThat(jdbc.queryForList("SELECT visibility FROM quring_event WHERE workflow_id = ?", String.class,
                workflow)).isNotEmpty().allMatch(v -> v == null);
        assertThat(visibilityOf(workflow)).isNull();
        assertThat(store.historyFor(session, ADA)).as("the history in memory is already everyone's").isEmpty();
    }

    @Test
    void whatTheAppPutInForOnePersonIsInNeitherTheOthersScreenNorTheirAgentsHistory() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        String notice = OpenableAddresses.appNotice() + "\n" + SECRET_RESULT;

        String workflow = workflow(store, session, ADA, notice);
        store.recordPersonMessage(session, ADA, notice);

        assertThat(store.entries(session, BOB, null, 50)).isEmpty();
        assertThat(contents(store.conversationOf(session, BOB))).isEmpty();
        assertThat(store.entries(session, ADA, null, 50)).filteredOn(e -> e.entry() instanceof Entry.UserMessage).hasSize(2);
        assertThat(contents(store.conversationOf(session, ADA))).contains(notice);

        store.share(session, workflow, ADA);
        assertThat(store.entries(session, BOB, null, 50)).extracting(StoredEntry::entry)
                .singleElement().isInstanceOf(Entry.AgentMessage.class);
    }

    @Test
    void withTwoPeopleWhatTheWorkflowMakesIsForTheRequesterAndAPersonsOwnMessageIsForTheSession() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);

        String workflow = workflow(store, session, ADA, "who sold most?");
        store.recordPersonMessage(session, BOB, "a plain remark");

        // Node 는 자기 줄에, 말은 그 사건에 보이는 범위가 있다.
        Map<String, String> byKind = new java.util.HashMap<>();
        jdbc.query("SELECT node_name, visibility FROM quring_node WHERE workflow_id = ? AND node_name = 'toolCall'",
                rs -> {
                    byKind.put(rs.getString(1), rs.getString(2));
                }, workflow);
        Map<String, String> said = texts(workflow);
        jdbc.query("SELECT target_id, visibility FROM quring_event WHERE workflow_id = ? AND event_type LIKE "
                + "'message.%'", rs -> {
                    byKind.put(said.get(rs.getString(1)), rs.getString(2));
                }, workflow);
        assertThat(byKind).containsEntry("toolCall", "requester").containsEntry("agent", "requester")
                .containsEntry("user", null);
        assertThat(visibilityOf(workflow)).isEqualTo("requester");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_node WHERE workflow_id = ?"
                + " AND node_name = 'llmMessage' AND visibility = 'requester'", Integer.class, workflow)).isEqualTo(3);
    }

    @Test
    void entriesAlreadyWrittenStayAsTheyWereWhenASecondPersonJoinsLater() {
        DbSessionStore store = instance("a");
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        String early = workflow(store, session, ADA, "before Bob");

        store.addPerson(session, BOB, "Bob");

        assertThat(store.entries(session, BOB, null, 50)).extracting(s -> s.entry().id())
                .containsAll(store.entries(session, ADA, null, 50).stream().map(s -> s.entry().id()).toList());
        assertThat(visibilityOf(early)).isNull();
    }

    @Test
    void theOtherPersonReadsOnlyWhatIsForTheSessionAndSeesNoGapInTheNumbers() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        store.recordPersonMessage(session, BOB, "before");
        workflow(store, session, ADA, "ada asks");
        store.recordPersonMessage(session, BOB, "after one hidden turn");
        workflow(store, session, ADA, "ada asks again");
        store.recordPersonMessage(session, BOB, "after two");

        List<StoredEntry> seenByBob = store.entries(session, BOB, null, 50);

        // Ada's user messages are for the session (they are what she said); nothing the agent made is
        assertThat(seenByBob).extracting(s -> s.entry().getClass().getSimpleName())
                .doesNotContain("ToolCall", "AgentMessage");
        assertThat(seenByBob).extracting(s -> s.entry() instanceof Entry.UserMessage u ? u.text() : "")
                .contains("before", "after one hidden turn", "after two", "ada asks", "ada asks again");
        Attachment attachment = store.attach(session, BOB, 0, e -> {
        });
        attachment.detach().run();
        List<Long> numbers = attachment.replay().stream().map(e -> e.seq() >> SessionFeed.SUB_BITS).toList();
        assertThat(numbers).as("Bob's numbers are his own count — no hole where Ada's hidden events were")
                .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1, numbers.size()).boxed().toList());
        assertThat(attachment.replay()).extracting(FeedEvent::event)
                .noneMatch(e -> e instanceof OrchestratorEvent.WorkflowStarted || e instanceof OrchestratorEvent.WorkflowCompleted
                        || e instanceof OrchestratorEvent.EntryStarted);
        assertThat(attachment.replay()).extracting(e -> e.event() instanceof OrchestratorEvent.EntryCompleted c
                ? c.entry() : null).filteredOn(i -> i != null)
                .noneMatch(i -> i instanceof Entry.ToolCall || i instanceof Entry.AgentMessage);
        // Ada sees all of it
        assertThat(store.entries(session, ADA, null, 50)).extracting(s -> s.entry().getClass().getSimpleName())
                .contains("ToolCall", "AgentMessage");
    }

    @Test
    void theLiveStreamOfTheOtherPersonCarriesNoEventOfARunningRequesterWorkflowAndNoGapEither() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        store.recordPersonMessage(session, BOB, "first");
        List<FeedEvent> bob = new CopyOnWriteArrayList<>();
        List<FeedEvent> ada = new CopyOnWriteArrayList<>();
        store.attach(session, BOB, 0, bob::add);
        store.attach(session, ADA, 0, ada::add);

        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryStarted(workflow, new Entry.Question("q-" + id(), "which year?", List.of(), true)));
        log.emit(new OrchestratorEvent.MessageDelta(workflow, "msg-x", "tok"));
        log.emit(new OrchestratorEvent.Usage(workflow, 10, 5, 15));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "streamed answer")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        store.recordPersonMessage(session, BOB, "second");

        assertThat(bob).filteredOn(e -> e.event() != null).extracting(e -> e.event().getClass().getSimpleName())
                .containsExactly("EntryCompleted");
        assertThat(bob).filteredOn(e -> e.event() != null).extracting(e -> e.seq() >> SessionFeed.SUB_BITS)
                .as("the one thing Bob gets follows the one before it with no gap").containsExactly(2L);
        assertThat(bob).filteredOn(e -> e.state() != null).extracting(FeedEvent::state)
                .as("a question Ada is asked is not said to be waiting for an answer to Bob").doesNotContain("asking");
        assertThat(ada).filteredOn(e -> e.state() != null).extracting(FeedEvent::state).contains("asking");
        assertThat(ada).filteredOn(e -> e.event() instanceof OrchestratorEvent.Usage).hasSize(1);
        assertThat(bob).filteredOn(e -> e.event() instanceof OrchestratorEvent.Usage).isEmpty();
    }

    @Test
    void theSessionStateOfAnotherPersonsOpenQuestionReadsAsRunning() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryStarted(workflow, new Entry.Question("q-" + id(), "which year?", List.of(), true)));

        assertThat(store.find(session, ADA)).get().extracting(SessionStore.SessionInfo::state)
                .isEqualTo("asking");
        assertThat(store.find(session, BOB)).get().extracting(SessionStore.SessionInfo::state)
                .isEqualTo("running");
        assertThat(store.attach(session, BOB, 0, e -> {
        }).state()).isEqualTo("running");
    }

    @Test
    void theAgentGetsTheOtherPersonsWorkflowNoEntryOfTheRequesterButTheMessagesThatWereForTheSession() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        workflow(store, session, ADA, "ada's question");

        List<LlmMessage> forBob = store.historyFor(session, BOB).orElseThrow();
        List<LlmMessage> forAda = store.historyFor(session, ADA).orElseThrow();

        assertThat(contents(forBob)).containsExactly("ada's question");
        assertThat(contents(forBob)).doesNotContain(SECRET_RESULT, "the answer ada's question");
        assertThat(forBob).allMatch(m -> m.getToolCalls() == null && m.getToolCallId() == null);
        assertThat(contents(forAda)).contains(SECRET_RESULT, "the answer ada's question");
        // restoring the session opens with what the whole session may read, whoever opens it
        assertThat(contents(store.open(session, null, ADAPTER, ADA).messages()))
                .containsExactly("ada's question");
    }

    @Test
    void aToolCallWhoseResultIsForAnotherPersonIsNotGivenWithoutItsResult() {
        DbSessionStore store = instance("a");
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        // the call is written while Ada is alone; Bob joins before its result is written
        log.message(LlmMessage.assistantWithToolCalls(List.of(ToolCall.builder().id("c1").name("lookup")
                .arguments(Map.of()).build())));
        store.addPerson(session, BOB, "Bob");
        log.message(LlmMessage.toolResult("c1", SECRET_RESULT));

        assertThat(store.historyFor(session, BOB).orElseThrow()).isEmpty();
    }

    @Test
    void onlyTheRequesterSharesAndTheOtherPersonGetsTheAgentsMessageButNeitherTheToolCallNorItsResult() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        String workflow = workflow(store, session, ADA, "ada's question");

        assertThat(store.share(session, workflow, BOB).outcome()).as("not Bob's turn").isEqualTo(Shared.Outcome.NOT_FOUND);
        assertThat(store.share(session, "turn-nope", ADA).outcome()).isEqualTo(Shared.Outcome.NOT_FOUND);
        assertThat(store.entries(session, BOB, null, 50)).extracting(s -> s.entry().getClass().getSimpleName())
                .doesNotContain("AgentMessage");

        Shared shared = store.share(session, workflow, ADA);

        assertThat(shared).isEqualTo(new Shared(Shared.Outcome.SHARED, 1));
        List<StoredEntry> now = store.entries(session, BOB, null, 50);
        assertThat(now).extracting(s -> s.entry().getClass().getSimpleName()).contains("AgentMessage")
                .doesNotContain("ToolCall");
        assertThat(contents(store.historyFor(session, BOB).orElseThrow()))
                .containsExactly("ada's question", "the answer ada's question");
        assertThat(store.historyFor(session, BOB).orElseThrow()).noneMatch(m -> SECRET_RESULT.equals(m.getContent()));
        assertThat(jdbc.queryForObject("SELECT visibility FROM quring_node WHERE workflow_id = ?"
                + " AND node_name = 'toolCall'", String.class, workflow)).isEqualTo("requester");
    }

    @Test
    void sharingAgainDoesNothingAndAShareCannotBeTakenBack() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        String workflow = workflow(store, session, ADA, "ada's question");
        store.share(session, workflow, ADA);
        Long before = jdbc.queryForObject("SELECT MAX(event_no) FROM quring_event WHERE workflow_id = ?"
                + " AND event_type = 'message.shared'", Long.class, workflow);

        Shared again = store.share(session, workflow, ADA);

        assertThat(again).isEqualTo(new Shared(Shared.Outcome.NOTHING, 0));
        assertThat(jdbc.queryForObject("SELECT MAX(event_no) FROM quring_event WHERE workflow_id = ?"
                + " AND event_type = 'message.shared'", Long.class, workflow)).isEqualTo(before);
        assertThat(store.share(session, workflow, ADA)).as("one direction: no call undoes it").isEqualTo(again);
    }

    @Test
    void aWorkflowStillRunningIsNotShared() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "partial")));

        assertThat(store.share(session, workflow, ADA).outcome()).isEqualTo(Shared.Outcome.RUNNING);
    }

    @Test
    void aSharedEntryReachesTheOtherPersonsStreamAsOneMoreEventEvenAfterTheyReconnectWithAnOlderNumber() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        store.recordPersonMessage(session, BOB, "one");
        String workflow = workflow(store, session, ADA, "ada's question");
        store.recordPersonMessage(session, BOB, "two");
        List<FeedEvent> live = new CopyOnWriteArrayList<>();
        Attachment first = store.attach(session, BOB, 0, live::add);
        long lastSeen = first.replay().get(first.replay().size() - 1).seq();

        store.share(session, workflow, ADA);

        assertThat(live).filteredOn(e -> e.event() instanceof OrchestratorEvent.EntryCompleted c
                && c.entry() instanceof Entry.AgentMessage).hasSize(1)
                .allSatisfy(e -> assertThat(e.seq()).isGreaterThan(lastSeen));
        assertThat(live).filteredOn(e -> e.state() != null).as("session.updated is sent too").isNotEmpty();
        first.detach().run();

        Attachment again = store.attach(session, BOB, lastSeen, e -> {
        });
        again.detach().run();
        assertThat(again.replay()).extracting(e -> ((OrchestratorEvent.EntryCompleted) e.event()).entry())
                .hasSize(1).first().isInstanceOf(Entry.AgentMessage.class);
        assertThat(again.replay().get(0).seq() >> SessionFeed.SUB_BITS)
                .isEqualTo((lastSeen >> SessionFeed.SUB_BITS) + 1);
        // Ada, who had it all along, is not told it twice as news she missed
        Attachment adaAgain = store.attach(session, ADA, 0, e -> {
        });
        adaAgain.detach().run();
        assertThat(adaAgain.replay()).extracting(e -> e.seq() >> SessionFeed.SUB_BITS).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void whatOneInstanceSharesAnotherInstanceReadsAtOnceThroughTheDatabase() {
        DbSessionStore writing = instance("writer");
        DbSessionStore serving = instance("server");
        String session = twoPeople(writing);
        String workflow = workflow(writing, session, ADA, "ada's question");

        assertThat(serving.entries(session, BOB, null, 50)).extracting(s -> s.entry().getClass().getSimpleName())
                .doesNotContain("AgentMessage", "ToolCall");
        assertThat(contents(serving.historyFor(session, BOB).orElseThrow())).containsExactly("ada's question");

        writing.share(session, workflow, ADA);

        assertThat(serving.entries(session, BOB, null, 50)).extracting(s -> s.entry().getClass().getSimpleName())
                .contains("AgentMessage").doesNotContain("ToolCall");
        Attachment attachment = serving.attach(session, BOB, 0, e -> {
        });
        attachment.detach().run();
        assertThat(attachment.replay()).extracting(e -> e.seq() >> SessionFeed.SUB_BITS)
                .isSorted().doesNotHaveDuplicates();
        // a workflow this instance runs next numbers after the share the other wrote — no two events share a number
        String next = workflow(serving, session, BOB, "bob's question");
        List<Long> all = new ArrayList<>(jdbc.queryForList("SELECT event_no FROM quring_event WHERE"
                + " workflow_id = ? AND event_type = 'message.shared'", Long.class, workflow));
        all.addAll(jdbc.queryForList("SELECT event_no FROM quring_event WHERE workflow_id = ?"
                + " AND event_type = 'workflow.started'", Long.class, next));
        assertThat(all).doesNotHaveDuplicates();
    }

    private String visibilityOf(String workflow) {
        return jdbc.queryForObject("SELECT visibility FROM quring_workflow WHERE workflow_id = ?", String.class,
                workflow);
    }

    // 그 Workflow 의 말마다 role(user · agent).
    private Map<String, String> texts(String workflow) {
        Map<String, String> roles = new java.util.HashMap<>();
        jdbc.query("SELECT field_name, content FROM quring_text_store WHERE entity_type = 'workflow'"
                + " AND entity_id = ? AND seq = 0", rs -> {
                    roles.put(rs.getString(1), rs.getString(2).contains("\"role\":\"user\"") ? "user" : "agent");
                }, workflow);
        return roles;
    }

    @Test
    void anEntryWithAVisibilityOrANodeKindOfANewerVersionIsNotShownToTheOthersAndBreaksNoRead() {
        DbSessionStore store = instance("a");
        String session = twoPeople(store);
        String workflow = workflow(store, session, ADA, "ada asks");
        for (String table : List.of("quring_event", "quring_node", "quring_workflow")) {
            jdbc.update("UPDATE " + table + " SET visibility = 'later' WHERE visibility = 'requester' AND workflow_id = ?", workflow);
        }

        assertThat(store.entries(session, BOB, null, 50)).extracting(s -> s.entry().getClass().getSimpleName())
                .doesNotContain("ToolCall", "AgentMessage");
        assertThat(store.entries(session, ADA, null, 50)).extracting(s -> s.entry().getClass().getSimpleName())
                .contains("ToolCall", "AgentMessage");

        jdbc.update("UPDATE quring_node SET node_name = 'later' WHERE node_name = 'toolCall' AND workflow_id = ?", workflow);
        assertThat(store.entries(session, ADA, null, 50)).extracting(s -> s.entry().getClass().getSimpleName())
                .contains("AgentMessage").doesNotContain("ToolCall", "Confirmation");
    }
}
