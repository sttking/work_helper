package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.nativeloop.SessionRestoreTest.EventCollector;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — which deferred tools are expanded is read from the conversation the loop sends, not kept apart: a session reopened
 * from the database still has what an earlier turn expanded, and a turn taken back by an edited question takes its expansion with
 * it, so the tool list the model gets is always the one its own history justifies.
 *
 * Rule: AGH-I27
 */
@SpringBootTest
class LoadToolsAreReadFromTheConversationTest {

    private static final String ADA = "person:ada";

    @Autowired
    private SessionStore store;

    private final List<OrchestratorSession> sessions = new ArrayList<>();

    @AfterEach
    void tearDown() {
        sessions.forEach(OrchestratorSession::close);
    }

    private OrchestratorSession open(ScriptedLlm llm, String conversation, String sessionName, EventCollector events) {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(), store);
        OrchestratorSession session = adapter.open(new OpenRequest(conversation, Optional.ofNullable(sessionName),
                TurnSetup.NONE, Workspace.none(), McpEntry.none(), CredentialSource.none(), SandboxTier.TIER_0, ADA));
        session.events().subscribe(events);
        sessions.add(session);
        return session;
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private static List<String> offered(LlmRequest request) {
        return request.getTools().stream().map(ToolDefinition::getName).toList();
    }

    private static String messageId(EventCollector events, String text) {
        return events.entries().stream().map(e -> ((OrchestratorEvent.EntryCompleted) e).entry())
                .filter(e -> e instanceof Entry.UserMessage m && m.text().equals(text)).findFirst().orElseThrow().id();
    }

    @Test
    void aSessionReopenedFromTheDatabaseKeepsWhatAnEarlierTurnExpanded() throws Exception {
        ScriptedLlm firstLife = llm().thenTool("c1", "LoadTools", Map.of("names", List.of("UpdatePlan")))
                .thenText("loaded");
        EventCollector firstEvents = new EventCollector();
        String conversation = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        OrchestratorSession first = open(firstLife, conversation, null, firstEvents);
        first.say(new UserInput("first question", ADA));
        firstEvents.awaitCompleted(1);
        String sessionName = first.orchestratorSessionId();
        first.close();

        ScriptedLlm secondLife = llm().thenText("next");
        EventCollector secondEvents = new EventCollector();
        OrchestratorSession second = open(secondLife, conversation, sessionName, secondEvents);
        second.say(new UserInput("second question", ADA));
        secondEvents.awaitCompleted(1);

        assertThat(offered(firstLife.requests.get(0))).doesNotContain("UpdatePlan");
        assertThat(offered(secondLife.requests.get(0))).contains("UpdatePlan");
    }

    @Test
    void aTurnTakenBackByAnEditedQuestionTakesItsExpansionWithIt_inTheLiveSessionAndAfterReopening() throws Exception {
        ScriptedLlm firstLife = llm().thenText("first answer")
                .thenTool("c1", "LoadTools", Map.of("names", List.of("UpdatePlan"))).thenText("loaded")
                .thenText("edited answer");
        EventCollector firstEvents = new EventCollector();
        String conversation = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        OrchestratorSession first = open(firstLife, conversation, null, firstEvents);
        first.say(new UserInput("first question", ADA));
        firstEvents.awaitCompleted(1);
        first.say(new UserInput("second question", ADA));
        firstEvents.awaitCompleted(2);

        store.retract(conversation, ADA, messageId(firstEvents, "second question"));
        first.say(new UserInput("second question, edited", ADA));
        firstEvents.awaitCompleted(3);

        assertThat(offered(firstLife.requests.get(3))).doesNotContain("UpdatePlan");
        String sessionName = first.orchestratorSessionId();
        first.close();

        ScriptedLlm secondLife = llm().thenText("after reopening");
        EventCollector secondEvents = new EventCollector();
        OrchestratorSession second = open(secondLife, conversation, sessionName, secondEvents);
        second.say(new UserInput("third question", ADA));
        secondEvents.awaitCompleted(1);

        assertThat(offered(secondLife.requests.get(0))).doesNotContain("UpdatePlan");
    }
}
