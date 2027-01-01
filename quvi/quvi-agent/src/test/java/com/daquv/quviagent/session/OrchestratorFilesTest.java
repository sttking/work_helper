package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelayFace;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.InterpreterExecutor;
import com.daquv.quviagent.sandbox.NotBrought;
import com.daquv.quviagent.session.QuviDataSessionTestBase.FakeQuviData;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — in a conversation that has a workspace the relay also offers what only quring can do with files: WriteFile (the
 * formats and Data Endpoint rows the orchestrator cannot write) and the Canvas and app tools, and the product skill that
 * needs them is listed; before a tool that reads or writes the workspace runs, what the orchestrator wrote in its container is
 * brought in, and after it, what the tool wrote is sent back. A file an attached server's tool hands out, and a workspace file
 * sent to one, go the same way — in the owner's turn only. The text of an uploaded document is drawn before the uploads are sent
 * to the container, and a file no text could be drawn from is told once, ahead of the owner's words.
 *
 * Rule: AGH-I31, AGH-I37, SBX-I12, SBX-I16, SBX-I22, SBX-I28
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay"})
class OrchestratorFilesTest {

    private static final Path ROOT = tempRoot();
    static final List<String> SYNCED = new CopyOnWriteArrayList<>();
    static final List<NotBrought> LEFT_BEHIND = new CopyOnWriteArrayList<>();
    /** The workspace's files each time they were sent to the container. */
    static final List<List<String>> SENT = new CopyOnWriteArrayList<>();
    private static final FakeQuviData SERVER = FakeQuviData.start();
    private static final byte[] PICTURE = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    @DynamicPropertySource
    static void workspace(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.workspace.dir", ROOT::toString);
        registry.add("test.mcp-server.url", () -> SERVER.address().toString());
    }

