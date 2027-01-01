package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * invariant — an orchestrator that keeps its own session record is opened new the first time, the id it reports is written to
 * the conversation's record once it has answered under it, and every later open of that conversation hands that id back so the orchestrator's context carries on.
 * A conversation whose record is gone starts over with what was said so far, and says so once.
 * Background work a turn left in the session outlives the same person's next message; where the reopening cannot wait for it, the
 * conversation says it was ended. A model chosen meanwhile does not wait for that work.
 *
 * Rule: AGH-C16, AGH-A8, AGH-C8, AGH-I34, AGH-I39, CCH-I42b, CNM-C9
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay"})
class OwnSessionIdTest {

    private static final AtomicInteger TURN = new AtomicInteger();

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters(SessionStore store) {
            return new OrchestratorAdapters(List.of(new ScriptedOrchestrator("claude")), "claude", a -> true);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void ada() {
        ScriptedOrchestrator.reset();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
    }

    private String storedId(String id) {
        return jdbc.queryForObject("SELECT orchestrator_session_id FROM quring_session WHERE session_id = ?", String.class, id);
    }

    @Test
    void theIdTheOrchestratorReportsIsStoredOnceItAnsweredAndHandedBackWhenTheConversationOpensAgain() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        assertThat(ScriptedOrchestrator.OPENED).hasSize(1);
        assertThat(ScriptedOrchestrator.OPENED.get(0).orchestratorSessionId()).as("a new conversation opens a new record").isEmpty();
        assertThat(storedId(id)).as("nothing is recorded under the id yet").startsWith(SessionStore.PENDING_PREFIX);

        sessions.say(id, "ada", "hello", null);
        assertThat(storedId(id)).isEqualTo("thread-" + id);

        sessions.chooseModel(id, "ada", null, "low");
        sessions.say(id, "ada", "go on", null);

        assertThat(ScriptedOrchestrator.OPENED).hasSize(2);
        assertThat(ScriptedOrchestrator.OPENED.get(1).orchestratorSessionId()).contains("thread-" + id);
        assertThat(ScriptedOrchestrator.SAID).last().isEqualTo("go on");
    }

    @Test
    void aConversationWhoseFirstTurnWasNeverAnsweredOpensNewAndIsGivenThoseWords() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        ScriptedOrchestrator.silent = true;
        sessions.say(id, "ada", "hello", null);
        assertThat(storedId(id)).startsWith(SessionStore.PENDING_PREFIX);

        ScriptedOrchestrator.silent = false;
        sessions.chooseModel(id, "ada", null, "low");
        sessions.say(id, "ada", "go on", null);

