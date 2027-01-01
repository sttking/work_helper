package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.sandbox.NotBrought;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.workspace.Workspace;

/**
 * invariant — what the orchestrator wrote in its container reaches the workspace before the conversation records that the turn is
 * over, so a person who sees the turn end finds its files, and an orchestrator whose files cannot be fetched still ends its turn.
 * The files the turn made or changed are recorded as its result files, as the self-run loop's are, and only for the person whose
 * workspace it is.
 *
 * Rule: AGH-I30, SBX-I8, SBX-I12
 */
class OrchestratorBridgeOrderTest {

    private final List<String> order = new ArrayList<>();
    private final List<Workspace.Entry> files = new ArrayList<>();

    // ScriptedOrchestrator's scripts are static: a class that ran before this one in the same JVM leaves its own.
    @BeforeEach
    void noScriptLeftBehind() {
        ScriptedOrchestrator.reset();
    }

    private OrchestratorBridge bridge(Runnable sync) {
        return over(() -> {
            sync.run();
            return List.of();
        });
    }

    private OrchestratorBridge over(Supplier<List<NotBrought>> sync) {
        SessionStore store = mock(SessionStore.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class))).thenAnswer(call -> {
            EventSink downstream = call.getArgument(3);
            WorkflowLog log = mock(WorkflowLog.class);
            org.mockito.Mockito.doAnswer(emit -> {
                OrchestratorEvent event = emit.getArgument(0);
                order.add("recorded " + (event instanceof OrchestratorEvent.EntryCompleted done && done.entry() instanceof Entry.File f
                        ? f.name() : event instanceof OrchestratorEvent.EntryCompleted said && said.entry() instanceof Entry.Failure line
                        ? line.reason() + " " + line.detail() : event.getClass().getSimpleName()));
                downstream.emit(event);
                return null;
            }).when(log).emit(any());
            return log;
        });
        ScriptedOrchestrator.Session inner = new ScriptedOrchestrator.Session("thread-1");
        return new OrchestratorBridge(inner, store, "c-1", "ada", new Relay(), person -> null, () -> { }, sync, () -> List.copyOf(files),
                OrchestratorBridge.BuiltinsFactory.NONE, null, OrchestratorBridge.FollowUps.NONE, "claude");
    }

    @Test
    void theFilesAreFetchedBeforeTheEndOfTheTurnIsRecorded() {
        OrchestratorBridge bridge = bridge(() -> order.add("fetched"));

        bridge.say(new UserInput("hello", "ada"));

        assertThat(order).containsSubsequence("recorded WorkflowStarted", "fetched", "recorded WorkflowCompleted");
    }

    private static Workspace.Entry file(String name, long size) {
        return new Workspace.Entry(name, size, null, Instant.EPOCH);
    }

    @Test
    void theFilesTheTurnMadeOrChangedAreRecordedBeforeItsEnd() {
        files.addAll(List.of(file("data.csv", 1), file("outputs/old.md", 1), file("outputs/kept.md", 1)));
        OrchestratorBridge bridge = bridge(() -> {
            files.set(1, file("outputs/old.md", 2));
            files.add(file("outputs/new.html", 5));
            files.add(file("notes.txt", 5));
        });

        bridge.say(new UserInput("hello", "ada"));

        assertThat(order).containsSubsequence("recorded outputs/old.md", "recorded outputs/new.html", "recorded WorkflowCompleted");
        assertThat(order).doesNotContain("recorded data.csv", "recorded outputs/kept.md", "recorded notes.txt");
    }

    private static NotBrought tooLarge(String version) {
        return new NotBrought("outputs/guide.pdf", NotBrought.Reason.TOO_LARGE, 15_770_281, 10_485_760, version);
    }

    // incident 2026-12-28 — a 15 MB PDF was missing under the answer with no word to the person or the model (#12739).
    @Test
    void aFileThatDidNotComeOutIsToldToThePersonInThatTurnAndToTheModelWithTheNextWords_once() {
        List<NotBrought> left = new ArrayList<>(List.of(tooLarge("v1")));
        OrchestratorBridge bridge = over(() -> List.copyOf(left));
        String line = "recorded file_too_large outputs/guide.pdf (15.0 MB > 10.0 MB)";

        bridge.say(new UserInput("one", "ada"));
        assertThat(order).containsSubsequence(line, "recorded WorkflowCompleted");
        bridge.say(new UserInput("two", "ada"));
        bridge.say(new UserInput("three", "ada"));

        assertThat(order.stream().filter(line::equals)).as("the same file is not told again").hasSize(1);
        assertThat(ScriptedOrchestrator.SAID.get(0)).isEqualTo("one");
        assertThat(ScriptedOrchestrator.SAID.get(1)).contains("outputs/guide.pdf").contains("did not reach the person").endsWith("two");
        assertThat(ScriptedOrchestrator.SAID.get(2)).isEqualTo("three");

        left.set(0, tooLarge("v2"));
        bridge.say(new UserInput("four", "ada"));

        assertThat(order.stream().filter(line::equals)).as("written again, still too large").hasSize(2);
    }

    @Test
    void aTurnOfAnotherParticipantIsNotToldOfAFileThatDidNotComeOut() {
        OrchestratorBridge bridge = over(() -> List.of(tooLarge("v1")));

        bridge.say(new UserInput("hello", "bob"));

        assertThat(order).contains("recorded WorkflowCompleted").noneMatch(o -> o.contains("guide.pdf"));
    }

    @Test
    void aTurnOfAnotherParticipantRecordsNoFile() {
        OrchestratorBridge bridge = bridge(() -> files.add(file("outputs/new.html", 5)));

        bridge.say(new UserInput("hello", "bob"));

        assertThat(order).contains("recorded WorkflowCompleted").doesNotContain("recorded outputs/new.html");
    }

    @Test
    void aFailedFetchDoesNotStopTheTurnFromEnding() {
        OrchestratorBridge bridge = bridge(() -> {
            throw new IllegalStateException("docker is gone");
        });

        bridge.say(new UserInput("hello", "ada"));

        assertThat(order).contains("recorded WorkflowCompleted");
    }
}
