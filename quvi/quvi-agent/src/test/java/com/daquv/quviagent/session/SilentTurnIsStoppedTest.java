package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * invariant — a turn whose orchestrator says nothing for the silence timeout is asked to stop, is cut when it does not end, and
 * says in the conversation that it was stopped for silence. What gives no event still counts as speech, and a turn that waits on
 * the person is never taken as hung.
 *
 * Rule: AGH-C5
 */
class SilentTurnIsStoppedTest {

    private static final Duration TIMEOUT = Duration.ofMillis(50);
    private static final Duration LONG = Duration.ofMinutes(1);
    private static final Entry.Question QUESTION = new Entry.Question("q1", "Which month?", List.of(), true);

    private final List<OrchestratorEvent> recorded = new CopyOnWriteArrayList<>();
    private final Hanging inner = new Hanging();
    private final OrchestratorBridge bridge = bridge();

    /** Its turn starts and then says nothing. */
    private static final class Hanging extends ScriptedOrchestrator.Session {
        volatile OptionalLong heard = OptionalLong.of(System.nanoTime());
        volatile Runnable onInterrupt = () -> { };
        volatile List<String> untaken = List.of();
        volatile String running;
        volatile int interrupts;

        Hanging() {
            super("thread-1");
        }

        @Override
        public SayMode say(UserInput input) {
            running = "wf-1";
            events.submit(new OrchestratorEvent.WorkflowStarted("wf-1"));
            return SayMode.STARTED;
        }

        void ends(WorkflowStatus status) {
            running = null;
            events.submit(new OrchestratorEvent.WorkflowCompleted("wf-1", status, null));
        }

        @Override
        public Optional<String> runningWorkflowId() {
            return Optional.ofNullable(running);
        }

        @Override
        public OptionalLong lastHeardNanos() {
            return heard;
        }

        @Override
        public List<String> untakenWords() {
            return untaken;
        }

        @Override
        public void interrupt() {
            interrupts++;
            onInterrupt.run();
        }
    }

    private OrchestratorBridge bridge() {
        SessionStore store = mock(SessionStore.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class))).thenAnswer(call -> {
            WorkflowLog log = mock(WorkflowLog.class);
            doAnswer(emit -> recorded.add(emit.getArgument(0))).when(log).emit(any());
            return log;
        });
        return new OrchestratorBridge(inner, store, "c-1", "ada", new Relay(), person -> null, () -> { }, List::of, List::of,
                OrchestratorBridge.BuiltinsFactory.NONE, null, OrchestratorBridge.FollowUps.NONE, "claude");
    }

    private void silentTurn() throws InterruptedException {
        bridge.say(new UserInput("hello", "ada"));
        Thread.sleep(TIMEOUT.toMillis() * 2);
    }

    private static void waitFor(BooleanSupplier met) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!met.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited too long").isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    private void assertStoppedForSilence() {
        assertThat(recorded).filteredOn(OrchestratorEvent.WorkflowCompleted.class::isInstance).singleElement()
                .satisfies(end -> assertThat(((OrchestratorEvent.WorkflowCompleted) end).status()).isEqualTo(WorkflowStatus.FAILED));
        assertThat(recorded).filteredOn(e -> e instanceof OrchestratorEvent.EntryCompleted done
                && done.entry() instanceof Entry.Failure failure && "silence".equals(failure.reason())
                && "claude".equals(failure.source())).hasSize(1);
    }

    @Test
    void aSilentTurnThatEndsWhenAskedSaysItWasStoppedForSilence() throws InterruptedException {
        inner.onInterrupt = () -> inner.ends(WorkflowStatus.INTERRUPTED);
        silentTurn();

        bridge.stopIfSilent(TIMEOUT, LONG);

        waitFor(() -> bridge.runningWorkflowId().isEmpty());
        waitFor(() -> recorded.stream().anyMatch(OrchestratorEvent.WorkflowCompleted.class::isInstance));
        assertStoppedForSilence();
        assertThat(bridge.gone()).isFalse();
        assertThat(inner.closed).as("the session goes on").isFalse();
    }

    @Test
    void aSilentTurnThatDoesNotEndIsCutEvenWhenTheInterruptIsNeverAnswered() throws InterruptedException {
        CountDownLatch never = new CountDownLatch(1);
        inner.onInterrupt = () -> {
            try {
                never.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        inner.untaken = List.of("and April");
        silentTurn();

        bridge.stopIfSilent(TIMEOUT, TIMEOUT);

        waitFor(() -> inner.closed);
        never.countDown();
        inner.events.submit(new OrchestratorEvent.WorkflowCompleted("wf-1", WorkflowStatus.INTERRUPTED, null));
        assertStoppedForSilence();
        assertThat(bridge.gone()).isTrue();
        assertThat(bridge.runningWorkflowId()).as("the conversation is not busy any more").isEmpty();
        assertThat(recorded).as("words the hung turn never took stay in the conversation")
                .anyMatch(e -> e instanceof OrchestratorEvent.EntryCompleted done
                        && done.entry() instanceof Entry.UserMessage said && said.text().equals("and April"));
    }

    @Test
    void aTurnThatWaitsOnThePersonIsNotHungAndIsWatchedAgainOnceAnswered() throws InterruptedException {
        silentTurn();
        inner.events.submit(new OrchestratorEvent.EntryStarted("wf-1", QUESTION));
        Thread.sleep(TIMEOUT.toMillis() * 2);

        bridge.stopIfSilent(TIMEOUT, LONG);
        Thread.sleep(50);
        assertThat(inner.interrupts).isZero();

        inner.events.submit(new OrchestratorEvent.EntryCompleted("wf-1", QUESTION));
        Thread.sleep(TIMEOUT.toMillis() * 2);
        bridge.stopIfSilent(TIMEOUT, LONG);
        waitFor(() -> inner.interrupts == 1);
    }

    @Test
    void speechThatGivesNoEventCountsAndASessionThatCannotTellIsLeftAlone() throws InterruptedException {
        silentTurn();

        inner.heard = OptionalLong.of(System.nanoTime() + LONG.toNanos());
        bridge.stopIfSilent(TIMEOUT, LONG);
        inner.heard = OptionalLong.empty();
        bridge.stopIfSilent(TIMEOUT, LONG);

        Thread.sleep(50);
        assertThat(inner.interrupts).isZero();
    }
}
