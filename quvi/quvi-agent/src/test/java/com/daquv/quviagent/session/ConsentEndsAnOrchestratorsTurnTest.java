package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.BuiltinTools;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelayFace;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — a turn Claude Code or Codex runs for a person who has consented to none of the attached servers ends with the consent
 * link as its answer, though quring has tools of its own to offer: the link is no tool result, and what the orchestrator writes does
 * not reach the person. With one server consented to, the turn goes on without the other. A conversation handed over is given again after
 * such a turn, until the orchestrator answers.
 *
 * Rule: PID-I5, AGH-I29, AGH-I39
 */
class ConsentEndsAnOrchestratorsTurnTest {

    private static final String LINK = "https://quring.example/consent";
    private static final String QUESTION = "how many orders today?";

    private final List<OrchestratorEvent> recorded = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay();

    // ScriptedOrchestrator's scripts are static: a class that ran before this one in the same JVM leaves its own.
    @BeforeEach
    void noScriptLeftBehind() {
        ScriptedOrchestrator.reset();
    }

    /** When the orchestrator meets the relay. */
    private enum Meets { BEFORE_THE_TURN_STARTS, AFTER_THE_WORDS, BY_A_CALL }

    private static final class Server implements McpClient {
        private final String tool;
        private volatile boolean listConsented;
        private final boolean callConsented;

        Server(String tool, boolean listConsented, boolean callConsented) {
            this.tool = tool;
            this.listConsented = listConsented;
            this.callConsented = callConsented;
        }

        @Override
        public List<McpToolSpec> listTools() {
            if (!listConsented) {
                throw new McpConsentRequired(tool + "-server", LINK);
            }
            return List.of(new McpToolSpec(tool, "", Map.of("type", "object")));
        }

        @Override
        public McpCallResult call(String name, Map<String, Object> arguments, McpAnswer answer) {
            if (!callConsented) {
                throw new McpConsentRequired(tool + "-server", LINK);
            }
            return new McpCallResult.Done("rows");
        }
    }

    /** Meets the relay, then goes on writing until it is asked to stop. */
    private final class Answering extends ScriptedOrchestrator.Session {
        private final Meets meets;
        private final CountDownLatch stopped = new CountDownLatch(1);
        private final List<String> given = new ArrayList<>();
        private volatile String running;
        private String token;
        private String relayed;

        Answering(Meets meets) {
            super("thread-1");
            this.meets = meets;
        }

        @Override
        public void refreshTurnCredentials(WorkflowToken credentials) {
            token = credentials.value();
        }

        private void meet(String method, Map<String, Object> params) {
            relayed = new RelayFace(relay).handle("Bearer " + token, JsonMappers.DEFAULT.valueToTree(
                    Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params))).body().toString();
        }

        @Override
        public SayMode say(UserInput input) {
            given.add(input.text());
            String wf = "wf-" + given.size();
            if (meets == Meets.BEFORE_THE_TURN_STARTS) {
                meet("tools/list", Map.of());
            }
            running = wf;
            events.submit(new OrchestratorEvent.WorkflowStarted(wf));
            events.submit(new OrchestratorEvent.EntryCompleted(wf, new Entry.UserMessage("u-" + wf, input.text(), false)));
            if (meets == Meets.AFTER_THE_WORDS) {
                meet("tools/list", Map.of());
            } else if (meets == Meets.BY_A_CALL) {
                meet("tools/call", Map.of("name", "AskData", "arguments", Map.of()));
            }
            events.submit(new OrchestratorEvent.MessageDelta(wf, "a1", "Orders"));
            events.submit(new OrchestratorEvent.EntryCompleted(wf, new Entry.AgentMessage("a1", "Orders are up.")));
            return SayMode.STARTED;
        }

