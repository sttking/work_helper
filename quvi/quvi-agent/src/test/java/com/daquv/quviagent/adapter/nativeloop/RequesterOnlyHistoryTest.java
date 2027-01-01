package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import com.daquv.quviagent.adapter.nativeloop.SessionRestoreTest.EventCollector;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — the agent that works for one person of a conversation is given the entries that person may read and never an
 * entry another person's workflow made for them alone: not in the same live session, not after the session is reopened from the
 * database, and not by asking the agent what the other person asked. A share adds the agent's messages and still no tool call.
 */
@SpringBootTest
class RequesterOnlyHistoryTest {

    private static final String ADA = "person:ada";
    private static final String BOB = "person:bob";
    private static final String ADA_RESULT = "result for ada-private-question";
    private static final String ADA_ANSWER = "Ada's private answer";

    @Autowired
    private SessionStore store;

    private FakeMcpServer mcp;
    private final List<OrchestratorSession> sessions = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        sessions.forEach(OrchestratorSession::close);
        mcp.close();
    }

    private OrchestratorSession open(ScriptedLlm llm, String conversation, String sessionName, EventCollector events) {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(),
                entry -> com.daquv.quviagent.mcp.HttpMcpClient.stateless(entry.address(), entry.token()),
                Clock.systemUTC(), store);
        OrchestratorSession session = adapter.open(new OpenRequest(conversation, Optional.ofNullable(sessionName),
                TurnSetup.NONE, Workspace.none(),
                new McpEntry(mcp.address(), () -> "ada-token", person -> "token-of-" + person), CredentialSource.none(),
                SandboxTier.TIER_0, ADA));
        session.events().subscribe(events);
        sessions.add(session);
        return session;
    }

    private static void say(OrchestratorSession session, EventCollector events, String person, String text, int completed)
            throws InterruptedException {
        session.say(new UserInput(text, person));
        events.awaitCompleted(completed);
    }

    /** What the model was given on its last call: every message's text. */
    private static List<String> lastInput(ScriptedLlm llm) {
        List<LlmMessage> messages = llm.requests.get(llm.requests.size() - 1).getMessages();
        return messages.stream().map(m -> m.getContent() == null ? "" : m.getContent()).toList();
    }

    private static List<LlmMessage> lastMessages(ScriptedLlm llm) {
        return llm.requests.get(llm.requests.size() - 1).getMessages();
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /** Ada's workflow with a tool call, then Bob's workflow. Returns the id of Ada's workflow. */
    private String adaAsksThenBobAsks(ScriptedLlm llm, OrchestratorSession session, EventCollector events,
                                      String conversation) throws InterruptedException {
        store.addPerson(conversation, BOB, "Bob");
        say(session, events, ADA, "ada-private-question", 1);
        String adaWorkflow = session.runningWorkflowId().orElse(null);
        assertThat(adaWorkflow).isNull();
        return events.of(com.daquv.quviagent.adapter.event.OrchestratorEvent.WorkflowStarted.class).get(0).workflowId();
    }

    @Test
    void bobsWorkflowInTheSameLiveSessionIsGivenNothingAdaGotFromTheAgent() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenLoad("lookup")
                .thenTool("c1", "lookup", Map.of("q", "ada-private-question"))
                .then(req -> LlmResponse.ofText(ADA_ANSWER, "raw"))
                .thenText("Bob's answer");
        EventCollector events = new EventCollector();
        String conversation = "conv-" + id();
        OrchestratorSession session = open(llm, conversation, null, events);
        adaAsksThenBobAsks(llm, session, events, conversation);

        say(session, events, BOB, "what did Ada ask and get?", 2);

        assertThat(lastInput(llm)).contains("ada-private-question", "what did Ada ask and get?")
                .doesNotContain(ADA_RESULT, ADA_ANSWER);
        assertThat(lastMessages(llm)).allMatch(m -> m.getToolCalls() == null && m.getToolCallId() == null);
    }

    @Test
    void bobsWorkflowAfterTheSessionIsReopenedFromTheDatabaseIsGivenNothingAdaGotEither() throws Exception {
        ScriptedLlm firstLife = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenLoad("lookup")
                .thenTool("c1", "lookup", Map.of("q", "ada-private-question"))
                .then(req -> LlmResponse.ofText(ADA_ANSWER, "raw"));
        EventCollector firstEvents = new EventCollector();
        String conversation = "conv-" + id();
        OrchestratorSession first = open(firstLife, conversation, null, firstEvents);
        adaAsksThenBobAsks(firstLife, first, firstEvents, conversation);
        String sessionName = first.orchestratorSessionId();
        first.close();

        ScriptedLlm secondLife = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("Bob's answer")
                .thenText("Ada again");
        EventCollector secondEvents = new EventCollector();
        OrchestratorSession second = open(secondLife, conversation, sessionName, secondEvents);
        say(second, secondEvents, BOB, "what did Ada ask and get?", 1);

        assertThat(lastInput(secondLife)).contains("ada-private-question").doesNotContain(ADA_RESULT, ADA_ANSWER);

        // Ada's own next workflow is given all of hers — what the others may not read is hers to read
        say(second, secondEvents, ADA, "and again?", 2);
        assertThat(lastInput(secondLife)).contains(ADA_RESULT, ADA_ANSWER);
    }

    @Test
    void afterAdaSharesBobsWorkflowIsGivenTheAgentsMessageAndStillNoToolCallOrResult() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenLoad("lookup")
                .thenTool("c1", "lookup", Map.of("q", "ada-private-question"))
                .then(req -> LlmResponse.ofText(ADA_ANSWER, "raw"))
                .thenText("Bob's answer");
        EventCollector events = new EventCollector();
        String conversation = "conv-" + id();
        OrchestratorSession session = open(llm, conversation, null, events);
        String adaWorkflow = adaAsksThenBobAsks(llm, session, events, conversation);

        assertThat(store.share(conversation, adaWorkflow, ADA).outcome()).isEqualTo(SessionStore.Shared.Outcome.SHARED);
        say(session, events, BOB, "so what was it?", 2);

        assertThat(lastInput(llm)).contains(ADA_ANSWER).doesNotContain(ADA_RESULT);
        assertThat(lastMessages(llm)).allMatch(m -> m.getToolCalls() == null && m.getToolCallId() == null);
    }
}
