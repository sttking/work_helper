package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.store.SessionStore.Retraction;
import com.daquv.quviagent.store.SessionStore.StoredEntry;

/**
 * invariant — editing a question cuts the screen and the next workflow's context at the same place. The conversation lives in two
 * stores — the entries the screen reads and the model messages the next workflow is rebuilt from — and cutting only one leaves
 * the model remembering what left the screen, or the reverse. When the edited message joined a running workflow, that workflow
 * keeps its question in the context and the screen keeps what came before the edited message. Also locked: a cut erases nothing
 * (rows and bodies stay, only a mark is added), an answer is not a place to cut, taking back the same place twice marks nothing
 * new, and nobody takes back another person's words.
 *
 * <p>Every open screen of the conversation is told where it was cut — another participant's, one on another instance and one
 * that was away — or it goes on showing the old question and answer as live.
 *
 * Rule: CV-I5, CV-I6, CV-I11, CV-C5, CNM-I21, CNM-I23
 */
@SpringBootTest
class RetractionCutsBothStoresTest {

    private static final String ADAPTER = "nativeloop";
    private static final String ADA = "person:ada";
    private static final String BOB = "person:bob";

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

    private DbSessionStore store() {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance("a", "boot-a"));
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /** A finished workflow: the person's question, a tool call and the agent's answer — on the screen and in the model's history. */
    private static String turn(DbSessionStore store, String session, String person, String question, String answer) {
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, person, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(LlmMessage.user(question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-" + question, question, false)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall("call-" + question, "lookup",
                Map.of(), "completed", "rows", null, null, null, null)));
        log.message(LlmMessage.assistant(answer));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a-" + question, answer)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        return workflow;
    }

    private static List<String> contents(List<LlmMessage> messages) {
        return messages.stream().map(LlmMessage::getContent).toList();
    }

    private static List<String> shownIds(List<StoredEntry> entries) {
        return entries.stream().map(e -> e.entry().id() + (e.retracted() ? "~" : "")).toList();
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void theScreenAndTheNextContextLoseTheSameTurnsAndNothingIsErased() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        turn(store, session, ADA, "q1", "first answer");
        String second = turn(store, session, ADA, "q2", "second answer");
        String third = turn(store, session, ADA, "q3", "third answer");
        int nodesBefore = count("SELECT COUNT(*) FROM quring_node n JOIN quring_workflow w"
                + " ON n.workflow_id = w.workflow_id WHERE w.session_id = ?", session);
        int textsBefore = count("SELECT COUNT(*) FROM quring_text_store WHERE entity_id IN (?, ?)", second, third);

        Retraction done = store.retract(session, ADA, "u-q2");

        assertThat(done.outcome()).isEqualTo(Retraction.Outcome.RETRACTED);
        assertThat(done.workflows()).isEqualTo(2);
        assertThat(done.messages()).isEqualTo(4);
        assertThat(done.workflowIds()).containsExactly(second, third);
        // the screen: the cut messages come back marked and the cut tool calls do not come back at all
        assertThat(shownIds(store.entries(session, ADA, null, 50)))
                .containsExactly("u-q1", "call-q1", "a-q1", "u-q2~", "a-q2~", "u-q3~", "a-q3~");
        // the next workflow's context, whether a live session reloads it or a new one opens it
        assertThat(contents(store.historyFor(session, ADA).orElseThrow())).containsExactly("q1", "first answer");
        assertThat(contents(store.open(session, null, ADAPTER, ADA).messages()))
                .containsExactly("q1", "first answer");
        // hiding, not erasure
        assertThat(count("SELECT COUNT(*) FROM quring_node n JOIN quring_workflow w"
                + " ON n.workflow_id = w.workflow_id WHERE w.session_id = ?", session)).isEqualTo(nodesBefore);
        assertThat(count("SELECT COUNT(*) FROM quring_text_store WHERE entity_id IN (?, ?)", second, third))
                .isEqualTo(textsBefore);
        assertThat(count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ? AND retracted_at IS NOT NULL",
                session)).isEqualTo(2);
    }

    @Test
    void aWorkflowStartedAfterTheCutIsNotCut() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        turn(store, session, ADA, "q1", "first answer");
        store.retract(session, ADA, "u-q1");

        turn(store, session, ADA, "q1-edited", "edited answer");

        assertThat(shownIds(store.entries(session, ADA, null, 50)))
                .containsExactly("u-q1~", "a-q1~", "u-q1-edited", "call-q1-edited", "a-q1-edited");
        assertThat(contents(store.historyFor(session, ADA).orElseThrow()))
                .containsExactly("q1-edited", "edited answer");
    }

    @Test
    void aTalkWithTheVoiceBelowTheCutStaysAndCanStillBeReadByItself() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        String first = turn(store, session, ADA, "q1", "first answer");
        String talk = UUID.randomUUID().toString();
        store.keepVoiceTalk(session, ADA, talk, List.of(new Entry.VoiceTalk.Line("person", "what changed?", 1_000)));
        String second = turn(store, session, ADA, "q2", "second answer");

        Retraction done = store.retract(session, ADA, "u-q1");

        assertThat(done.workflowIds()).containsExactly(first, second);
        assertThat(shownIds(store.entries(session, ADA, null, 50)))
                .containsExactly("u-q1~", "a-q1~", "voice-" + talk, "u-q2~", "a-q2~");
        assertThat(shownIds(store.turnEntries(session, talk, ADA))).containsExactly("voice-" + talk);
        assertThat(workflows.turnsBefore(session, Integer.MAX_VALUE, PageRequest.of(0, 10)))
                .extracting(QuringWorkflow::getWorkflowId).containsExactly(talk);
    }

    @Test
    void anAnswerIsNotAPlaceToCutAt() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        turn(store, session, ADA, "q1", "first answer");

        assertThat(store.retract(session, ADA, "a-q1").outcome()).isEqualTo(Retraction.Outcome.NOT_PERSON_MESSAGE);
        assertThat(store.retract(session, ADA, "no-such").outcome()).isEqualTo(Retraction.Outcome.NOT_FOUND);
        assertThat(count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ? AND retracted_at IS NOT NULL",
                session)).isZero();
    }

    @Test
    void aMessageThatJoinedAWorkflowKeepsThatWorkflowsQuestion() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        turn(store, session, ADA, "q1", "first answer");
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(LlmMessage.user("q2"));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-q2", "q2", false)));
        // a message joins a running workflow at a tool boundary — after the model's call and its result
        log.message(LlmMessage.assistantWithToolCalls(List.of(ToolCall.builder().id("call-before").name("lookup")
                .arguments(Map.of()).build())));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall("call-before", "lookup", Map.of(),
                "completed", "rows", null, null, null, null)));
        log.message(LlmMessage.toolResult("call-before", "rows"));
        log.message(LlmMessage.user("also this"));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-joined", "also this", true)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall("call-after", "lookup", Map.of(),
                "completed", "rows", null, null, null, null)));
        log.message(LlmMessage.assistant("second answer"));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a-q2", "second answer")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        Retraction done = store.retract(session, ADA, "u-joined");

        assertThat(done.workflowIds()).containsExactly(workflow);
        assertThat(shownIds(store.entries(session, ADA, null, 50)))
                .containsExactly("u-q1", "call-q1", "a-q1", "u-q2", "call-before", "u-joined~", "a-q2~");
        assertThat(contents(store.historyFor(session, ADA).orElseThrow()))
                .containsExactly("q1", "first answer", "q2");
        assertThat(jdbc.queryForObject("SELECT retracted_from FROM quring_workflow WHERE workflow_id = ?",
                String.class, workflow)).isEqualTo("u-joined");
    }

    @Test
    void messagesThatJoinedBeforeTheFirstAnswerLeaveTheContextFromTheEditedOneOn() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        turn(store, session, ADA, "q1", "first answer");
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(LlmMessage.user("q2"));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-q2", "q2", false)));
        // stopped during the first model call: what was sent meanwhile is kept right after the question
        for (String joined : List.of("one more", "and this")) {
            log.message(LlmMessage.user(joined));
            log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-" + joined, joined, true)));
        }
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.INTERRUPTED, null));
        turn(store, session, ADA, "q3", "third answer");

        store.retract(session, ADA, "u-and this");
        turn(store, session, ADA, "q4", "fourth answer");

        assertThat(shownIds(store.entries(session, ADA, null, 50))).containsExactly("u-q1", "call-q1", "a-q1", "u-q2",
                "u-one more", "u-and this~", "u-q3~", "a-q3~", "u-q4", "call-q4", "a-q4");
        assertThat(contents(store.historyFor(session, ADA).orElseThrow()))
                .containsExactly("q1", "first answer", "q2", "one more", "q4", "fourth answer");

        store.retract(session, ADA, "u-one more");

        assertThat(contents(store.historyFor(session, ADA).orElseThrow())).containsExactly("q1", "first answer", "q2");
    }

    @Test
    void aWorkflowThatFailedAtItsFirstCallKeepsItsQuestionWithoutTheMessageTakenBack() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        // a failure left over from before stands ahead of the question
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.Failure("fail-before-" + workflow,
                Entry.Failure.SIDE_SANDBOX, "", "background_ended", null, true)));
        log.message(LlmMessage.user("q1"));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-q1", "q1", false)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.Failure("fail-" + workflow,
                Entry.Failure.SIDE_LLM, "", "timeout", null, false)));
        log.message(LlmMessage.user("also this"));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-joined", "also this", true)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.FAILED, "failed"));

        store.retract(session, ADA, "u-joined");

        assertThat(contents(store.historyFor(session, ADA).orElseThrow())).containsExactly("q1");
    }

    @Test
    void takingBackTheSamePlaceTwiceMarksNothingNewAndKeepsTheFirstTime() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        String first = turn(store, session, ADA, "q1", "first answer");
        store.retract(session, ADA, "u-q1");
        Object at = jdbc.queryForObject("SELECT retracted_at FROM quring_workflow WHERE workflow_id = ?",
                Object.class, first);

        Retraction again = store.retract(session, ADA, "u-q1");

        assertThat(again.outcome()).isEqualTo(Retraction.Outcome.RETRACTED);
        assertThat(again.workflows()).isZero();
        assertThat(jdbc.queryForObject("SELECT retracted_at FROM quring_workflow WHERE workflow_id = ?",
                Object.class, first)).isEqualTo(at);
    }

    private static List<OrchestratorEvent.MessagesRetracted> cuts(List<FeedEvent> seen) {
        return seen.stream().map(FeedEvent::event).filter(OrchestratorEvent.MessagesRetracted.class::isInstance)
                .map(OrchestratorEvent.MessagesRetracted.class::cast).toList();
    }

    @Test
    void everyOpenScreenIsToldWhereTheConversationWasCut() {
        DbSessionStore store = store();
        DbSessionStore elsewhere = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        store.addPerson(session, BOB, "Bob");
        turn(store, session, ADA, "q1", "first answer");
        String second = turn(store, session, ADA, "q2", "second answer");
        String third = turn(store, session, ADA, "q3", "third answer");
        List<FeedEvent> ada = new CopyOnWriteArrayList<>();
        List<FeedEvent> bob = new CopyOnWriteArrayList<>();
        List<FeedEvent> bobElsewhere = new CopyOnWriteArrayList<>();
        store.attach(session, ADA, 0, ada::add);
        List<FeedEvent> before = store.attach(session, BOB, 0, bob::add).replay();
        elsewhere.attach(session, BOB, 0, bobElsewhere::add);
        List<Long> writtenAt = store.entries(session, ADA, null, 50).stream().map(StoredEntry::at).toList();

        store.retract(session, ADA, "u-q2");
        elsewhere.catchUp(session, elsewhere.eventHeads(List.of(session)).get(session));

        OrchestratorEvent.MessagesRetracted cut =
                new OrchestratorEvent.MessagesRetracted(second, "u-q2", List.of(second, third));
        assertThat(cuts(ada)).containsExactly(cut);
        assertThat(cuts(bob)).containsExactly(cut);
        assertThat(cuts(bobElsewhere)).containsExactly(cut);
        // a screen that was away takes it up from where it left off
        assertThat(cuts(store.attach(session, BOB, before.get(before.size() - 1).seq(), e -> {
        }).replay())).containsExactly(cut);
        // the cut is not a new writing of the message it points at
        assertThat(writtenAt).containsAll(store.entries(session, ADA, null, 50).stream().map(StoredEntry::at).toList());

        store.retract(session, ADA, "u-q2");
        assertThat(cuts(ada)).as("the same place again tells nothing new").hasSize(1);
    }

    @Test
    void nobodyTakesBackAnotherPersonsWords() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);
        store.addPerson(session, BOB, "Bob");
        Entry.UserMessage adas = store.recordPersonMessage(session, ADA, "Ada's note");
        Entry.UserMessage bobs = store.recordPersonMessage(session, BOB, "Bob's reply");

        assertThat(store.retract(session, ADA, adas.id()).outcome()).isEqualTo(Retraction.Outcome.OTHERS_WORDS);
        assertThat(store.retract(session, ADA, bobs.id()).outcome()).isEqualTo(Retraction.Outcome.OTHERS_WORDS);
        assertThat(store.retract(session, BOB, bobs.id()).outcome()).isEqualTo(Retraction.Outcome.RETRACTED);
        assertThat(shownIds(store.entries(session, ADA, null, 50))).containsExactly(adas.id(), bobs.id() + "~");
    }
}
