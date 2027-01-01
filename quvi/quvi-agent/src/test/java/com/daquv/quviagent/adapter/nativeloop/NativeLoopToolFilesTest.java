package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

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
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * invariant — a file moves between a tool server and the conversation's workspace only in the turn of the person who made
 * the conversation, and without passing the model. A file a tool hands out as a resource_link is read with that person's
 * own token and lands under outputs/; a workspace file is sent to a tool by a workspace:<path> written in an argument the
 * tool declares as base64, and the gate swaps it for the bytes on the way out. Another participant's turn neither brings
 * a file in nor sends one out, a file over the workspace limit is told to the person in one line, and no byte of a file
 * is in the model's text or in an audit line.
 *
 * Rule: SBX-I16
 */
class NativeLoopToolFilesTest {

    private static final String OWNER = "person:owner";
    private static final String GUEST = "person:guest";
    private static final String SESSION = "conv-files";
    private static final byte[] CONTENT = "region,sales\nEast,1\n".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path root;

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private SessionWorkspaceService files;
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of(FakeMcpServer.HANDOFF, FakeMcpServer.ACCEPT_FILE);
        mcp.resourceResults.put(FakeMcpServer.HANDOFF_URI, resource(CONTENT));
        files = SessionWorkspaceService.at(root, 1024, 7);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private static String resource(byte[] bytes) {
        return "{\"contents\":[{\"uri\":\"" + FakeMcpServer.HANDOFF_URI + "\",\"mimeType\":\"text/csv\",\"blob\":\""
                + Base64.getEncoder().encodeToString(bytes) + "\"}]}";
    }

    private ScriptedLlm open(ScriptedLlm llm) {
        Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-19T00:00:00Z")), audit::add);
        McpEntry entry = new McpEntry(mcp.address(), () -> "owner-token",
                person -> person.equals(OWNER) ? "owner-token" : "guest-token");
        Workspace workspace = new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), OWNER);
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay).open(new OpenRequest(SESSION,
                Optional.empty(), TurnSetup.NONE, workspace, entry, CredentialSource.none(), SandboxTier.TIER_0, OWNER));
        log = new EventLog();
        session.events().subscribe(log);
        return llm;
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private void run(String speaker) throws Exception {
        session.say(new UserInput("go", speaker));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    private List<OrchestratorEvent.Notice> notices() {
        return log.of(OrchestratorEvent.Notice.class);
    }

    @Test
    void aFileTheToolHandsOutLandsInTheOwnersWorkspaceReadWithTheOwnersToken() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("handoff").thenTool("c1", "handoff", Map.of()).thenText("done"));

        run(OWNER);

        assertThat(Files.readAllBytes(files.resolveOutput(OWNER, SESSION, "made.csv").orElseThrow())).isEqualTo(CONTENT);
        String toModel = ScriptedLlm.toolResults(llm.requests.get(2)).get(1);
        assertThat(toModel).contains("outputs/made.csv").doesNotContain("East,1");
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.File.class::isInstance).map(Entry.File.class::cast).map(Entry.File::name))
                .containsExactly("outputs/made.csv");
        assertThat(mcp.authorizations).isNotEmpty().allMatch("Bearer owner-token"::equals);
        assertThat(mcp.methods).contains("resources/read");
    }

    @Test
    void anotherParticipantsTurnBringsNothingInAndTheFileIsNotEvenRead() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("handoff").thenTool("c1", "handoff", Map.of()).thenText("done"));

        run(GUEST);

        assertThat(mcp.methods).doesNotContain("resources/read");
        assertThat(files.list(OWNER, SESSION)).isEmpty();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("no workspace");
        assertThat(notices()).extracting(OrchestratorEvent.Notice::level).contains("warn");
    }

    @Test
    void aFileOverTheWorkspaceLimitIsToldToThePersonInOneLineAndNothingIsKept() throws Exception {
        mcp.resourceResults.put(FakeMcpServer.HANDOFF_URI, resource(new byte[2048]));
        open(llm().thenLoad("handoff").thenTool("c1", "handoff", Map.of()).thenText("done"));

        run(OWNER);

        assertThat(files.list(OWNER, SESSION)).isEmpty();
        assertThat(notices()).singleElement().satisfies(n -> assertThat(n.message()).contains("made.csv")
                .contains("too large").doesNotContain("\n"));
    }

    @Test
    void aWorkspaceFileReachesTheToolAsBytesWrittenByTheGateAndTheModelNeverCarriesThem() throws Exception {
        files.put(OWNER, SESSION, "report.csv", CONTENT);
        ScriptedLlm llm = open(llm().thenLoad("accept_file")
                .thenTool("c1", "accept_file", Map.of("content", "workspace:report.csv")).thenText("done"));

        run(OWNER);

        assertThat(mcp.calls).singleElement().satisfies(c -> assertThat(c.arguments())
                .isEqualTo(Map.of("content", Base64.getEncoder().encodeToString(CONTENT))));
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).doesNotContain(Base64.getEncoder().encodeToString(CONTENT));
        assertThat(audit).filteredOn(a -> a.tool() != null && a.tool().equals("accept_file")
                && a.action() == AuditEntry.Action.TOOL_CALL).singleElement()
                .satisfies(a -> assertThat(a.argBytes()).isLessThan(CONTENT.length + 40)
                        .isEqualTo("{\"content\":\"workspace:report.csv\"}".length()));
    }

    @Test
    void aWorkspaceReferenceInAnotherParticipantsTurnIsRefusedAndTheServerIsNotCalled() throws Exception {
        files.put(OWNER, SESSION, "report.csv", CONTENT);
        ScriptedLlm llm = open(llm().thenLoad("accept_file")
                .thenTool("c1", "accept_file", Map.of("content", "workspace:report.csv")).thenText("done"));

        run(GUEST);

        assertThat(mcp.calls).isEmpty();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("INVALID_ARGUMENT")
                .contains("no workspace");
    }

    @Test
    void aReferenceToAFileThatIsNotThereIsRefusedWithoutCallingTheServer() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("accept_file")
                .thenTool("c1", "accept_file", Map.of("content", "workspace:missing.csv")).thenText("done"));

        run(OWNER);

        assertThat(mcp.calls).isEmpty();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("No such workspace file");
    }
}