    @AfterAll
    static void removeRoot() throws IOException {
        try (Stream<Path> all = Files.walk(ROOT)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        PersonMcpTokens testPersonMcpTokens() {
            return TestPeople.mcpTokens();
        }

        @Bean
        @Primary
        OrchestratorAdapters standingAdapters() {
            return new OrchestratorAdapters(List.of(new ScriptedOrchestrator("claude")), "claude", a -> true);
        }

        /** The interpreter, noting when the orchestrator's container is read from and written to. */
        @Bean
        @Primary
        Executor recordingExecutor(SessionWorkspaceService files) {
            Executor inner = new InterpreterExecutor(files);
            return new Executor() {
                public SandboxTier tier() {
                    return inner.tier();
                }

                public String shell() {
                    return inner.shell();
                }

                public boolean codeExecution() {
                    return inner.codeExecution();
                }

                public ExecResult run(ExecRequest request) throws IOException {
                    return inner.run(request);
                }

                public Optional<SessionProcessLauncher> launcher(String u, String c) {
                    return inner.launcher(u, c);
                }

                public List<NotBrought> syncOrchestrator(String u, String c) {
                    SYNCED.add("pull");
                    return LEFT_BEHIND;
                }

                public void prepareOrchestrator(String u, String c) {
                    SYNCED.add("push");
                    note(u, c);
                }

                public void placeUploads(String u, String c) {
                    note(u, c);
                }

                private void note(String u, String c) {
                    try {
                        SENT.add(files.list(u, c).stream().map(e -> e.name()).toList());
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                }

                public void discard(String u, String c) {
                    inner.discard(u, c);
                }
            };
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Relay relay;
    @Autowired
    private SessionStore store;
    @Autowired
    private SessionWorkspaceService files;

    @BeforeEach
    void ada() {
        ScriptedOrchestrator.reset();
        SYNCED.clear();
        SENT.clear();
        LEFT_BEHIND.clear();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
        SERVER.calls.clear();
        SERVER.reads.clear();
        SERVER.listed = List.of(
                FakeQuviData.tool("take_picture", null, true, FakeQuviData.object(Map.of(), List.of()), null),
                FakeQuviData.tool("accept_file", null, true, FakeQuviData.object(Map.of("content",
                        Map.of("type", "string", "contentEncoding", "base64")), List.of("content")), null));
        SERVER.answer = call -> call.tool().equals("take_picture")
                ? Map.of("content", List.of(Map.of("type", "resource_link", "uri", "fake://picture/1", "name", "home.png",
                        "mimeType", "image/png")))
                : FakeQuviData.text("got it");
        SERVER.resource = read -> Map.of("contents", List.of(Map.of("uri", read.uri(), "mimeType", "image/png",
                "blob", Base64.getEncoder().encodeToString(PICTURE))));
    }

    private JsonNode rpc(String token, String method, Map<String, Object> params) {
        return new RelayFace(relay).handle("Bearer " + token, JsonMappers.DEFAULT.valueToTree(
                Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params))).body();
    }

    @Test
    void theRelayOffersWriteFileAndTheCanvasAndTheCanvasReportsSkillIsListed() {
        List<String> offered = new ArrayList<>();
        List<String> told = new ArrayList<>();
        ScriptedOrchestrator.duringTurn = token -> {
            rpc(token.value(), "tools/list", Map.of()).path("result").path("tools")
                    .forEach(t -> offered.add(t.path("name").asText()));
            told.add(token.instructions());
        };
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "make a chart", null);

        assertThat(offered).contains("WriteFile", "OpenInCanvas", "LookAtCanvas", "LoadFromCanvas", "ControlCanvas", "Skill");
        assertThat(offered).doesNotContain("Bash");
        assertThat(told.get(0)).contains("Canvas Reports");
    }

    @Test
    void aToolThatTouchesTheWorkspaceReadsWhatTheContainerHasFirstAndSendsWhatItWroteBackAfter() {
        List<String> order = new ArrayList<>();
        ScriptedOrchestrator.duringTurn = token -> {
            rpc(token.value(), "tools/list", Map.of());
            SYNCED.clear();
            JsonNode called = rpc(token.value(), "tools/call", Map.of("name", "OpenInCanvas", "arguments",
                    Map.of("name", "missing.html")));
            order.addAll(SYNCED);
            order.add(called.path("result").path("content").get(0).path("text").asText());
        };
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "open it", null);

        assertThat(order.subList(0, 2)).as("pull, then the tool, then push").containsExactly("pull", "push");
        assertThat(order.get(2)).doesNotContain("TOOL_NOT_AVAILABLE");
    }

    // incident 2026-12-28 — the shell listed the file and the Canvas said there was none (#12739).
    @Test
    void aFileThatDidNotComeOutIsToldApartFromOneThatIsNotThere() throws Exception {
        LEFT_BEHIND.add(new NotBrought("outputs/guide.pdf", NotBrought.Reason.TOO_LARGE, 15_770_281, 10_485_760, "v1"));
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        // an earlier, smaller version is in the workspace: it is not what the model asks to show
        files.write("ada", id, "guide.pdf", new byte[] {1});
        for (String name : List.of("guide.pdf", "outputs/guide.pdf")) {
            List<String> told = new ArrayList<>();
            inTheTurn("OpenInCanvas", Map.of("name", name), told);

            sessions.say(id, "ada", "open it", null);

            assertThat(told.get(0)).contains("PRECONDITION_NOT_MET").contains("15.0 MB").contains("10.0 MB")
                    .doesNotContain("FILE_NOT_FOUND");
        }
        List<String> told = new ArrayList<>();
        inTheTurn("OpenInCanvas", Map.of("name", "other.pdf"), told);

        sessions.say(id, "ada", "open the other", null);

        assertThat(told.get(0)).contains("FILE_NOT_FOUND");
    }

    private void inTheTurn(String tool, Map<String, Object> arguments, List<String> told) {
        ScriptedOrchestrator.duringTurn = token -> {
            rpc(token.value(), "tools/list", Map.of());
            SYNCED.clear();
            told.add(rpc(token.value(), "tools/call", Map.of("name", tool, "arguments", arguments))
                    .path("result").path("content").get(0).path("text").asText());
            told.addAll(SYNCED);
        };
    }

    // incident 2026-12-26 — only the self-run loop's turns brought these files in (#12560).
    @Test
    void aFileAnAttachedServersToolHandsOutIsInTheWorkspaceAndSentToTheContainer() throws Exception {
        List<String> told = new ArrayList<>();
        inTheTurn("take_picture", Map.of(), told);
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "capture the home screen", null);

        assertThat(Files.readAllBytes(files.resolveOutput("ada", id, "home.png").orElseThrow())).isEqualTo(PICTURE);
        assertThat(told.get(0)).contains("outputs/home.png");
        assertThat(told.subList(1, told.size())).as("what the container has first, then the new file to it")
                .containsExactly("pull", "push");
    }

    @Test
    void aWorkspaceFileGoesToAnAttachedServersToolAsBytes() throws Exception {
        List<String> told = new ArrayList<>();
        inTheTurn("accept_file", Map.of("content", "workspace:home.png"), told);
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        files.put("ada", id, "home.png", PICTURE);

        sessions.say(id, "ada", "send it", null);

        assertThat(told).containsExactly("got it", "pull");
        assertThat(SERVER.calls).singleElement().satisfies(c -> assertThat(c.arguments().path("content").asText())
                .isEqualTo(Base64.getEncoder().encodeToString(PICTURE)));
    }

    @Test
    void anotherParticipantsTurnBringsNoFileIn() throws Exception {
        List<String> told = new ArrayList<>();
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        store.addPerson(id, "bob", "Bob");
        inTheTurn("take_picture", Map.of(), told);

        sessions.say(id, "bob", "@default capture the home screen", null);

        assertThat(told).singleElement().satisfies(t -> assertThat(t).contains("no workspace"));
        assertThat(SERVER.reads).isEmpty();
        assertThat(files.list("ada", id)).isEmpty();
    }

