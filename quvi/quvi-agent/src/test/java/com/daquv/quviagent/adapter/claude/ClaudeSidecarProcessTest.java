package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.process.LocalSessionProcess;

/**
 * boundary — the real sidecar behind the real channel: the adapter starts a local process on standard input and output and
 * the session lives on in the sidecar when that process, the agent's side of it, is gone. Needs `node` and a built sidecar
 * (`npm run build` in `sidecar/claude`); without them it is skipped, and the sidecar's own tests (vitest) run the same
 * examples. The model is a script — no Claude, no network.
 * Rule: AGH-C10, AGH-A8
 */
class ClaudeSidecarProcessTest {

    private static final Path SIDECAR = Path.of("sidecar", "claude").toAbsolutePath();
    private static final Path ATTACH = SIDECAR.resolve("dist").resolve("attach.js");
    private static final Path FAKE_QUERY = SIDECAR.resolve("test").resolve("support").resolve("fake-query.mjs");

    private Path state;
    private ClaudeAdapter adapter;
    private final List<ClaudeSession> opened = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        Assumptions.assumeTrue(Files.exists(ATTACH) && Files.exists(FAKE_QUERY), "the sidecar is not built");
        Assumptions.assumeTrue(nodeRuns(), "node is not on the path");
        state = Files.createTempDirectory("qa-claude-state");
        Map<String, String> env = new HashMap<>(System.getenv());
        env.put("QUVI_SIDECAR_QUERY_MODULE", FAKE_QUERY.toString());
        env.put("FAKE_STEP_MS", "250");
        ClaudeSettings settings = ClaudeSettings.DEFAULT.withModel("claude-sonnet-5-5")
                .withSidecarCommand(List.of("node", ATTACH.toString())).withStateDir(state);
        List<String> pass = new ArrayList<>(settings.passEnv());
        pass.add("QUVI_SIDECAR_QUERY_MODULE");
        pass.add("FAKE_STEP_MS");
        settings = new ClaudeSettings(settings.sidecarCommand(), state, null, settings.model(), null, null, null, pass);
        adapter = new ClaudeAdapter(settings, LocalSessionProcess.launcher(), Clock.systemUTC(), env::get);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (ClaudeSession s : opened) {
            try {
                s.close();
            } catch (RuntimeException e) {
                // already gone
            }
        }
        if (adapter != null) {
            // A daemon is detached on purpose; the one a failed test leaves is ended by opening and closing its session.
            try {
                ClaudeSession last = open("conv-1", null);
                last.close();
            } catch (RuntimeException e) {
                // nothing to end
            }
        }
    }

    private ClaudeSession open(String conversation, String sessionId) {
        return open(conversation, sessionId, false);
    }

    private ClaudeSession open(String conversation, String sessionId, boolean newRecord) {
        ClaudeSession s = (ClaudeSession) adapter.open(new OpenRequest(conversation, Optional.ofNullable(sessionId),
                TurnSetup.NONE, Workspace.none(),
                new McpEntry(URI.create("http://127.0.0.1:8020/mcp-relay"), () -> "human-token"),
                ClaudeCredentials.singleDirectory(state.resolve("claude-config")), SandboxTier.TIER_1, "owner-1")
                .newRecord(newRecord));
        return s;
    }

    private static boolean nodeRuns() {
        try {
            return new ProcessBuilder("node", "--version").start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void await(BooleanSupplier cond) throws InterruptedException {
        for (int i = 0; i < 1500 && !cond.getAsBoolean(); i++) {
            Thread.sleep(10);
        }
        assertThat(cond.getAsBoolean()).as("did not happen").isTrue();
    }

    @Test
    void aWorkflowRunsThroughTheRealSidecarOnStandardInputAndOutput() throws Exception {
        ClaudeSession session = open("conv-1", null);
        opened.add(session);
        Events events = new Events();
        session.events().subscribe(events);
        session.refreshTurnCredentials(new WorkflowToken("qrt1.turn"));
        assertThat(session.say(new UserInput("hello"))).isEqualTo(SayMode.STARTED);
        await(() -> events.events.stream().anyMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted));
        assertThat(events.described()).contains("item.delta t1 msg_1 'one '", "turn.completed t1 COMPLETED");
        assertThat(session.status().state()).isEqualTo("idle");
    }

    @Test
    void theSessionLivesOnWhenTheAgentsChannelIsGoneAndANewAgentIsHandedTheRest() throws Exception {
        ClaudeSession first = open("conv-1", null);
        Events seenByFirst = new Events();
        first.events().subscribe(seenByFirst);
        first.say(new UserInput("write it"));
        await(() -> seenByFirst.events.stream().anyMatch(e -> e instanceof OrchestratorEvent.MessageDelta));
        String sessionId = first.orchestratorSessionId();
        // The agent's side dies here: its channel goes, abruptly, with a workflow running.
        first.detach();
        Thread.sleep(1200);

        ClaudeSession second = open("conv-1", sessionId);
        opened.add(second);
        assertThat(second.orchestratorSessionId()).isEqualTo(sessionId);
        Events seenBySecond = new Events();
        second.events().subscribe(seenBySecond);
        await(() -> seenBySecond.events.stream().anyMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted));

        String words = String.join("", Stream.concat(seenByFirst.events.stream(), seenBySecond.events.stream())
                .filter(e -> e instanceof OrchestratorEvent.MessageDelta).map(e -> ((OrchestratorEvent.MessageDelta) e).delta()).toList());
        assertThat(words).isEqualTo("one two three");
        assertThat(second.status().state()).isEqualTo("idle");
    }

    @Test
    void aConversationThatCameBackFromAnotherOrchestratorIsNotGivenTheSessionTheSidecarStillHolds() throws Exception {
        ClaudeSession first = open("conv-1", null);
        String old = first.orchestratorSessionId();
        first.detach();

        ClaudeSession back = open("conv-1", null, true);
        opened.add(back);
        assertThat(back.orchestratorSessionId()).isNotEqualTo(old);
    }
}
