package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import com.daquv.quviagent.store.FinishedTurns.Turn;

/**
 * boundary — Prospector 가 훑는 끝난 턴과 그 한 턴의 기록을 agent 의 DB 에서 읽는다. 훑는 것은 그 Universe 의 지워지지 않은 대화에서
 * 일으킨 사람이 있는, 물러나지 않은 맨 위 에이전트 턴 가운데 그 자리 뒤에 끝난 것뿐이다. 한 턴의 기록은 질문한 사람에게 보이는 말·Node
 * 를 그 턴의 것만, 일어난 순서대로 준다.
 */
@SpringBootTest
class FinishedTurnsTest {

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
    @Autowired
    private JdbcTemplate jdbc;

    private DbSessionStore store() {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance("a", "boot-a"));
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String turn(DbSessionStore store, String session, String person, String question, boolean finish) {
        String workflow = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, workflow, person, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.message(LlmMessage.user(question));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-" + workflow, question, false)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall("call-" + workflow, "lookup",
                Map.of("q", question), "completed", "rows", null, null, null, null)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a-" + workflow, "answer")));
        if (finish) {
            log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        }
        return workflow;
    }

    private String conversation(DbSessionStore store, long universe) {
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", ADA);
        store.stampUniverse(session, universe);
        return session;
    }

    @Test
    void onlyFinishedTopLevelTurnsOfLiveConversationsInThatUniverseAfterTheCursorAreScanned() {
        DbSessionStore store = store();
        FinishedTurns finished = new FinishedTurns(sessions, workflows);
        long universe = 9_000L + (long) (Math.random() * 1_000_000);
        LocalDateTime before = LocalDateTime.now(Clock.systemUTC()).minusMinutes(1);
        String session = conversation(store, universe);
        String done = turn(store, session, ADA, "q1", true);
        String running = turn(store, session, ADA, "q2", false);
        String child = turn(store, session, ADA, "q3", true);
        jdbc.update("UPDATE quring_workflow SET parent_workflow_id = ? WHERE workflow_id = ?", done, child);
        String retracted = turn(store, session, ADA, "q4", true);
        jdbc.update("UPDATE quring_workflow SET retracted_at = ? WHERE workflow_id = ?", before, retracted);
        String deleted = conversation(store, universe);
        turn(store, deleted, ADA, "q5", true);
        jdbc.update("UPDATE quring_session SET deleted_at = ? WHERE session_id = ?", before, deleted);
        turn(store, conversation(store, universe + 1), ADA, "elsewhere", true);

        assertThat(finished.endedAfter(universe, before)).extracting(Turn::workflowId).containsExactly(done);
        assertThat(finished.endedAfter(universe, null)).extracting(Turn::workflowId).containsExactly(done);
        assertThat(finished.endedAfter(universe, LocalDateTime.now(Clock.systemUTC()).plusMinutes(1))).isEmpty();
        Turn t = finished.endedAfter(universe, before).get(0);
        assertThat(t.sessionId()).isEqualTo(session);
        assertThat(t.userId()).isEqualTo(ADA);
        assertThat(finished.universes()).contains(universe, universe + 1);
        assertThat(running).isNotNull();
    }

    /** Starter Question 수확은 창 안에 끝난 턴을 어떻게 끝났든, 물러났든 읽는다 — 빠진 사유를 세려면 모두 봐야 한다. */
    @Test
    void theHarvestReadsEveryEndedTopLevelTurnOfTheUniverse_withHowItEndedAndItsRating() {
        DbSessionStore store = store();
        FinishedTurns finished = new FinishedTurns(sessions, workflows);
        long universe = 9_000L + (long) (Math.random() * 1_000_000);
        LocalDateTime before = LocalDateTime.now(Clock.systemUTC()).minusMinutes(1);
        String session = conversation(store, universe);
        String done = turn(store, session, ADA, "q1", true);
        store.recordStarterRating(done, "{\"score\":4}");
        String running = turn(store, session, ADA, "q2", false);
        String stopped = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, stopped, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(stopped));
        log.emit(new OrchestratorEvent.WorkflowCompleted(stopped, WorkflowStatus.INTERRUPTED, null));
        String retracted = turn(store, session, ADA, "q4", true);
        jdbc.update("UPDATE quring_workflow SET retracted_at = ? WHERE workflow_id = ?", before, retracted);
        String deleted = conversation(store, universe);
        turn(store, deleted, ADA, "q5", true);
        jdbc.update("UPDATE quring_session SET deleted_at = ? WHERE session_id = ?", before, deleted);
        turn(store, conversation(store, universe + 1), ADA, "elsewhere", true);

        assertThat(finished.endedSince(universe, before)).extracting(FinishedTurns.Ended::workflowId)
                .containsExactlyInAnyOrder(done, stopped, retracted).doesNotContain(running);
        assertThat(finished.endedSince(universe, before)).filteredOn(t -> t.workflowId().equals(done)).singleElement()
                .satisfies(t -> {
                    assertThat(t.status()).isEqualTo("completed");
                    assertThat(t.retracted()).isFalse();
                    assertThat(t.starterRating()).isEqualTo("{\"score\":4}");
                    assertThat(t.userId()).isEqualTo(ADA);
                    assertThat(t.startedAt()).isAfter(before);
                });
        assertThat(finished.endedSince(universe, before)).filteredOn(t -> t.workflowId().equals(stopped))
                .singleElement().satisfies(t -> assertThat(t.status()).isEqualTo("interrupted"));
        assertThat(finished.endedSince(universe, before)).filteredOn(t -> t.workflowId().equals(retracted))
                .singleElement().satisfies(t -> assertThat(t.retracted()).isTrue());
        assertThat(finished.endedSince(universe, LocalDateTime.now(Clock.systemUTC()).plusMinutes(1))).isEmpty();
    }

    @Test
    void oneTurnsRecordIsWhatItsAskerSeesOfThatTurnOnly() {
        DbSessionStore store = store();
        String session = conversation(store, 77L);
        turn(store, session, ADA, "earlier", true);
        String second = turn(store, session, ADA, "this one", true);

        assertThat(store.turnEntries(session, second, ADA)).extracting(e -> e.entry().id())
                .containsExactly("u-" + second, "call-" + second, "a-" + second);
        assertThat(store.turnEntries(session, second, "person:stranger")).isEmpty();
    }

    /** 목록이 몇 초마다 읽는 줄 — 끝난 호출의 결과가 아무리 많아도 계획과 도는 호출만 온다. */
    @Test
    void whatARunningTurnDoesNowIsItsPlanAndTheCallsStillRunning_notTheResultsBehindIt() {
        DbSessionStore store = store();
        String session = conversation(store, 78L);
        String running = turn(store, session, ADA, "long work", false);
        String now = "turn-" + id();
        WorkflowLog log = store.beginWorkflow(session, now, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(now));
        log.emit(new OrchestratorEvent.EntryCompleted(now, new Entry.Plan("plan", List.of(
                new Entry.Todo("Reading", "in_progress")))));
        for (int i = 0; i < 20; i++) {
            log.emit(new OrchestratorEvent.EntryCompleted(now, new Entry.ToolCall("done-" + i, "lookup", Map.of(),
                    "completed", "x".repeat(10_000), null, null, null, null)));
        }
        log.emit(new OrchestratorEvent.EntryStarted(now, new Entry.ToolCall("open", "Bash", Map.of(), "running", null,
                null, null, null, null)));

        assertThat(store.turnNow(session, now, ADA)).extracting(e -> e.entry().id()).containsExactly("plan", "open");
        assertThat(store.turnNow(session, now, "person:stranger")).isEmpty();
        assertThat(store.turnNow(session, running, ADA)).as("nothing runs and no plan").isEmpty();

        log.emit(new OrchestratorEvent.EntryCompleted(now, new Entry.ToolCall("open", "Bash", Map.of(), "completed",
                "rows", null, null, null, null)));
        assertThat(store.turnNow(session, now, ADA)).extracting(e -> e.entry().id()).containsExactly("plan");
    }
}
