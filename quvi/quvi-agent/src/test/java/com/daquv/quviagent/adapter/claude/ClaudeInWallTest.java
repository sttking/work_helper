package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.OrchestratorHome;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — an orchestrator that brings tools of its own starts only through the conversation's sandbox, with a fresh environment
 * of its own names and none of the agent's, and what goes into and comes back out of the container is the account's login files and
 * this conversation's record, not the other conversations' of the same account.
 *
 * Rule: AGH-I30, SBX-I12
 */
class ClaudeInWallTest {

    @TempDir
    Path dir;

    private final FakeLauncher launcher = new FakeLauncher();
    private final AtomicReference<OrchestratorHome> home = new AtomicReference<>();

    private Executor executor(boolean hasWall) {
        return new Executor() {
            public SandboxTier tier() {
                return SandboxTier.TIER_1;
            }

            public String shell() {
                return SHELL_PROCESS;
            }

            public boolean codeExecution() {
                return true;
            }

            public ExecResult run(ExecRequest request) {
                throw new UnsupportedOperationException();
            }

            public Optional<SessionProcessLauncher> launcher(String u, String c) {
                return Optional.empty();
            }

            public Optional<SessionProcessLauncher> orchestratorLauncher(String u, String c, OrchestratorHome h) {
                home.set(h);
                return hasWall ? Optional.of(launcher) : Optional.empty();
            }

            public void discard(String u, String c) {
            }
        };
    }