        assertThat(ScriptedOrchestrator.OPENED.get(1).orchestratorSessionId()).isEmpty();
        assertThat(ScriptedOrchestrator.SAID).last().asString().contains("[person]\nhello").endsWith("\n\ngo on");
        assertThat(storedId(id)).isEqualTo("thread-" + id);
    }

    // 2026-12-29: a stored id with no record behind it failed every turn of its conversation.
    @Test
    void aConversationWhoseRecordIsGoneIsGivenTheConversationSoFarAtTheNextMessage() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        sessions.say(id, "ada", "the code word is heron", null);

        ScriptedOrchestrator.recordMissing = true;
        sessions.chooseModel(id, "ada", null, "low");
        sessions.say(id, "ada", "what is it?", null);

        assertThat(ScriptedOrchestrator.OPENED.get(1).orchestratorSessionId()).contains("thread-" + id);
        assertThat(ScriptedOrchestrator.SAID).last().asString()
                .contains("the code word is heron", "an answer").endsWith("\n\nwhat is it?");
        assertThat(failuresIn(id)).as("the person is told").containsExactly("started_over");

        sessions.say(id, "ada", "thanks", null);
        assertThat(ScriptedOrchestrator.SAID).as("given once").last().isEqualTo("thanks");
        assertThat(failuresIn(id)).as("told once").containsExactly("started_over");
    }

    // 2026-12-28 (#12814): the ended session stayed open here and every later message failed on it.
    @Test
    void aConversationWhoseProcessEndedOpensAgainOnItsRecordAtTheNextMessage() {
        List<ScriptedOrchestrator.Session> opened = new CopyOnWriteArrayList<>();
        ScriptedOrchestrator.afterOpen = opened::add;
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        sessions.say(id, "ada", "hello", null);
        assertThat(opened).hasSize(1);

        opened.get(0).gone = true;
        sessions.say(id, "ada", "go on", null);

        assertThat(opened).hasSize(2);
        assertThat(opened.get(0).closed).as("what the ended session held is released").isTrue();
        assertThat(ScriptedOrchestrator.OPENED.get(1).orchestratorSessionId()).contains("thread-" + id);
        assertThat(ScriptedOrchestrator.SAID).hasSize(2).last().asString().contains("go on");
    }

    @Test
    void aConversationWhoseAccountWasMovedIsClosedBeforeItsNextTurnAndOpenedAgainOnTheNewOne() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        sessions.say(id, "ada", "hello", null);
        assertThat(ScriptedOrchestrator.OPENED).hasSize(1);

        jdbc.update("UPDATE quring_session SET credential_account = ? WHERE session_id = ?", "moved-to", id);
        sessions.say(id, "ada", "go on", null);

        assertThat(ScriptedOrchestrator.OPENED).as("a pool move by another instance or the screen takes effect at the next turn").hasSize(2);
        assertThat(ScriptedOrchestrator.OPENED.get(1).orchestratorSessionId()).contains("thread-" + id);
    }

    private final List<ScriptedOrchestrator.Session> opened = new CopyOnWriteArrayList<>();

    /** A conversation whose first turn left work running in the background. */
    private String withBackgroundWork() {
        ScriptedOrchestrator.afterOpen = opened::add;
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        sessions.say(id, "ada", "start two builds in the background", null);
        opened.get(0).background = true;
        return id;
    }

    private void reportsByItself(ScriptedOrchestrator.Session session, String workflow) {
        session.events.submit(new OrchestratorEvent.WorkflowStarted(workflow));
        session.events.submit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_workflow WHERE workflow_id = ?", Integer.class, workflow))
                .isEqualTo(1);
    }

    private List<String> failuresIn(String id) {
        return store.entries(id, "ada", null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.Failure.class::isInstance).map(e -> ((Entry.Failure) e).reason()).toList();
    }

    @Test
    void theNextMessageAfterOneWorkReportedByItselfLeavesTheOtherRunning() {
        String id = withBackgroundWork();
        reportsByItself(opened.get(0), "wf-report-" + TURN.incrementAndGet());

        sessions.say(id, "ada", "go on", null);

        assertThat(opened).singleElement().satisfies(s -> assertThat(s.closed).isFalse());
        assertThat(failuresIn(id)).isEmpty();
    }

    @Test
    void aNewChoiceWaitsForTheBackgroundWorkAndIsTakenByTheTurnAfterIt() {
        String id = withBackgroundWork();

        sessions.chooseModel(id, "ada", null, "low");
        sessions.say(id, "ada", "go on", null);
        assertThat(opened).singleElement().satisfies(s -> assertThat(s.closed).isFalse());

        opened.get(0).background = false;
        sessions.say(id, "ada", "and now", null);
        assertThat(opened).hasSize(2);
        assertThat(ScriptedOrchestrator.OPENED.get(1).setup().effort()).isEqualTo("low");
        assertThat(failuresIn(id)).isEmpty();
    }

    @Test
    void aNewModelGoesOnTheLiveSessionWhileItsBackgroundWorkRunsAndSoDoesTheOldOneChosenBack() {
        String id = withBackgroundWork();

        store.choose(id, new SessionStore.Chosen("model-b", null));
        sessions.say(id, "ada", "go on", null);
        assertThat(opened).singleElement().satisfies(s -> {
            assertThat(s.closed).isFalse();
            assertThat(s.model).isEqualTo("model-b");
        });

        store.choose(id, SessionStore.Chosen.NONE);
        opened.get(0).background = false;
        sessions.say(id, "ada", "and now", null);
        assertThat(opened).singleElement().satisfies(s -> assertThat(s.model).isNull());
        assertThat(failuresIn(id)).isEmpty();
    }

    @Test
    void aReopeningThatCannotWaitSaysOnceThatTheWorkWasEnded() {
        String id = withBackgroundWork();

        jdbc.update("UPDATE quring_session SET credential_account = ? WHERE session_id = ?", "moved-to", id);
        sessions.say(id, "ada", "go on", null);
        sessions.say(id, "ada", "and now", null);

        assertThat(opened).hasSize(2);
        assertThat(failuresIn(id)).containsExactly("background_ended_by_reopening");
    }

    @Test
    void aTurnAnotherInstanceRanReopensTheSessionEvenWhenItsOwnReportCameAfter() {
        String id = withBackgroundWork();
        String elsewhere = "wf-elsewhere-" + TURN.incrementAndGet();
        WorkflowLog log = store.beginWorkflow(id, elsewhere, "ada", e -> { });
        log.emit(new OrchestratorEvent.WorkflowStarted(elsewhere));
        log.emit(new OrchestratorEvent.WorkflowCompleted(elsewhere, WorkflowStatus.COMPLETED, null));
        reportsByItself(opened.get(0), "wf-report-" + TURN.incrementAndGet());

        sessions.say(id, "ada", "go on", null);

        assertThat(opened).hasSize(2);
        assertThat(failuresIn(id)).containsExactly("background_ended_by_reopening");
    }
}