        @Override
        public void interrupt() {
            events.submit(new OrchestratorEvent.WorkflowCompleted(running, WorkflowStatus.INTERRUPTED, null));
            stopped.countDown();
        }
    }

    private OrchestratorBridge bridge(Answering session, Server... servers) {
        return bridge(null, session, servers);
    }

    private OrchestratorBridge bridge(String handover, Answering session, Server... servers) {
        SessionStore store = mock(SessionStore.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class))).thenAnswer(call -> {
            WorkflowLog log = mock(WorkflowLog.class);
            doAnswer(emit -> recorded.add(emit.getArgument(0))).when(log).emit(any());
            return log;
        });
        BuiltinTools own = new BuiltinTools() {
            @Override
            public List<McpToolSpec> specs() {
                return List.of(new McpToolSpec("ListContexts", "", Map.of("type", "object")));
            }

            @Override
            public boolean offers(String name) {
                return "ListContexts".equals(name);
            }

            @Override
            public String call(String toolCallId, String name, Map<String, Object> arguments) {
                return "none";
            }
        };
        List<McpServerSet.Member> members = List.of(servers).stream()
                .map(s -> new McpServerSet.Member(s.tool + "-server", s.tool + ".example", s)).toList();
        return new OrchestratorBridge(session, store, "c-1", "ada", relay,
                person -> relay.gate(person, "c-1", McpServerSet.of(members, null), ToolRules.NONE), () -> { }, List::of, List::of,
                (person, gate, control, appScreen) -> own, handover, OrchestratorBridge.FollowUps.NONE, "claude");
    }

    private List<Entry> entries() {
        return recorded.stream().filter(OrchestratorEvent.EntryCompleted.class::isInstance)
                .map(e -> ((OrchestratorEvent.EntryCompleted) e).entry()).toList();
    }

    private void assertTheLinkIsTheAnswer(Answering session) throws InterruptedException {
        assertThat(session.stopped.await(10, TimeUnit.SECONDS)).as("the orchestrator was asked to stop").isTrue();
        assertThat(entries()).satisfiesExactly(
                said -> assertThat(said).isInstanceOf(Entry.UserMessage.class),
                answer -> assertThat(((Entry.AgentMessage) answer).text()).contains(LINK));
        assertThat(recorded).noneMatch(OrchestratorEvent.MessageDelta.class::isInstance)
                .noneMatch(OrchestratorEvent.Notice.class::isInstance);
        assertThat(recorded).filteredOn(OrchestratorEvent.WorkflowCompleted.class::isInstance).singleElement()
                .satisfies(end -> assertThat(((OrchestratorEvent.WorkflowCompleted) end).status()).isEqualTo(WorkflowStatus.COMPLETED));
        assertThat(session.relayed).doesNotContain(LINK);
    }

    @Test
    void aListAskedBeforeTheTurnStartsEndsItOnceTheWordsStand() throws Exception {
        Answering session = new Answering(Meets.BEFORE_THE_TURN_STARTS);
        bridge(session, new Server("AskData", false, false)).say(new UserInput(QUESTION, "ada"));

        assertTheLinkIsTheAnswer(session);
    }

    @Test
    void aListAskedInTheTurnEndsIt_andTheUnansweredWordsGoWithTheNextOnes() throws Exception {
        Answering session = new Answering(Meets.AFTER_THE_WORDS);
        Server data = new Server("AskData", false, true);
        OrchestratorBridge bridge = bridge(session, data, new Server("Tickets", false, false));
        bridge.say(new UserInput(QUESTION, "ada"));
        assertTheLinkIsTheAnswer(session);

        data.listConsented = true;
        recorded.clear();
        bridge.say(new UserInput("connected", "ada"));

        assertThat(session.given.get(1)).contains(QUESTION).endsWith("connected");
        assertThat(entries()).anySatisfy(said -> assertThat(said).isInstanceOfSatisfying(Entry.UserMessage.class,
                words -> assertThat(words.text()).isEqualTo("connected")));
        assertThat(entries()).anySatisfy(answer -> assertThat(answer).isInstanceOfSatisfying(Entry.AgentMessage.class,
                words -> assertThat(words.text()).isEqualTo("Orders are up.")));
    }

    @Test
    void theConversationHandedOverGoesAgainWithTheNextWords_untilTheOrchestratorAnswers() throws Exception {
        String soFar = "[the conversation so far]\n\n";
        Answering session = new Answering(Meets.BEFORE_THE_TURN_STARTS);
        Server data = new Server("AskData", false, true);
        OrchestratorBridge bridge = bridge(soFar, session, data);
        bridge.say(new UserInput(QUESTION, "ada"));
        assertTheLinkIsTheAnswer(session);

        data.listConsented = true;
        recorded.clear();
        bridge.say(new UserInput("connected", "ada"));

        assertThat(session.given.get(1)).startsWith(soFar).contains(QUESTION).endsWith("connected");
        assertThat(entries()).anySatisfy(said -> assertThat(said).isInstanceOfSatisfying(Entry.UserMessage.class,
                words -> assertThat(words.text()).isEqualTo("connected")));
        assertThat(bridge.orchestratorSessionId()).as("answered: its own record holds the conversation").isEqualTo("thread-1");
    }

    @Test
    void aCallThatMeetsTheMissingConsentEndsTheTurnAndKeepsTheLinkOutOfItsResult() throws Exception {
        Answering unlisted = new Answering(Meets.BY_A_CALL);
        bridge(unlisted, new Server("AskData", false, false)).say(new UserInput(QUESTION, "ada"));
        assertTheLinkIsTheAnswer(unlisted);

        recorded.clear();
        Answering lostSince = new Answering(Meets.BY_A_CALL);
        bridge(lostSince, new Server("AskData", true, false)).say(new UserInput(QUESTION, "ada"));
        assertTheLinkIsTheAnswer(lostSince);
    }
}
