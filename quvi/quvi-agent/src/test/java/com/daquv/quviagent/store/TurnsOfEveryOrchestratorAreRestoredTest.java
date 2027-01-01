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

/**
 * invariant — the conversation a model is given holds every turn in the order it happened, whichever orchestrator ran it: one
 * that kept its own record is read back from what the conversation shows, its tool calls as text and not as calls of this model,
 * and a turn taken back is not in it.
 *
 * Rule: AGH-I39
 */
@SpringBootTest
class TurnsOfEveryOrchestratorAreRestoredTest {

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

    /** @param keepsMessages the self-run loop writes what its model was given; Claude Code and Codex write only what is shown */
    private static void turn(DbSessionStore store, String session, String question, boolean keepsMessages) {
        String workflow = "turn-" + UUID.randomUUID().toString().substring(0, 8);
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        if (keepsMessages) {
            log.message(LlmMessage.user(question));
        }
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-" + question, question, false)));
        if (!keepsMessages) {
            log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall("t-" + question, "Read",
                    Map.of("path", "notes.md"), "completed", "heron", null, null, null, null)));
        }
        if (keepsMessages) {
            log.message(LlmMessage.assistant("answer to " + question));
        }
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a-" + question,
                "answer to " + question)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
    }

    private static List<String> said(List<LlmMessage> conversation) {
        return conversation.stream().map(LlmMessage::getContent).filter(c -> !c.startsWith(EntryMessages.WORK_HEAD)).toList();
    }

    @Test
    void theyComeBackInOrderAndTheToolWorkIsText() {
        DbSessionStore store = store();
        String session = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        store.open(session, null, "nativeloop", ADA);
        turn(store, session, "q1", false);
        turn(store, session, "q2", true);
        turn(store, session, "q3", false);
        turn(store, session, "q4", false);
        turn(store, session, "q5", true);
        turn(store, session, "q6", false);

        List<LlmMessage> history = store.conversationOf(session, ADA);

        assertThat(said(history)).containsExactly("q1", "answer to q1", "q2", "answer to q2", "q3", "answer to q3", "q4",
                "answer to q4", "q5", "answer to q5", "q6", "answer to q6");
        assertThat(history).filteredOn(m -> m.getContent().startsWith(EntryMessages.WORK_HEAD)).hasSize(4)
                .allSatisfy(m -> assertThat(m.getContent()).contains("Read", "notes.md", "heron"));
        assertThat(history).noneMatch(m -> "tool".equals(m.getRole()) || m.getToolCalls() != null && !m.getToolCalls().isEmpty());
    }

    @Test
    void aTurnTakenBackIsNotCarried() {
        DbSessionStore store = store();
        String session = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        store.open(session, null, "nativeloop", ADA);
        turn(store, session, "q1", false);
        turn(store, session, "q2", false);
        store.retract(session, ADA, "u-q2");

        assertThat(said(store.conversationOf(session, ADA))).containsExactly("q1", "answer to q1");
    }
}
