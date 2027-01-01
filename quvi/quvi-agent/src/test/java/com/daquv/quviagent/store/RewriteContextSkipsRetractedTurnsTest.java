package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.store.SessionStore.RecordedTurn;
import com.daquv.quviagent.store.SessionStore.TurnsUpTo;

/**
 * invariant — the context an utterance rewrite reads is the turns before the rewritten one, as the person saw them: a turn
 * taken back whole is not in it, a turn taken back from a joined message is its question alone, and nothing after the
 * rewritten turn is in it. Only the person who started a turn reads it as the turn to rewrite.
 *
 * Rule: CV-I11
 */
@SpringBootTest
class RewriteContextSkipsRetractedTurnsTest {

    private static final String ADA = "person:ada";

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

    private DbSessionStore store() {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance("a", "boot-a"));
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /** A finished turn whose agent ran one ExecuteSql after saying why, then answered. */
    private static String turn(DbSessionStore store, String session, String question, String sql) {
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(LlmMessage.user(question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-" + question, question, false)));
        String callId = "sql-" + question;
        Map<String, Object> args = Map.of("sql", sql);
        log.message(LlmMessage.assistantWithToolCalls(
                List.of(ToolCall.builder().id(callId).name("ExecuteSql").arguments(args).build()), "why " + question));
        String result = "{\"columns\":[\"n\"],\"rows\":[[1]]}";
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall(callId, "ExecuteSql", args,
                "completed", result, null, null, null, null)));
        log.message(LlmMessage.toolResult(callId, result));
        log.message(LlmMessage.assistant("answer to " + question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a-" + question,
                "answer to " + question)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        return workflow;
    }

    @Test
    void theTurnsBeforeAreReadAsTheyWereSeenAndNothingAfter() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", ADA);
        turn(store, session, "q1", "SELECT 1");
        String rewritten = turn(store, session, "q2", "SELECT 2");
        turn(store, session, "q3", "SELECT 3");

        TurnsUpTo read = store.turnsUpTo(session, rewritten, ADA).orElseThrow();

        assertThat(read.prior()).extracting(RecordedTurn::question).containsExactly("q1");
        assertThat(read.prior().get(0).answer()).isEqualTo("answer to q1");
        assertThat(read.prior().get(0).toolCalls()).extracting(Entry.ToolCall::result)
                .containsExactly("{\"columns\":[\"n\"],\"rows\":[[1]]}");
        assertThat(read.subject().question()).isEqualTo("q2");
        assertThat(read.subject().toolCalls()).extracting(Entry.ToolCall::id).containsExactly("sql-q2");
        assertThat(read.subject().modelMessages()).extracting(LlmMessage::getContent).contains("why q2");
    }

    @Test
    void aTurnTakenBackWholeIsNotInTheContext() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", ADA);
        turn(store, session, "q1", "SELECT 1");
        turn(store, session, "q2", "SELECT 2");
        store.retract(session, ADA, "u-q2");
        String rewritten = turn(store, session, "q2 edited", "SELECT 22");

        TurnsUpTo read = store.turnsUpTo(session, rewritten, ADA).orElseThrow();

        assertThat(read.prior()).extracting(RecordedTurn::question).containsExactly("q1");
    }

    @Test
    void aTurnTakenBackFromAJoinedMessageIsItsQuestionAlone() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", ADA);
        String first = turn(store, session, "q1", "SELECT 1");
        store.beginWorkflow(session, first, ADA, e -> {
        }).emit(new OrchestratorEvent.EntryCompleted(first, new Entry.UserMessage("j-q1", "also by region", true)));
        store.retract(session, ADA, "j-q1");
        String rewritten = turn(store, session, "q2", "SELECT 2");

        RecordedTurn prior = store.turnsUpTo(session, rewritten, ADA).orElseThrow().prior().get(0);

        assertThat(prior.question()).isEqualTo("q1");
        assertThat(prior.answer()).isNull();
        assertThat(prior.toolCalls()).isEmpty();
    }

    @Test
    void someoneWhoDidNotStartTheTurnReadsNothing() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", ADA);
        String rewritten = turn(store, session, "q1", "SELECT 1");

        assertThat(store.turnsUpTo(session, rewritten, "person:bob")).isEmpty();
    }
}
