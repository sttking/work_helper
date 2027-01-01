package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;

/**
 * boundary — the real Claude CLI behind the real sidecar, one workflow. A manual run: it runs only with
 * {@code -Dquvi.realClaude.configDir=<logged-in configuration directory>} and the sidecar built, and CI does not need it
 * ({@code @Tag("claude-cli")}).
 */
@Tag("claude-cli")
@EnabledIfSystemProperty(named = "quvi.realClaude.configDir", matches = ".+")
class ClaudeCliRealRunTest {

    @Test
    void aWorkflowRunsToItsEndOnTheRealCli() throws Exception {
        Path attach = Path.of("sidecar", "claude", "dist", "attach.js").toAbsolutePath();
        Path state = Files.createTempDirectory("qa-claude-real");
        ClaudeSettings settings = ClaudeSettings.DEFAULT.withModel(System.getProperty("quvi.realClaude.model", "default"))
                .withSidecarCommand(List.of("node", attach.toString())).withStateDir(state);
        ClaudeSession session = (ClaudeSession) new ClaudeAdapter(settings).open(new OpenRequest("real-1", Optional.empty(),
                TurnSetup.NONE, Workspace.none(), new McpEntry(URI.create("http://127.0.0.1:1/none"), () -> null),
                ClaudeCredentials.singleDirectory(Path.of(System.getProperty("quvi.realClaude.configDir"))),
                SandboxTier.TIER_1));
        Events events = new Events();
        session.events().subscribe(events);
        try {
            session.say(new UserInput("Reply with the single word: ok"));
            for (int i = 0; i < 1200 && events.events.stream().noneMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted); i++) {
                Thread.sleep(100);
            }
            events.described().forEach(l -> System.out.println("[event] " + l));
            assertThat(events.events).anyMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && c.status() == WorkflowStatus.COMPLETED);
        } finally {
            session.close();
        }
    }
}
