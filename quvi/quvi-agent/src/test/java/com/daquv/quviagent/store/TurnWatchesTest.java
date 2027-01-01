package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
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

/**
 * Purpose: invariant — every watch hung on the session store hears a turn's moments in the order it was hung, and a
 * watch that throws stops neither the watches after it nor the turn, which still ends as it ended.
 */
@SpringBootTest
class TurnWatchesTest {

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

    @Test
    void everyWatchHearsTheTurnInOrderAndOneThatThrowsStopsNothing() {
        DbSessionStore store = new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance("a", "boot-a"));
        List<String> heard = new CopyOnWriteArrayList<>();
        store.watchTurns(new TurnWatch() {
            @Override
            public void ended(String sessionId, String workflowId, String person, String status) {
                heard.add("first " + status);
            }
        });
        store.watchTurns(new TurnWatch() {
            @Override
            public void waiting(String sessionId, String workflowId, String person, String entryKind, String entryId) {
                throw new IllegalStateException("down");
            }

            @Override
            public void ended(String sessionId, String workflowId, String person, String status) {
                throw new IllegalStateException("down");
            }
        });
        store.watchTurns(new TurnWatch() {
            @Override
            public void waiting(String sessionId, String workflowId, String person, String entryKind, String entryId) {
                heard.add("third waiting " + entryKind);
            }

            @Override
            public void ended(String sessionId, String workflowId, String person, String status) {
                heard.add("third " + status);
            }
        });
        String session = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        String workflow = "turn-" + UUID.randomUUID().toString().substring(0, 8);
        store.open(session, null, "nativeloop", "ada");
        List<OrchestratorEvent> seen = new CopyOnWriteArrayList<>();

        WorkflowLog log = store.beginWorkflow(session, workflow, "ada", seen::add);
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        Entry.Question question = new Entry.Question("q-1", "Which month?", List.of(), true);
        log.emit(new OrchestratorEvent.EntryStarted(workflow, question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, question.answered("March")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        assertThat(heard).containsExactly("third waiting question", "first completed", "third completed");
        assertThat(seen).last().isInstanceOf(OrchestratorEvent.WorkflowCompleted.class);
        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?",
                String.class, workflow)).isEqualTo("completed");
    }
}
