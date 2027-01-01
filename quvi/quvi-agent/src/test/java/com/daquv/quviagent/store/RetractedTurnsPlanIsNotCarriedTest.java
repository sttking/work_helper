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
import com.daquv.quviagent.runtime.tool.UpdatePlanTool;

/**
 * invariant — a plan an edited-away workflow wrote with UpdatePlan is not carried into the next workflow; a plan written by a
 * workflow before the cut still is. The next workflow reads its plan from the same rebuilt history the model gets.
 *
 * Rule: CV-I11
 */
@SpringBootTest
class RetractedTurnsPlanIsNotCarriedTest {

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

    /** A finished workflow whose agent wrote a one-step plan before answering. */
    private static void turnWithPlan(DbSessionStore store, String session, String question, String step) {
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(LlmMessage.user(question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-" + question, question, false)));
        String callId = "plan-" + question;
        log.message(LlmMessage.assistantWithToolCalls(List.of(ToolCall.builder().id(callId).name(UpdatePlanTool.NAME)
                .arguments(Map.of("todos", List.of(Map.of("content", step, "status", "in_progress")))).build())));
        log.message(LlmMessage.toolResult(callId, "{\"success\":true,\"data\":{\"steps\":1}}"));
        log.message(LlmMessage.assistant("answer to " + question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a-" + question, "answer")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
    }

    private static List<String> steps(List<Entry.Todo> plan) {
        return plan == null ? null : plan.stream().map(Entry.Todo::content).toList();
    }

    @Test
    void aPlanWrittenByARetractedTurnIsNotCarriedIntoTheNextTurn() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", ADA);
        turnWithPlan(store, session, "q1", "read monthly sales");
        turnWithPlan(store, session, "q2", "fill the form");

        store.retract(session, ADA, "u-q2");

        assertThat(steps(UpdatePlanTool.lastIn(store.historyFor(session, ADA).orElseThrow())))
                .containsExactly("read monthly sales");
    }

    @Test
    void withEveryPlanningTurnRetractedNoPlanIsCarried() {
        DbSessionStore store = store();
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", ADA);
        turnWithPlan(store, session, "q1", "read monthly sales");

        store.retract(session, ADA, "u-q1");

        assertThat(UpdatePlanTool.lastIn(store.historyFor(session, ADA).orElseThrow())).isNull();
    }
}
