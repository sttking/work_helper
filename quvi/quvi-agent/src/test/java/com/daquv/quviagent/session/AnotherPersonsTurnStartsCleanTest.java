package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelayFace;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.InterpreterExecutor;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — in a conversation of several people nothing one person left running goes on under the next one's name: before the
 * turn of a person other than the last turn's, the orchestrator's session is closed and the sandbox's processes are ended, and a
 * turn is not started where that cannot be said. A turn the orchestrator begins when one person's background work ends is never
 * another person's, and between turns what is left in the sandbox is the last turn's person's until it is cleared. A conversation one person uses is left as it is.
 *
 * Rule: SBX-I19
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay",
        "quvi.agent.nativeloop.follow-ups=false"})
class AnotherPersonsTurnStartsCleanTest {

    /** What was asked of the sandbox and of the orchestrator, in order. */
    private static final List<String> DONE = new CopyOnWriteArrayList<>();
    private static final List<ScriptedOrchestrator.Session> OPENED = new CopyOnWriteArrayList<>();
    private static volatile boolean background;
    private static volatile boolean dockerDown;

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters() {
            return new OrchestratorAdapters(List.of(new ScriptedOrchestrator("claude")), "claude", a -> true);
        }

        @Bean
        @Primary
        Executor recordingExecutor(SessionWorkspaceService files) {
            Executor inner = new InterpreterExecutor(files);
            return new Executor() {
                public SandboxTier tier() {
                    return inner.tier();
                }

                public String shell() {
                    return inner.shell();
                }

                public boolean codeExecution() {
                    return inner.codeExecution();
                }

                public ExecResult run(ExecRequest request) throws IOException {
                    return inner.run(request);
                }

                public Optional<SessionProcessLauncher> launcher(String u, String c) {
                    return inner.launcher(u, c);
                }

                public boolean hasBackgroundWork(String c) {
                    return background;
                }

                public void endProcesses(String c) throws IOException {
                    if (dockerDown) {
                        throw new IOException("docker is not running");
                    }
                    DONE.add("ended, closed=" + OPENED.get(OPENED.size() - 1).closed);
                    background = false;
                }

                public void discard(String u, String c) {
                    inner.discard(u, c);
                }
            };
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private SessionOwners owners;
    @Autowired
    private Relay relay;
    @Autowired
    private JdbcTemplate jdbc;

    private String id;

    @BeforeEach
    void aConversationOfAdaAndBob() {
        ScriptedOrchestrator.reset();
        DONE.clear();
        OPENED.clear();
        background = false;
        dockerDown = false;
        ScriptedOrchestrator.afterOpen = s -> {
            OPENED.add(s);
            DONE.add("opened");
        };
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
        id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        store.addPerson(id, "bob", "Bob");
    }

    private String asker() {
        return owners.of(id).orElseThrow().askerId();
    }

    private String lastTurnsPerson() {
        return store.lastTurn(id).orElseThrow().person();
    }

    private int relayAnswers(WorkflowToken token) {
        return new RelayFace(relay).handle("Bearer " + token.value(), JsonMappers.DEFAULT.valueToTree(
                Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of()))).status();
    }

    private List<String> noticesSeenBy(String person) {
        return store.entries(id, person, null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.Failure.class::isInstance).map(e -> ((Entry.Failure) e).reason()).toList();
    }

    private static void begins(ScriptedOrchestrator.Session session, String workflow) {
        session.events.submit(new OrchestratorEvent.WorkflowStarted(workflow));
    }

    private static void ends(ScriptedOrchestrator.Session session, String workflow) {
        session.events.submit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
    }

    @Test
    void theProcessesOfTheLastPersonAreEndedAfterTheirSessionClosesAndBeforeTheNextOnesOpens() {
        sessions.say(id, "ada", "@default start the build in the background", null);
        DONE.clear();
        background = true;

        sessions.say(id, "bob", "@default what is in outputs?", null);

        assertThat(DONE).containsExactly("ended, closed=true", "opened");
        assertThat(lastTurnsPerson()).isEqualTo("bob");
        assertThat(noticesSeenBy("bob")).as("the conversation says so once").containsExactly("background_ended");
    }

