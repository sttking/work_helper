package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * invariant — in quring's own loop, too, the MCP Server the conversation's maker registered for themselves is called only in
 * their turns: another participant's turn runs without it and sends it nothing, and the maker's call of a tool that does not
 * say it only reads waits for their press. quring's own file tools never call it in place of the data server.
 *
 * Rule: MSV-I6 · MSV-I22
 */
class PersonalServerTurnTest {

    private static final String OWNER = "person:owner";
    private static final String GUEST = "person:guest";

    @TempDir
    Path root;

    private FakeMcpServer everybodys;
    private FakeMcpServer own;
    private Relay relay;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        everybodys = new FakeMcpServer();
        everybodys.advertised = List.of("lookup");
        own = new FakeMcpServer();
        own.advertised = List.of("lookup");
        relay = new Relay(new RelaySettings(100_000, Duration.ofMinutes(30), Duration.ofHours(1), Duration.ofMillis(20)),
                new TestClock(Instant.parse("2026-12-31T00:00:00Z")), AuditLog.none());
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        everybodys.close();
        own.close();
    }

    private void open(ScriptedLlm llm) {
        open(llm, Workspace.none());
    }

    private void open(ScriptedLlm llm, Workspace workspace) {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay).open(new OpenRequest("conv-1", Optional.empty(),
                TurnSetup.NONE, workspace, List.of(
                        new McpEntry("data", everybodys.address(), () -> "owner-token", p -> () -> p + "-token"),
                        new McpEntry("my_notes", own.address(), () -> "own-key", null, null, null, OWNER)),
                CredentialSource.none(), SandboxTier.TIER_0, OWNER, null));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private OrchestratorEvent.WorkflowCompleted finish() throws InterruptedException {
        return (OrchestratorEvent.WorkflowCompleted) log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    @Test
    void theMakersCallWaitsForTheirPressAndGoesWithTheirKey() throws Exception {
        open(new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenLoad("my_notes__lookup")
                .thenTool("c1", "my_notes__lookup", Map.of("q", "a")).thenText("done"));

        session.say(new UserInput("look it up", OWNER));
        Entry.Confirmation card = (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) log.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation)).entry();
        assertThat(own.calls).isEmpty();
        relay.decide(card.id(), Decision.APPROVE, OWNER);

        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(own.calls).extracting(FakeMcpServer.Call::tool).containsExactly("lookup");
        assertThat(own.authorizations).isNotEmpty().allMatch("Bearer own-key"::equals);
        assertThat(everybodys.authorizations).noneMatch(a -> a.contains("own-key"));
    }

    @Test
    void theToolOfTheServerForEverybodyKeepsItsNameAndAsksNothing() throws Exception {
        open(new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenLoad("lookup")
                .thenTool("c1", "lookup", Map.of("q", "a")).thenText("done"));

        session.say(new UserInput("look it up", OWNER));

        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(everybodys.calls).extracting(FakeMcpServer.Call::tool).containsExactly("lookup");
        assertThat(own.calls).isEmpty();
    }

    @Test
    void theFileToolsDoNotTakeItsToolsForTheDataServers() throws Exception {
        own.advertised = List.of(FakeMcpServer.PAGE, FakeMcpServer.ROWS, FakeMcpServer.LIST);
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 1 << 20, 7);
        files.write(OWNER, "conv-1", "a.html", "<html><head></head></html>".getBytes(StandardCharsets.UTF_8));
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenLoad("WriteFile", "SaveResultToFile")
                .thenTool("c1", "SaveResultToFile", Map.of("workflowId", "wf-q", "index", 0, "name", "a.csv"))
                .thenTool("c2", "WriteFile", Map.of("name", "a.html", "endpoints", List.of("q1"))).thenText("cannot");
        open(llm, new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), OWNER));

        session.say(new UserInput("save it", OWNER));

        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(own.calls).as("nothing was called without the maker's press").isEmpty();
        assertThat(ScriptedLlm.linkedTools(llm.requests.get(0))).contains("my_notes__" + FakeMcpServer.PAGE)
                .doesNotContain("SaveResultToFile");
    }

    @Test
    void anotherParticipantsTurnRunsWithoutIt() throws Exception {
        open(new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenTool("c1", "my_notes__lookup", Map.of("q", "a")).thenText("done"));

        session.say(new UserInput("look it up", GUEST));

        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(own.methods).as("nothing of the guest's turn reached it").isEmpty();
        assertThat(own.authorizations).isEmpty();
    }
}