    // incident 2026-12-25 — a Claude Code or Codex turn kept no trace of the image sent with the message (#12407).
    @Test
    void theFilesSentWithAMessageAreKeptUnderItInTheRecord() throws Exception {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        files.put("ada", id, "image.png", new byte[] {1, 2, 3});

        sessions.say(id, "ada", "what is in this picture", null, List.of("image.png"));

        List<Entry.Attached> attached = List.of();
        for (int i = 0; i < 50 && attached.isEmpty(); i++) {
            attached = store.entries(id, "ada", null, 10).stream().map(SessionStore.StoredEntry::entry)
                    .filter(Entry.UserMessage.class::isInstance).map(Entry.UserMessage.class::cast)
                    .flatMap(m -> m.attachments().stream()).toList();
            Thread.sleep(100);
        }
        assertThat(attached).containsExactly(new Entry.Attached("image.png", 3L));
    }

    private static final byte[] MAIL = ("From: a@example.com\r\nSubject: plan\r\nMIME-Version: 1.0\r\n"
            + "Content-Type: multipart/mixed; boundary=b\r\n\r\n--b\r\nContent-Type: text/plain\r\n\r\nsee the file\r\n"
            + "--b\r\nContent-Type: text/csv\r\nContent-Disposition: attachment; filename=\"n.csv\"\r\n\r\n1,2\r\n--b--\r\n")
            .getBytes(StandardCharsets.UTF_8);

    @Test
    void theTextOfAnUploadIsDrawnBeforeTheUploadsAreSentToTheContainer() throws Exception {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        files.put("ada", id, "plan.eml", MAIL);

        sessions.say(id, "ada", "what does it say", null, List.of("plan.eml"));

        assertThat(SENT.get(0)).contains("plan.eml", "plan.eml.md", "plan.eml.n.csv");
        assertThat(ScriptedOrchestrator.SAID.get(0)).startsWith("what does it say");
    }

    @Test
    void aFileNoTextCouldBeDrawnFromIsToldOnceAheadOfTheOwnersWords_andIsNotKeptAsThem() throws Exception {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        store.addPerson(id, "bob", "Bob");
        files.put("ada", id, "broken.hwp", "not a document".getBytes(StandardCharsets.UTF_8));

        sessions.say(id, "bob", "@default hello", null);
        sessions.say(id, "ada", "@default read it", null);
        sessions.say(id, "ada", "@default and now", null);

        assertThat(ScriptedOrchestrator.SAID).hasSize(3);
        assertThat(ScriptedOrchestrator.SAID.get(0)).doesNotContain("broken.hwp");
        assertThat(ScriptedOrchestrator.SAID.get(1)).startsWith("[No text could be drawn").contains("\nbroken.hwp: ").contains("read it");
        assertThat(ScriptedOrchestrator.SAID.get(2)).doesNotContain("broken.hwp");
        assertThat(store.entries(id, "ada", null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.UserMessage.class::isInstance).map(e -> ((Entry.UserMessage) e).text()))
                .isNotEmpty().noneMatch(text -> text.contains("broken.hwp"));
    }

    @Test
    void theVersionAnOrchestratorsTurnChangedIsKept_onePerTurn_andOnlyTheFileIsItsResult() throws Exception {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        for (String text : List.of("v1", "v2")) {
            ScriptedOrchestrator.duringTurn = token -> {
                try {
                    files.write("ada", id, "plan.md", "half done".getBytes(StandardCharsets.UTF_8));
                    files.write("ada", id, "plan.md", text.getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            };
            sessions.say(id, "ada", "write " + text, null);
        }

        assertThat(files.list("ada", id)).extracting(e -> e.name())
                .containsExactly("outputs/earlier versions/plan (1).md", "outputs/plan.md");
        assertThat(Files.readString(files.resolve("ada", id, "outputs/earlier versions/plan (1).md").orElseThrow())).isEqualTo("v1");
        assertThat(store.entries(id, "ada", null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.File.class::isInstance).map(e -> ((Entry.File) e).name()))
                .isNotEmpty().allMatch("outputs/plan.md"::equals);
    }

    @Test
    void aNoteTheOrchestratorKeepsForItselfStaysButIsNotItsResult_untilItIsCopiedOut() throws Exception {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        for (Map<String, String> turn : List.of(Map.of("working-notes/TODO.md", "- [ ] a", "report.md", "asked for"),
                Map.of("working-notes/TODO.md", "- [x] a"), Map.of("TODO.md", "- [x] a"))) {
            ScriptedOrchestrator.duringTurn = token -> turn.forEach((name, text) -> {
                try {
                    files.write("ada", id, name, text.getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            sessions.say(id, "ada", "go on", null);
        }

        assertThat(store.entries(id, "ada", null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.File.class::isInstance).map(e -> ((Entry.File) e).name()))
                .containsExactly("outputs/report.md", "outputs/TODO.md");
        assertThat(Files.readString(files.resolve("ada", id, "outputs/working-notes/TODO.md").orElseThrow())).isEqualTo("- [x] a");
    }

    private static Path tempRoot() {
        try {
            return Files.createTempDirectory("quring-orch-files-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