    @Test
    void theEndOfOnePersonsBackgroundWorkNeverOpensATurnOfAnother() {
        sessions.say(id, "ada", "@default start the build in the background", null);
        ScriptedOrchestrator.Session adas = OPENED.get(0);
        WorkflowToken adasToken = ScriptedOrchestrator.TOKENS.get(0);
        List<String> asked = new ArrayList<>();
        List<Integer> answered = new ArrayList<>();
        ScriptedOrchestrator.duringTurn = token -> {
            // 닫힌 세션이 늦게라도 턴을 열려 하면 그것은 bob 의 도구에 닿지 못한다.
            answered.add(relayAnswers(adasToken));
            asked.add(asker());
        };

        sessions.say(id, "bob", "@default hello", null);
        assertThat(adas.closed).as("what would have opened the turn is gone").isTrue();
        assertThat(answered).containsExactly(401);
        assertThat(asked).containsExactly("bob");

        begins(adas, "wf-adas-build-ended");
        assertThat(jdbc.queryForList("SELECT user_id FROM quring_workflow WHERE workflow_id = 'wf-adas-build-ended'", String.class))
                .as("a turn of hers is never recorded as his").doesNotContain("bob");
        assertThat(relayAnswers(adasToken)).isEqualTo(401);
    }

    @Test
    void wordsOfAnotherPersonDoNotJoinTheTurnABackgroundWorksEndOpened() {
        sessions.say(id, "ada", "@default start the build in the background", null);
        ScriptedOrchestrator.Session adas = OPENED.get(0);
        adas.runsByItself("wf-own");
        begins(adas, "wf-own");
        assertThat(asker()).isEqualTo("ada");

        assertThatThrownBy(() -> sessions.say(id, "bob", "@default push it", null))
                .isInstanceOfSatisfying(SessionService.Rejected.class, e -> assertThat(e.code()).isEqualTo("session.busy"));
        assertThat(ScriptedOrchestrator.SAID).noneMatch(said -> said.contains("push it"));
        assertThat(adas.closed).as("her turn goes on").isFalse();

        adas.runsByItself(null);
        ends(adas, "wf-own");
        sessions.say(id, "bob", "@default push it", null);
        assertThat(lastTurnsPerson()).isEqualTo("bob");
    }

    @Test
    void aTurnIsNotStartedWhereTheLastPersonsProcessesCannotBeEndedAndTheLineWaitsForTheTurnThatStands() {
        sessions.say(id, "ada", "@default start the build in the background", null);
        background = true;
        dockerDown = true;

        assertThatThrownBy(() -> sessions.say(id, "bob", "@default hello", null)).isInstanceOfSatisfying(
                SessionService.Rejected.class, e -> assertThat(e.code()).isEqualTo("session.sandboxUnavailable"));
        assertThat(ScriptedOrchestrator.SAID).hasSize(1);
        assertThat(lastTurnsPerson()).isEqualTo("ada");

        dockerDown = false;
        background = false;
        sessions.say(id, "bob", "@default hello", null);
        assertThat(noticesSeenBy("bob")).containsExactly("background_ended");
    }

    @Test
    void whatIsLeftBetweenTurnsIsTheLastPersonsUntilTheSandboxIsClearedForAnother() {
        assertThat(sessions.personLeftBehind(id)).as("no turn yet").isEmpty();
        sessions.say(id, "ada", "@default start the build in the background", null);
        assertThat(asker()).as("no turn runs").isNull();
        assertThat(sessions.personLeftBehind(id)).contains("ada");

        List<Optional<String>> asBobsOpens = new ArrayList<>();
        ScriptedOrchestrator.afterOpen = s -> {
            OPENED.add(s);
            asBobsOpens.add(sessions.personLeftBehind(id));
        };
        sessions.say(id, "bob", "@default hello", null);

        assertThat(asBobsOpens).as("cleared, and bob's turn is not recorded yet").containsExactly(Optional.empty());
        assertThat(sessions.personLeftBehind(id)).contains("bob");
    }

    @Test
    void whatAPersonWhoLeftTheConversationStartedIsNobodys() {
        sessions.say(id, "bob", "@default start the build in the background", null);
        assertThat(sessions.personLeftBehind(id)).contains("bob");

        store.removePerson(id, "bob");

        assertThat(sessions.personLeftBehind(id)).isEmpty();
    }

    @Test
    void theTurnOfATriggerCountsAsTheMakers() {
        sessions.say(id, "bob", "@default start the build in the background", null);
        DONE.clear();

        sessions.startNext(id, "ada", "the trigger's words");

        assertThat(DONE).containsExactly("ended, closed=true", "opened");
    }

    @Test
    void theSamePersonsNextTurnKeepsTheSessionAndWhatRunsInTheSandbox() {
        String alone = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        DONE.clear();
        background = true;
        for (String conversation : List.of(alone, id)) {
            sessions.say(conversation, "ada", "@default one", null);
            sessions.say(conversation, "ada", "@default two", null);
        }

        assertThat(ScriptedOrchestrator.SAID).as("every message opened a turn").hasSize(4);
        assertThat(DONE).as("nothing is ended or opened again").allMatch("opened"::equals);
        assertThat(OPENED).noneMatch(s -> s.closed);
        assertThat(noticesSeenBy("ada")).isEmpty();
    }
}