    private OpenRequest request(Executor executor, Path account, boolean token) {
        Workspace workspace = new Workspace(SessionWorkspaceService.at(dir.resolve("ws"), 1 << 20, 7),
                new WorkspaceExtracts(new FileTextExtractor()), "owner-1", executor);
        return new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, workspace,
                new McpEntry(URI.create("https://relay.internal:8443/mcp-relay"), () -> null),
                ClaudeCredentials.singleDirectory(account), SandboxTier.TIER_1, "owner-1");
    }

    @Test
    void withoutAWallItIsNotOpenedAndHoldsNoLease() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        ClaudeAdapter adapter = ClaudeAdapter.inWall(ClaudeSettings.DEFAULT, Clock.fixed(Instant.now(), ZoneOffset.UTC));

        assertThatThrownBy(() -> adapter.open(request(executor(false), account, false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("inside the sandbox wall");
        assertThat(launcher.specs).isEmpty();
    }

    @Test
    void theSidecarStartsInTheContainerOnAFreshEnvironmentWithNothingOfTheAgents() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        ClaudeAdapter adapter = ClaudeAdapter.inWall(ClaudeSettings.DEFAULT, Clock.fixed(Instant.now(), ZoneOffset.UTC));

        CompletableFuture<?> opening = CompletableFuture.supplyAsync(() -> adapter.open(request(executor(true), account, false)));
        FakeSessionProcess process = launcher.awaitStarted();
        JsonNode open = JsonMappers.DEFAULT.readTree(process.awaitWritten());
        process.feed("{\"type\":\"opened\",\"id\":\"" + open.get("id").asText() + "\",\"orchestratorSessionId\":\"rec-1\"}");
        opening.get(5, TimeUnit.SECONDS);

        assertThat(launcher.specs.get(0).command()).containsExactly("node", "/opt/quring/sidecar/claude/dist/attach.js");
        assertThat(launcher.specs.get(0).env()).containsOnlyKeys("CLAUDE_CONFIG_DIR", "QUVI_SIDECAR_SOCKET",
                "QUVI_SIDECAR_CWD").containsEntry("CLAUDE_CONFIG_DIR", "/work/.orchestrator/claude")
                .containsEntry("QUVI_SIDECAR_CWD", "/work");
        // incident 2026-12-23 (#11807): the socket sat directly in /tmp, the sidecar's chmod of its directory was refused
        // there (the wall's /tmp is root's, the container runs as its user), and every Claude conversation failed to open.
        assertThat(Path.of(launcher.specs.get(0).env().get("QUVI_SIDECAR_SOCKET")).getParent())
                .as("the socket's directory is one the sidecar creates, not the shared /tmp").isNotEqualTo(Path.of("/tmp"))
                .startsWithRaw(Path.of("/tmp"));
        assertThat(open.path("cwd").asText()).isEqualTo("/work");
        assertThat(home.get().containerDir()).isEqualTo("/work/.orchestrator/claude");
    }

    @Test
    void onlyTheLoginFilesAndThisConversationsRecordGoInAndBack() throws Exception {
        Path account = Files.createDirectories(dir.resolve("account"));
        Files.writeString(account.resolve(".credentials.json"), "{}");
        Files.createDirectories(account.resolve("projects/-work"));
        Files.writeString(account.resolve("projects/-work/mine.jsonl"), "x");
        Files.writeString(account.resolve("projects/-work/theirs.jsonl"), "y");
        Files.createDirectories(account.resolve("projects/-work/mine"));
        Files.writeString(account.resolve("projects/-work/mine/sub.txt"), "z");
        ClaudeHome home = new ClaudeHome(account, () -> "mine");

        assertThat(home.filesIn()).containsExactlyInAnyOrder(".credentials.json", "projects/-work/mine.jsonl",
                "projects/-work/mine/sub.txt");
        assertThat(home.takesBack(".credentials.json")).isTrue();
        assertThat(home.takesBack("projects/-work/mine.jsonl")).isTrue();
        assertThat(home.takesBack("projects/-work/mine/sub.txt")).isTrue();
        assertThat(home.takesBack("projects/-work/theirs.jsonl")).isFalse();
        assertThat(home.takesBack("../outside")).isFalse();
        assertThat(home.takesBack("planted/evil.sh")).isFalse();
        assertThat(new ClaudeHome(account, () -> null).filesIn()).containsExactly(".credentials.json");
        assertThat(new ClaudeHome(account, () -> null).takesBack("projects/-work/mine.jsonl")).isFalse();
    }

    // The account is shared by many people's conversations: what the model's code writes here must not reach the next one.
    @Test
    void ofTheTopLevelOnlyTheCredentialFileComesBack() {
        ClaudeHome home = new ClaudeHome(dir, () -> "mine");

        assertThat(home.takesBack(".credentials.json")).isTrue();
        assertThat(List.of("settings.json", "settings.local.json", ".claude.json", "CLAUDE.md", "planted.sh")).noneMatch(home::takesBack);
    }

    @Test
    void aLongLivedTokenAccountHasNoDirectoryToCarry() throws Exception {
        ClaudeAdapter adapter = ClaudeAdapter.inWall(ClaudeSettings.DEFAULT, Clock.fixed(Instant.now(), ZoneOffset.UTC));
        OpenRequest withToken = new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE,
                request(executor(true), dir, false).workspace(),
                new McpEntry(URI.create("https://relay.internal:8443/mcp-relay"), () -> null),
                ClaudeCredentials.singleToken("sk-ant-oat-long"), SandboxTier.TIER_1, "owner-1");

        CompletableFuture<?> opening = CompletableFuture.supplyAsync(() -> adapter.open(withToken));
        FakeSessionProcess process = launcher.awaitStarted();
        JsonNode open = JsonMappers.DEFAULT.readTree(process.awaitWritten());
        process.feed("{\"type\":\"opened\",\"id\":\"" + open.get("id").asText() + "\",\"orchestratorSessionId\":\"rec-1\"}");
        opening.get(5, TimeUnit.SECONDS);

        assertThat(launcher.specs.get(0).env()).containsEntry("CLAUDE_CODE_OAUTH_TOKEN", "sk-ant-oat-long");
        assertThat(home.get().hostDir()).isNull();
        assertThat(List.of(launcher.specs.get(0).toString())).noneMatch(t -> t.contains("sk-ant-oat-long"));
    }
}
