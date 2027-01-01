package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelayFace;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — opening a turn and answering the relay never wait for each other: an orchestrator that reaches the relay while it is
 * handed the turn's token is answered, whatever the relay has to tell the person, and what one turn's end takes back is that turn's
 * alone, so a message that comes while the end is still being recorded keeps its own token and person. A turn the orchestrator begins
 * by itself is handed no token: the one it stands on is bound to that turn, for the person of the turn before. While background
 * work runs on a token, a later message's turn runs on that token too, and the one made for the message is taken back unused.
 *
 * Rule: AGH-I37, AGH-A6, CCH-I42b
 */
class OrchestratorBridgeRelayWaitTest {

    private final Relay relay = new Relay();
    private final List<String> gatesFor = new CopyOnWriteArrayList<>();
    private volatile Runnable whenFetching = () -> { };

    /** 도구 하나를 내고, 동의가 없는 서버도 하나 있다 — 릴레이가 목록에 답하며 사람에게 알릴 것이 생긴다. */
    private static final McpClient SERVERS = new McpClient() {
        @Override
        public List<McpToolSpec> listTools() {
            return List.of(new McpToolSpec("AskData", "", Map.of()));
        }

        @Override
        public McpCallResult call(String tool, Map<String, Object> arguments, McpAnswer answer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<McpConsentRequired> consentPending() {
            return List.of(new McpConsentRequired("tickets", "https://quring.example/consent"));
        }
    };

    // ScriptedOrchestrator's scripts are static: a class that ran before this one in the same JVM leaves its own.
    @BeforeEach
    void noScriptLeftBehind() {
        ScriptedOrchestrator.reset();
    }

    private OrchestratorBridge bridge(ScriptedOrchestrator.Session inner) {
        SessionStore store = mock(SessionStore.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class))).thenAnswer(call -> mock(WorkflowLog.class));
        return new OrchestratorBridge(inner, store, "c-1", "ada", relay, person -> {
                    gatesFor.add(person);
                    return relay.gate(person, "c-1", SERVERS, ToolRules.NONE);
                },
                () -> { }, () -> {
                    whenFetching.run();
                    return List.of();
                }, List::of, OrchestratorBridge.BuiltinsFactory.NONE, null,
                OrchestratorBridge.FollowUps.NONE, "claude");
    }

    private int list(WorkflowToken token) {
        return new RelayFace(relay).handle("Bearer " + token.value(), JsonMappers.DEFAULT.valueToTree(
                Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of()))).status();
    }

    @Test
    void closingOneOpeningOfAConversationLeavesTheTokenOfAnotherOpening() {
        List<WorkflowToken> handed = new ArrayList<>();
        List<OrchestratorBridge> openings = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            OrchestratorBridge opening = bridge(new ScriptedOrchestrator.Session("thread-1") {
                @Override
                public void refreshTurnCredentials(WorkflowToken token) {
                    handed.add(token);
                }
            });
            opening.say(new UserInput("hello", "ada"));
            openings.add(opening);
        }

        openings.get(0).close();

        assertThat(list(handed.get(0))).isEqualTo(401);
        assertThat(list(handed.get(1))).as("as when the draining instance closes what the other one goes on with")
                .isNotEqualTo(401);
    }

    @Test
    void theRelayAnswersTheOrchestratorWhileItIsBeingHandedTheTurnsToken() {
        CompletableFuture<Integer> answered = new CompletableFuture<>();
        OrchestratorBridge bridge = bridge(new ScriptedOrchestrator.Session("thread-1") {
            @Override
            public void refreshTurnCredentials(WorkflowToken token) {
                // 사이드카처럼 — 다른 스레드(릴레이의 요청)가 답을 받아야 이 부름이 끝난다.
                CompletableFuture<Integer> relayed = CompletableFuture.supplyAsync(() -> list(token));
                try {
                    answered.complete(relayed.get(5, TimeUnit.SECONDS));
                } catch (TimeoutException e) {
                    answered.complete(-1);
                } catch (Exception e) {
                    answered.completeExceptionally(e);
                }
            }
        });

        bridge.say(new UserInput("hello", "ada"));

        assertThat(answered).as("the tool list, with a notice to the person on the way").isCompletedWithValue(200);
    }

    @Test
    void aMessageThatComesWhileTheLastTurnsEndIsRecordedKeepsItsTokenAndItsPerson() throws Exception {
        CompletableFuture<WorkflowToken> second = new CompletableFuture<>();
        ScriptedOrchestrator.Session inner = new ScriptedOrchestrator.Session("thread-1") {
            private int tokens;

            @Override
            public void refreshTurnCredentials(WorkflowToken token) {
                if (++tokens == 2) {
                    second.complete(token);
                }
            }

            @Override
            public SayMode say(UserInput input) {
                return tokens == 2 ? SayMode.STARTED : super.say(input);
            }
        };
        OrchestratorBridge bridge = bridge(inner);
        CountDownLatch fetching = new CountDownLatch(1);
        CountDownLatch saidAgain = new CountDownLatch(1);
        whenFetching = () -> {
            fetching.countDown();
            try {
                saidAgain.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> bridge.say(new UserInput("one", "ada")));
        assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();

        bridge.say(new UserInput("two", "bob"));
        saidAgain.countDown();
        first.get(5, TimeUnit.SECONDS);

        assertThat(list(second.get(1, TimeUnit.SECONDS))).as("the second turn still meets the relay").isEqualTo(200);
        assertThat(bridge.runningInitiator()).contains("bob");
        inner.events.submit(new OrchestratorEvent.WorkflowStarted("wf-2"));
        inner.events.submit(new OrchestratorEvent.WorkflowCompleted("wf-2", WorkflowStatus.COMPLETED, null));
        assertThat(list(second.get())).as("and its own end leaves it no tool").isEqualTo(503);
        assertThat(bridge.runningInitiator()).isEmpty();
    }

    // incident — 2026-12-25: 재시작 뒤에 보낸 말이 앞 프로세스가 남긴 턴에 합류해, 답도 기록도 없이 사라졌다.
    @Test
    void aMessageAfterARestartOpensATurnOfItsOwnInsteadOfJoiningTheOneThePreviousProcessLeft() {
        List<String> order = new CopyOnWriteArrayList<>();
        ScriptedOrchestrator.Session inner = new ScriptedOrchestrator.Session("thread-1") {
            private volatile String left = "wf-left";

            @Override
            public Optional<String> runningWorkflowId() {
                return left != null ? Optional.of(left) : super.runningWorkflowId();
            }

            @Override
            public void interrupt() {
                order.add("stopped");
                // 끝은 멈추라는 부름이 돌아온 뒤에 읽는 스레드에서 온다.
                CompletableFuture.delayedExecutor(100, TimeUnit.MILLISECONDS).execute(() -> {
                    left = null;
                    events.submit(new OrchestratorEvent.WorkflowCompleted("wf-left", WorkflowStatus.INTERRUPTED, null));
                });
            }

            @Override
            public void refreshTurnCredentials(WorkflowToken token) {
                order.add("token " + list(token));
            }

            @Override
            public SayMode say(UserInput input) {
                order.add(left != null ? "joined" : "said");
                return left != null ? SayMode.JOINED : super.say(input);
            }
        };
        OrchestratorBridge bridge = bridge(inner);
        assertThat(bridge.runningWorkflowId()).as("its record is closed: the conversation is idle").isEmpty();

        assertThat(bridge.say(new UserInput("go on", "ada"))).isEqualTo(SayMode.STARTED);

        assertThat(order).containsExactly("stopped", "token 200", "said");
    }

    /** 말하면 턴이 끝까지 돌고, 받은 토큰을 모은다. */
    private static final class Collecting extends ScriptedOrchestrator.Session {
        private final List<WorkflowToken> tokens = new CopyOnWriteArrayList<>();
        private volatile Runnable beforeSay = () -> { };
        private volatile SayMode mode;
        private volatile boolean background;
        private volatile boolean kept;

        Collecting() {
            super("thread-1");
        }

        @Override
        public void refreshTurnCredentials(WorkflowToken token) {
            tokens.add(token);
            kept = background && !token.held().isEmpty();
        }

        @Override
        public boolean keptEarlierToken() {
            return kept;
        }

        @Override
        public SayMode say(UserInput input) {
            beforeSay.run();
            return mode != null ? mode : super.say(input);
        }

        void begins(String workflow) {
            events.submit(new OrchestratorEvent.WorkflowStarted(workflow));
        }

        void ends(String workflow) {
            events.submit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        }
    }

    // incident — 2026-12-25: 앞 턴의 끝에 보탠 말을 Claude 가 새 턴으로 꺼냈고, 그 턴의 quring 도구가 모두 401 로 거절됐다.
    @Test
    void aTurnTheOrchestratorBeginsByItselfMeetsTheRelayWithTheTokenItStandsOn() {
        Collecting inner = new Collecting();
        OrchestratorBridge bridge = bridge(inner);
        bridge.say(new UserInput("one", "ada"));
        WorkflowToken token = inner.tokens.get(0);

        for (String own : List.of("wf-own-1", "wf-own-2")) {
            assertThat(list(token)).as("between turns").isEqualTo(503);
            inner.begins(own);
            assertThat(list(token)).as("in " + own).isEqualTo(200);
            inner.ends(own);
        }
        assertThat(list(token)).isEqualTo(503);
        assertThat(inner.tokens).as("nothing new was handed over").hasSize(1);

        bridge.say(new UserInput("two", "ada"));
        assertThat(list(token)).as("the next message's token takes its place").isEqualTo(401);
        inner.begins("wf-own-3");
        assertThat(list(inner.tokens.get(1))).isEqualTo(200);

        bridge.close();
        assertThat(list(inner.tokens.get(1))).isEqualTo(401);
    }

    @Test
    void aTurnTheOrchestratorBeginsByItselfIsThePersonsWhoseTurnItFollowsNotTheOwners() {
        Collecting inner = new Collecting();
        OrchestratorBridge bridge = bridge(inner);
        bridge.say(new UserInput("one", "bob"));

        inner.begins("wf-own");

        assertThat(bridge.runningInitiator()).contains("bob");
        assertThat(list(inner.tokens.get(0))).isEqualTo(200);
        assertThat(list(inner.tokens.get(0))).isEqualTo(200);
        assertThat(gatesFor).as("a gate for the message and one for the turn after it").containsExactly("bob", "bob");
    }

    @Test
    void aMessageThatJoinsATurnBegunMeanwhileLeavesBothTokensWithTheOrchestrator() {
        Collecting inner = new Collecting();
        OrchestratorBridge bridge = bridge(inner);
        bridge.say(new UserInput("one", "ada"));
        inner.beforeSay = () -> inner.begins("wf-own");
        inner.mode = SayMode.JOINED;

        assertThat(bridge.say(new UserInput("two", "ada"))).isEqualTo(SayMode.JOINED);

        assertThat(list(inner.tokens.get(0))).as("the one it stands on until the next turn").isEqualTo(200);
        assertThat(list(inner.tokens.get(1))).as("the one it was handed").isEqualTo(200);
        inner.ends("wf-own");
        inner.begins("wf-own-2");
        assertThat(inner.tokens).allSatisfy(token -> assertThat(list(token)).isEqualTo(200));
        inner.ends("wf-own-2");

        inner.beforeSay = () -> { };
        inner.mode = null;
        bridge.say(new UserInput("three", "ada"));
        assertThat(inner.tokens.stream().map(this::list)).containsExactly(401, 401, 503);
    }

    @Test
    void aMessageThatJoinedATurnAlreadyRecordedDoesNotLendItsPersonToTheNextTurn() {
        Collecting inner = new Collecting();
        OrchestratorBridge bridge = bridge(inner);
        bridge.say(new UserInput("one", "ada"));
        inner.begins("wf-own");
        inner.mode = SayMode.JOINED;

        bridge.say(new UserInput("two", "bob"));
        inner.ends("wf-own");
        inner.begins("wf-own-2");

        assertThat(bridge.runningInitiator()).contains("ada");
        assertThat(inner.tokens).allSatisfy(token -> assertThat(list(token)).isEqualTo(200));
    }

    @Test
    void whileBackgroundWorkRunsAMessagesTurnRunsOnTheTokenTheWorkStandsOn() {
        Collecting inner = new Collecting();
        OrchestratorBridge bridge = bridge(inner);
        bridge.say(new UserInput("one", "ada"));
        inner.background = true;
        List<Integer> during = new ArrayList<>();
        whenFetching = () -> inner.tokens.forEach(token -> during.add(list(token)));

        bridge.say(new UserInput("two", "ada"));
        bridge.say(new UserInput("three", "ada"));

        assertThat(during).as("each turn on the first token").containsExactly(200, 200, 200, 401, 200);
        assertThat(gatesFor).as("the gate each message brought").containsExactly("ada", "ada", "ada");
        assertThat(inner.tokens.get(2).held()).containsExactly(inner.tokens.get(0).value());
        assertThat(inner.tokens.stream().map(this::list)).as("the unused ones are taken back").containsExactly(503, 401, 401);

        inner.background = false;
        whenFetching = () -> { };
        bridge.say(new UserInput("four", "ada"));
        assertThat(inner.tokens.stream().map(this::list)).as("the work is over").containsExactly(401, 401, 401, 503);
    }

    @Test
    void anotherPersonsTurnIsNotOfferedTheTokenTheLastPersonsWorkRunsOn() {
        Collecting inner = new Collecting();
        OrchestratorBridge bridge = bridge(inner);
        bridge.say(new UserInput("one", "ada"));
        inner.background = true;

        bridge.say(new UserInput("two", "bob"));

        assertThat(inner.tokens.get(1).held()).isEmpty();
        assertThat(inner.tokens.stream().map(this::list)).containsExactly(401, 503);
    }

    @Test
    void aMessageThatJoinedWhileTheWorkKeepsItsTokenLeavesOnlyThatToken() {
        Collecting inner = new Collecting();
        OrchestratorBridge bridge = bridge(inner);
        bridge.say(new UserInput("one", "ada"));
        inner.background = true;
        inner.beforeSay = () -> inner.begins("wf-own");
        inner.mode = SayMode.JOINED;

        bridge.say(new UserInput("two", "ada"));
        assertThat(list(inner.tokens.get(0))).isEqualTo(200);
        inner.ends("wf-own");

        assertThat(inner.tokens.stream().map(this::list)).containsExactly(503, 401);
    }

    @Test
    void aTurnWhoseTokenCouldNotBeHandedOverLeavesNoTokenAndNobodyRunning() {
        CompletableFuture<WorkflowToken> handed = new CompletableFuture<>();
        OrchestratorBridge bridge = bridge(new ScriptedOrchestrator.Session("thread-1") {
            @Override
            public void refreshTurnCredentials(WorkflowToken token) {
                handed.complete(token);
                throw new IllegalStateException("the channel is gone");
            }
        });

        assertThatThrownBy(() -> bridge.say(new UserInput("hello", "ada"))).hasMessage("the channel is gone");

        assertThat(list(handed.join())).isEqualTo(401);
        assertThat(bridge.runningInitiator()).isEqualTo(Optional.empty());
    }

    private OrchestratorBridge bridgeOver(ScriptedOrchestrator.Session inner, SessionStore store, Runnable syncFiles) {
        return new OrchestratorBridge(inner, store, "c-1", "ada", relay, person -> relay.gate(person, "c-1", SERVERS, ToolRules.NONE),
                () -> { }, () -> {
                    syncFiles.run();
                    return List.of();
                }, List::of, OrchestratorBridge.BuiltinsFactory.NONE, null,
                OrchestratorBridge.FollowUps.NONE, "claude");
    }

    // incident — 2026-12-25: 프로세스 한도가 찬 동안 보낸 말들이 받아들여졌다고 답했지만 대화에는 아무 턴도 남지 않았다.
    @Test
    void aMessageWhoseTurnCouldNotBeRecordedIsAnsweredAsAFailureAndTheNextOneIsRecorded() {
        AtomicInteger interrupts = new AtomicInteger();
        ScriptedOrchestrator.Session inner = new ScriptedOrchestrator.Session("thread-1") {
            @Override
            public void interrupt() {
                interrupts.incrementAndGet();
            }
        };
        SessionStore store = mock(SessionStore.class);
        WorkflowLog unwritten = mock(WorkflowLog.class);
        when(unwritten.failed()).thenReturn(true);
        WorkflowLog written = mock(WorkflowLog.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class)))
                .thenThrow(new OutOfMemoryError("unable to create native thread")).thenReturn(unwritten).thenReturn(written);
        OrchestratorBridge bridge = bridgeOver(inner, store, () -> { });

        assertThatThrownBy(() -> bridge.say(new UserInput("one", "ada"))).isInstanceOf(OrchestratorBridge.NotRecorded.class);
        assertThatThrownBy(() -> bridge.say(new UserInput("two", "ada"))).isInstanceOf(OrchestratorBridge.NotRecorded.class);
        assertThat(interrupts).as("a turn nobody will see does not go on").hasValue(2);

        assertThat(bridge.say(new UserInput("three", "ada"))).isEqualTo(SayMode.STARTED);
        verify(written).emit(any(OrchestratorEvent.WorkflowCompleted.class));
    }

    @Test
    void aTurnsEndIsRecordedThoughItsFilesCouldNotBeBroughtForWantOfAThread() {
        SessionStore store = mock(SessionStore.class);
        WorkflowLog log = mock(WorkflowLog.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class))).thenReturn(log);
        OrchestratorBridge bridge = bridgeOver(new ScriptedOrchestrator.Session("thread-1"), store, () -> {
            throw new OutOfMemoryError("unable to create native thread");
        });

        bridge.say(new UserInput("one", "ada"));
        bridge.say(new UserInput("two", "ada"));

        verify(log, times(2)).emit(any(OrchestratorEvent.WorkflowCompleted.class));
    }
}
