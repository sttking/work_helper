package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.coordination.AgentInstance;

/**
 * incident — 2026-12-25: a process that stood still past the stale limit woke, its write collided with what the other instance had
 * written, and it recorded the turn as failed. A turn that reads as failed is not continued, and the woken process no longer finds
 * it among the turns it has to stop.
 *
 * Rule: AGH-I21b
 */
@SpringBootTest
class CutTurnWokenLateTest {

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
    void aFailedWriteOfTheWokenProcessLeavesTheTurnCut_andStillFailsATurnThatIsNot() {
        DbSessionStore store = new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance("a", "boot-a"));
        store.open("cut-late", null, "nativeloop", "person:ada");
        store.beginWorkflow("cut-late", "cut-late-1", "person:ada", e -> { })
                .emit(new OrchestratorEvent.WorkflowStarted("cut-late-1"));
        store.beginWorkflow("cut-late", "cut-late-2", "person:ada", e -> { })
                .emit(new OrchestratorEvent.WorkflowStarted("cut-late-2"));
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'interrupted', interrupted_reason = 'owner_lost' "
                + "WHERE workflow_id = 'cut-late-1'");

        store.markWorkflow("cut-late-1", "error");
        store.markWorkflow("cut-late-2", "error");

        assertThat(store.cutOff("cut-late-1")).isTrue();
        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = 'cut-late-2'",
                String.class)).isEqualTo("error");
    }

    /** A real docker, one instance paused past the stale limit: it woke, stopped the turn and wrote its end over the cut. */
    @Test
    void theEndTheWokenProcessWritesLeavesTheTurnCut_unlessItCameToItsEndBeforeAnyoneWentOn() {
        DbSessionStore store = new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance("a", "boot-a"));
        for (String turn : List.of("stopped", "failed", "whole", "whole-continued", "running")) {
            store.open("woke-" + turn, null, "nativeloop", "person:ada");
            store.beginWorkflow("woke-" + turn, turn, "person:ada", e -> { })
                    .emit(new OrchestratorEvent.WorkflowStarted(turn));
        }
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'interrupted', interrupted_reason = 'owner_lost' "
                + "WHERE workflow_id IN ('stopped', 'failed', 'whole', 'whole-continued')");
        store.beginWorkflow("woke-whole-continued", "next", "person:ada", e -> { })
                .emit(new OrchestratorEvent.WorkflowStarted("next"));
        jdbc.update("UPDATE quring_workflow SET started_by = 'restart' WHERE workflow_id = 'next'");

        store.finishWorkflow("stopped", "interrupted", 101);
        store.finishWorkflow("failed", "failed", 102);
        store.finishWorkflow("whole", "completed", 103);
        store.finishWorkflow("whole-continued", "completed", 104);
        store.finishWorkflow("running", "interrupted", 105);

        assertThat(standing("stopped")).isEqualTo("interrupted owner_lost");
        assertThat(standing("failed")).isEqualTo("interrupted owner_lost");
        assertThat(standing("whole")).isEqualTo("completed null");
        assertThat(standing("whole-continued")).isEqualTo("interrupted owner_lost");
        assertThat(standing("running")).as("a turn a person stopped").isEqualTo("interrupted null");
    }

    private String standing(String workflowId) {
        return jdbc.queryForObject("SELECT workflow_status, interrupted_reason FROM quring_workflow WHERE workflow_id = ?",
                (row, n) -> row.getString(1) + " " + row.getString(2), workflowId);
    }
}
