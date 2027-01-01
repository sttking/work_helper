package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.BuiltinTools;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelayFace;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — when the web search of a turn Claude Code or Codex runs asks for an account link, the turn ends with the link as its
 * answer: the orchestrator is stopped, and what it writes after the search does not reach the person.
 *
 * Rule: WS-I8
 */
class AccountLinkEndsAnOrchestratorsTurnTest {

    private static final String LINK = "Connect your account first: https://accounts.example/link";
    private static final String WF = "wf-1";

    private final List<OrchestratorEvent> recorded = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay();

    // ScriptedOrchestrator's scripts are static: a class that ran before this one in the same JVM leaves its own.
    @BeforeEach
    void noScriptLeftBehind() {
        ScriptedOrchestrator.reset();
    }

    /** Calls SearchWeb over the relay, then goes on writing until it is asked to stop. */
    private final class Searching extends ScriptedOrchestrator.Session {
        private final String searchResult;
        private final CountDownLatch stopped = new CountDownLatch(1);
        private String token;

        Searching(String searchResult) {
            super("thread-1");
            this.searchResult = searchResult;
        }

        @Override
        public void refreshTurnCredentials(WorkflowToken given) {
            token = given.value();
        }

        @Override
        public SayMode say(UserInput input) {
            events.submit(new OrchestratorEvent.WorkflowStarted(WF));
            new RelayFace(relay).handle("Bearer " + token, JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 1,
                    "method", "tools/call", "params", Map.of("name", "SearchWeb", "arguments", Map.of("query", "q")))));
            events.submit(new OrchestratorEvent.EntryCompleted(WF, new Entry.ToolCall("t1", "SearchWeb", Map.of("query", "q"),
                    ToolResponse.isError(searchResult) ? "failed" : "completed", searchResult, null, null, null, null)));
            events.submit(new OrchestratorEvent.MessageDelta(WF, "a1", "The search"));
            events.submit(new OrchestratorEvent.EntryCompleted(WF, new Entry.AgentMessage("a1", "The search found nothing.")));
            return SayMode.STARTED;
        }

        void endsByItself() {
            events.submit(new OrchestratorEvent.WorkflowCompleted(WF, WorkflowStatus.COMPLETED, null));
        }

        @Override
        public void interrupt() {
            events.submit(new OrchestratorEvent.WorkflowCompleted(WF, WorkflowStatus.INTERRUPTED, null));
            stopped.countDown();
        }
    }

    private Searching turn(String searchResult) {
        SessionStore store = mock(SessionStore.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class))).thenAnswer(call -> {
            WorkflowLog log = mock(WorkflowLog.class);
            doAnswer(emit -> recorded.add(emit.getArgument(0))).when(log).emit(any());
            return log;
        });
        BuiltinTools search = new BuiltinTools() {
            @Override
            public List<McpToolSpec> specs() {
                return List.of();
            }

            @Override
            public boolean offers(String name) {
                return "SearchWeb".equals(name);
            }

            @Override
            public String call(String toolCallId, String name, Map<String, Object> arguments) {
                return searchResult;
            }
        };
        Searching session = new Searching(searchResult);
        new OrchestratorBridge(session, store, "c-1", "ada", relay, person -> null, () -> { }, List::of, List::of,
                (person, gate, control, appScreen) -> search, null, OrchestratorBridge.FollowUps.NONE, "claude")
                .say(new UserInput("what is new?", "ada"));
        return session;
    }

    private List<String> answers() {
        return recorded.stream().filter(OrchestratorEvent.EntryCompleted.class::isInstance)
                .map(e -> ((OrchestratorEvent.EntryCompleted) e).entry()).filter(Entry.AgentMessage.class::isInstance)
                .map(e -> ((Entry.AgentMessage) e).text()).toList();
    }

    private List<WorkflowStatus> ends() {
        return recorded.stream().filter(OrchestratorEvent.WorkflowCompleted.class::isInstance)
                .map(e -> ((OrchestratorEvent.WorkflowCompleted) e).status()).toList();
    }

    @Test
    void theLinkIsTheAnswerAndTheOrchestratorIsStopped() throws Exception {
        Searching session = turn(ToolResponse.error(ToolResponse.USER_ACTION_REQUIRED, LINK));

        assertThat(session.stopped.await(10, TimeUnit.SECONDS)).as("the orchestrator was asked to stop").isTrue();
        assertThat(answers()).containsExactly(LINK);
        assertThat(recorded).noneMatch(OrchestratorEvent.MessageDelta.class::isInstance);
        assertThat(ends()).containsExactly(WorkflowStatus.COMPLETED);
    }

    @Test
    void aSearchThatOnlyFailedLeavesTheTurnToTheOrchestrator() {
        turn(ToolResponse.error(ToolResponse.WEB_SEARCH_FAILED, "The web search failed: timeout")).endsByItself();

        assertThat(answers()).containsExactly("The search found nothing.");
        assertThat(ends()).containsExactly(WorkflowStatus.COMPLETED);
    }
}
