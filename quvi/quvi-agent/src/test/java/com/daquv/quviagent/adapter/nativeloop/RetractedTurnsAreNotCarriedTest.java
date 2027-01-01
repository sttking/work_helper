package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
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
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — what a workflow taken back by an edited question said is not carried into the next workflow, though the live
 * session still held it in memory and though the session is reopened from the database; what came before the edited question is
 * still carried.
 *
 * Rule: CV-I6, CV-I11
 */
@SpringBootTest
class RetractedTurnsAreNotCarriedTest {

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

    private static List<String> lastInput(ScriptedLlm llm) {
        return llm.requests.get(llm.requests.size() - 1).getMessages().stream()
                .map(m -> m.getContent() == null ? "" : m.getContent()).toList();
    }

    /** The stream id of the person's message with this text. */
    private static String messageId(EventCollector events, String text) {
        return events.entries().stream().map(e -> ((OrchestratorEvent.EntryCompleted) e).entry())
                .filter(e -> e instanceof Entry.UserMessage m && m.text().equals(text)).findFirst().orElseThrow().id();
    }

    @Test
    void theLiveSessionDropsWhatTheCutWorkflowSaidAndKeepsWhatCameBefore() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("first answer")
                .thenText("plan: drop the east region").thenText("edited answer");
        EventCollector events = new EventCollector();
        String conversation = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        OrchestratorSession session = open(llm, conversation, null, events);
        session.say(new UserInput("first question", ADA));
        events.awaitCompleted(1);
        session.say(new UserInput("second question", ADA));
        events.awaitCompleted(2);

        assertThat(store.retract(conversation, ADA, messageId(events, "second question")).outcome())
                .isEqualTo(SessionStore.Retraction.Outcome.RETRACTED);
        session.say(new UserInput("second question, edited", ADA));
        events.awaitCompleted(3);

        assertThat(lastInput(llm)).containsExactly("first question", "first answer", "second question, edited");
    }

    @Test
    void aSessionReopenedFromTheDatabaseDoesNotCarryTheCutWorkflowEither() throws Exception {
        ScriptedLlm firstLife = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("first answer")
                .thenText("plan: drop the east region");
        EventCollector firstEvents = new EventCollector();
        String conversation = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        OrchestratorSession first = open(firstLife, conversation, null, firstEvents);
        first.say(new UserInput("first question", ADA));
        firstEvents.awaitCompleted(1);
        first.say(new UserInput("second question", ADA));
        firstEvents.awaitCompleted(2);
        store.retract(conversation, ADA, messageId(firstEvents, "second question"));
        String sessionName = first.orchestratorSessionId();
        first.close();

        ScriptedLlm secondLife = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("edited answer");
        EventCollector secondEvents = new EventCollector();
        OrchestratorSession second = open(secondLife, conversation, sessionName, secondEvents);
        second.say(new UserInput("second question, edited", ADA));
        secondEvents.awaitCompleted(1);

        assertThat(lastInput(secondLife)).containsExactly("first question", "first answer", "second question, edited")
                .doesNotContain(LlmMessage.assistant("plan: drop the east region").getContent());
    }
}
