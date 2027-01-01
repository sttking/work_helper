package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llmsetting.LlmModelNarrowing;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * invariant — a conversation keeps its context whatever runs it: the person who made it moves it between turns, or it moves by
 * itself when what ran it can no longer stand, and the next orchestrator is given the conversation so far exactly once, before
 * the person's words. The conversation shows the words alone. A model and an effort belong to the orchestrator they were
 * chosen on: they reach it, a sub-session and a trigger's conversation included, and never another one.
 *
 * Rule: AGH-I39, AGH-C16, AGH-A8, AGH-A12, AGH-C15, PID-I31
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay",
        "quvi.agent.nativeloop.follow-ups=false"})
class ConversationMovesBetweenOrchestratorsTest {

    private static final Set<String> DOWN = ConcurrentHashMap.newKeySet();
    /** The people whose Groups list models, none of them one Claude Code or Codex runs. */
    private static final Set<String> NARROWED = ConcurrentHashMap.newKeySet();

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters() {
            return new OrchestratorAdapters(List.of(new ScriptedOrchestrator("claude"), new ScriptedOrchestrator("codex")),
                    "claude", a -> !DOWN.contains(a.id()));
        }

        @Bean
        @Primary
        LlmModelNarrowing narrowing() {
            return new LlmModelNarrowing() {
                @Override
                public Optional<Set<String>> allowedModelIds(String userId) {
                    return NARROWED.contains(userId) ? Optional.of(Set.of("listed-elsewhere")) : Optional.empty();
                }

                @Override
                public Optional<Set<String>> allowedModelIds(String userId, Long universeId) {
                    return allowedModelIds(userId);
                }
            };
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserSettingService userSettings;

    @BeforeEach
    void ada() {
        ScriptedOrchestrator.reset();
        DOWN.clear();
        NARROWED.clear();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
    }

    private String open(String orchestrator) {
        return sessions.create("ada", "Ada", null, null, null, null, null, orchestrator).id();
    }

    private static String lastSaid() {
        return ScriptedOrchestrator.SAID.get(ScriptedOrchestrator.SAID.size() - 1);
    }

    private List<String> shownWords(String id) {
        return store.conversationOf(id, "ada").stream().filter(m -> "user".equals(m.getRole()))
                .map(LlmMessage::getContent).toList();
    }

    @Test
    void theNextOrchestratorIsGivenTheConversationSoFarOnceAndTheConversationShowsOnlyTheWords() {
        String id = open("claude");
        sessions.say(id, "ada", "the code word is heron", null);
        assertThat(lastSaid()).as("nothing came before a conversation's first words").isEqualTo("the code word is heron");

        sessions.chooseOrchestrator(id, "ada", "codex");
        sessions.say(id, "ada", "what is it?", null);

        assertThat(store.orchestratorOf(id)).contains("codex");
        assertThat(ScriptedOrchestrator.OPENED.get(1).orchestratorSessionId()).as("a record of its own").isEmpty();
        assertThat(lastSaid()).contains("the code word is heron", "an answer").endsWith("\n\nwhat is it?");

        sessions.say(id, "ada", "thanks", null);
        assertThat(lastSaid()).isEqualTo("thanks");
        assertThat(shownWords(id)).containsExactly("the code word is heron", "what is it?", "thanks");
    }

    @Test
    void aTurnAnsweredByAnotherOrchestratorInBetweenIsCarriedBackToo() {
        String id = open("claude");
        sessions.say(id, "ada", "one", null);
        sessions.chooseOrchestrator(id, "ada", "codex");
        sessions.say(id, "ada", "two", null);
        sessions.chooseOrchestrator(id, "ada", "claude");
        sessions.say(id, "ada", "three", null);

        assertThat(lastSaid()).containsSubsequence("[person]\none", "[person]\ntwo", "\n\nthree");
        assertThat(ScriptedOrchestrator.OPENED.get(2).orchestratorSessionId())
                .as("its old record lacks the turn in between").isEmpty();
        assertThat(ScriptedOrchestrator.OPENED).extracting(OpenRequest::newRecord)
                .as("a session it may still hold is not gone on with").containsExactly(false, true, true);
    }

    @Test
    void whatTheOrchestratorNeverAnsweredIsGivenAgain() {
        String id = open("claude");
        sessions.say(id, "ada", "one", null);
        sessions.chooseOrchestrator(id, "ada", "codex");
        ScriptedOrchestrator.silent = true;
        sessions.say(id, "ada", "two", null);
        assertThat(jdbc.queryForObject("SELECT orchestrator_session_id FROM quring_session WHERE session_id = ?",
                String.class, id)).startsWith(SessionStore.PENDING_PREFIX);

        ScriptedOrchestrator.silent = false;
        sessions.say(id, "ada", "three", null);

        assertThat(lastSaid()).contains("[person]\none").endsWith("\n\nthree");
        assertThat(jdbc.queryForObject("SELECT orchestrator_session_id FROM quring_session WHERE session_id = ?",
                String.class, id)).isEqualTo("thread-" + id);
    }

    @Test
    void aConversationWhoseOrchestratorCannotStandGoesOnOnAnotherAndSaysSo() {
        String id = open("codex");
        sessions.say(id, "ada", "one", null);
        DOWN.add("codex");

        sessions.say(id, "ada", "two", null);

        assertThat(store.orchestratorOf(id)).contains("claude");
        assertThat(lastSaid()).contains("[person]\none").endsWith("\n\ntwo");
        assertThat(movedLines(id)).isEqualTo(1);

        DOWN.clear();
        sessions.say(id, "ada", "three", null);
        assertThat(store.orchestratorOf(id)).as("it stays where it went").contains("claude");
        assertThat(movedLines(id)).as("said once").isEqualTo(1);
    }

    private long movedLines(String id) {
        return store.entries(id, "ada", null, 100).stream().map(SessionStore.StoredEntry::entry)
                .filter(e -> e instanceof Entry.Failure f && Entry.Failure.SIDE_ORCHESTRATOR.equals(f.side())
                        && "codex".equals(f.source()) && "claude".equals(f.detail())).count();
    }

    @Test
    void onlyThePersonWhoMadeItMovesItAndOnlyBetweenTurnsToOneThatStands() {
        String id = open("claude");
        store.addPerson(id, "bob", "Bob");
        assertThatThrownBy(() -> sessions.chooseOrchestrator(id, "bob", "codex"))
                .extracting("code").isEqualTo("auth.forbidden");

        DOWN.add("codex");
        assertThatThrownBy(() -> sessions.chooseOrchestrator(id, "ada", "codex"))
                .extracting("code").isEqualTo("orchestrator.notAvailable");
        DOWN.clear();

        WorkflowLog running = store.beginWorkflow(id, "wf-running", "ada", e -> { });
        running.emit(new OrchestratorEvent.WorkflowStarted("wf-running"));
        assertThatThrownBy(() -> sessions.chooseOrchestrator(id, "ada", "codex"))
                .extracting("code").isEqualTo("workflow.running");
        running.emit(new OrchestratorEvent.EntryCompleted("wf-running", new Entry.AgentMessage("a-1", "done")));
        running.emit(new OrchestratorEvent.WorkflowCompleted("wf-running", WorkflowStatus.COMPLETED, null));

        sessions.chooseOrchestrator(id, "ada", "codex");
        assertThat(store.orchestratorOf(id)).contains("codex");
    }

    private static TurnSetup lastOpenedWith() {
        return ScriptedOrchestrator.OPENED.get(ScriptedOrchestrator.OPENED.size() - 1).setup();
    }

    private String openWith(String orchestrator, String model, String effort) {
        return sessions.create("ada", "Ada", model, effort, null, null, null, orchestrator).id();
    }

    @Test
    void theModelAndEffortAConversationNamedReachItsOrchestratorAndNoneNamedLeavesTheDeploymentsSetting() {
        userSettings.save(new PersonKey("ada"), Map.of(UserSettingService.EFFORT, "high"));
        openWith("claude", "model-x", "low");
        assertThat(lastOpenedWith().model()).isEqualTo("model-x");
        assertThat(lastOpenedWith().effort()).isEqualTo("low");

        openWith("claude", null, null);
        assertThat(lastOpenedWith().model()).isNull();
        assertThat(lastOpenedWith().effort()).as("the account's effort is the self-run loop's").isNull();
    }

    @Test
    void aChoiceBelongsToTheOrchestratorItWasMadeOn() {
        String id = openWith("claude", "model-x", "low");

        sessions.chooseOrchestrator(id, "ada", "codex");
        sessions.say(id, "ada", "on codex", null);
        assertThat(lastOpenedWith().model()).isNull();
        assertThat(lastOpenedWith().effort()).isNull();
        assertThat(sessions.model(id)).isNull();

        sessions.chooseModel(id, "ada", "model-y", "none");
        sessions.say(id, "ada", "chosen", null);
        assertThat(lastOpenedWith().model()).isEqualTo("model-y");

        sessions.chooseOrchestrator(id, "ada", "claude");
        sessions.say(id, "ada", "back", null);
        assertThat(lastOpenedWith().model()).as("codex's name is not put on claude").isNull();
    }

    @Test
    void aValueStoredBeforeAChoiceSaidItsOrchestratorIsNotPutOnClaude() {
        String id = openWith("claude", null, null);
        jdbc.update("UPDATE quring_session SET model = 'registered-id', effort = 'high', model_orchestrator = NULL"
                + " WHERE session_id = ?", id);

        assertThat(store.chosen(id)).isEqualTo(SessionStore.Chosen.NONE);
    }

    @Test
    void aValueTheOrchestratorDoesNotTakeOpensNothing() {
        assertThatThrownBy(() -> openWith("claude", "--model", null)).extracting("code").isEqualTo("model.notOffered");
        assertThatThrownBy(() -> openWith("claude", null, "none")).extracting("code").isEqualTo("request.invalid");
    }

    @Test
    void aSubSessionTakesTheDefaultChatsChoiceUnlessItNamesAnother() {
        String chat = openWith("claude", "model-x", "low");

        sessions.createBeside("ada", chat, null);
        assertThat(lastOpenedWith().model()).isEqualTo("model-x");
        assertThat(lastOpenedWith().effort()).isEqualTo("low");

        sessions.createBeside("ada", chat, null, new SessionService.Named(null, "model-y", null));
        assertThat(lastOpenedWith().model()).isEqualTo("model-y");
        assertThat(lastOpenedWith().effort()).isEqualTo("low");

        String other = sessions.createBeside("ada", chat, null, new SessionService.Named("codex", null, null)).id();
        assertThat(store.orchestratorOf(other)).contains("codex");
        assertThat(lastOpenedWith().model()).isNull();
        assertThat(lastOpenedWith().effort()).isNull();
    }

    @Test
    void aToolChangesAChoiceFromTheNextTurnAndDefaultDropsIt() {
        String id = openWith("claude", "model-x", "low");

        sessions.setChoice(id, "ada", "model-y", null, true);
        sessions.say(id, "ada", "next", null);
        assertThat(lastOpenedWith().model()).isEqualTo("model-y");
        assertThat(lastOpenedWith().effort()).isEqualTo("low");

        sessions.setChoice(id, "ada", "default", "default", false);
        sessions.say(id, "ada", "again", null);
        assertThat(lastOpenedWith().model()).isNull();
        assertThat(lastOpenedWith().effort()).isNull();

        store.addPerson(id, "bob", "Bob");
        assertThatThrownBy(() -> sessions.setChoice(id, "bob", "model-z", null, false))
                .extracting("code").isEqualTo("auth.forbidden");
    }

    @Test
    void aModelTheGroupsClosedAfterItWasChosenStartsNoTurnUntilItIsOpenAgainOrDropped() {
        String id = openWith("claude", "model-x", null);
        sessions.say(id, "ada", "one", null);

        NARROWED.add("ada");
        assertThatThrownBy(() -> sessions.say(id, "ada", "two", null)).as("the session is still open here")
                .extracting("code").isEqualTo("model.notOffered");
        sessions.chooseModel(id, "ada", "model-x", "low");
        assertThatThrownBy(() -> sessions.say(id, "ada", "three", null)).as("the session has to be opened again")
                .extracting("code").isEqualTo("model.notOffered");
        assertThat(ScriptedOrchestrator.SAID).containsExactly("one");
        assertThat(sessions.model(id)).as("the choice is kept").isEqualTo("model-x");

        NARROWED.clear();
        sessions.say(id, "ada", "four", null);
        assertThat(lastOpenedWith().model()).isEqualTo("model-x");

        NARROWED.add("ada");
        sessions.chooseModel(id, "ada", null, "low");
        sessions.say(id, "ada", "five", null);
        assertThat(lastOpenedWith().model()).isNull();
        assertThat(lastSaid()).isEqualTo("five");
    }

    @Test
    void aTriggersConversationOpensOnTheModelAndEffortTheTriggerHolds() {
        sessions.createUnattended("ada", "Ada", null, "claude", "model-x", "medium");

        assertThat(lastOpenedWith().model()).isEqualTo("model-x");
        assertThat(lastOpenedWith().effort()).isEqualTo("medium");
    }
}
