package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.InterpreterExecutor;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * boundary — 작업 공간 도구({@code Bash}·{@code WriteFile})가 자체 루프의 도구 목록에 서고, 쓴 파일이 턴 끝에 {@code file}
 * 항목으로 나온다. 도구는 작업 공간이 켜진 세션에만 보이고, 모델이 쓴 csv 는 수식으로 읽히지 않게 지켜진다.
 */
class NativeLoopWorkspaceToolsTest {

    private static final String USER = "user-1";
    private static final String SESSION = "conv-ws";

    @TempDir
    Path root;

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private SessionWorkspaceService files;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        files = SessionWorkspaceService.at(root, 5 * 1024 * 1024, 7);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private ScriptedLlm open(ScriptedLlm llm, Workspace workspace) {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT).open(new OpenRequest(SESSION,
                Optional.empty(), TurnSetup.NONE, workspace, new McpEntry(mcp.address(), () -> "tok"),
                CredentialSource.none(), SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        return llm;
    }

    private Workspace workspace() {
        return new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), USER);
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private OrchestratorEvent.WorkflowCompleted run(String text) throws Exception {
        session.say(new UserInput(text));
        return (OrchestratorEvent.WorkflowCompleted) log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    private List<Entry.File> madeFiles() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.File.class::isInstance).map(Entry.File.class::cast).toList();
    }

    @Test
    void theWorkspaceToolsAreOfferedOnlyWhereAWorkspaceIsOn() throws Exception {
        ScriptedLlm without = open(llm().thenText("hi"), Workspace.none());
        run("hello");
        assertThat(ScriptedLlm.linkedTools(without.requests.get(0))).doesNotContain("Bash", "WriteFile");
        session.close();

        ScriptedLlm with = open(llm().thenText("hi"), workspace());
        run("hello");
        // quvi 처럼 이름만 서고 LoadTools 로 펼친다 — 정의째 실린 것이 아니라 붙어 있는 것을 본다.
        assertThat(ScriptedLlm.linkedTools(with.requests.get(0))).contains("Bash", "WriteFile");
    }

    @Test
    void theConversationsRemoteDirectoriesAreToldInTheSystemPromptOnlyWhereTheShellCarriesTheirCommands() throws Exception {
        String block = "원격 서버 (remote servers): … web1 = acme:/srv/acme (customer server) …";
        InterpreterExecutor shell = new InterpreterExecutor(files);
        Executor withDoor = new Executor() {
            @Override
            public SandboxTier tier() {
                return shell.tier();
            }

            @Override
            public String shell() {
                return shell.shell();
            }

            @Override
            public boolean codeExecution() {
                return false;
            }

            @Override
            public ExecResult run(ExecRequest request) throws IOException {
                return shell.run(request);
            }

            @Override
            public Optional<SessionProcessLauncher> launcher(String userId, String sessionId) {
                return Optional.empty();
            }

            @Override
            public String remoteDirsPrompt(String ownerId, String sessionId) {
                return USER.equals(ownerId) && SESSION.equals(sessionId) ? block : null;
            }

            @Override
            public void discard(String userId, String sessionId) {
            }
        };

        ScriptedLlm told = open(llm().thenText("hi"), new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), USER, withDoor));
        run("hello");
        assertThat(told.requests.get(0).getSystemPrompt()).contains(block);
        session.close();

        ScriptedLlm none = open(llm().thenText("hi"), workspace());
        run("hello");
        assertThat(none.requests.get(0).getSystemPrompt()).doesNotContain("원격 서버");
    }

    @Test
    void theVersionATurnChangedIsKept_andOnlyTheFileIsItsResult() throws Exception {
        open(llm().thenLoad("Bash")
                .thenTool("c1", "Bash", Map.of("command", "echo v1 > outputs/plan.md")).thenText("made")
                .thenTool("c2", "Bash", Map.of("command", "echo half done > outputs/plan.md"))
                .thenTool("c3", "Bash", Map.of("command", "echo v2 > outputs/plan.md")).thenText("changed"), workspace());
        String first = run("write a plan").workflowId();
        session.say(new UserInput("change it"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && !c.workflowId().equals(first));

        assertThat(files.list(USER, SESSION)).extracting(e -> e.name())
                .containsExactly("outputs/earlier versions/plan (1).md", "outputs/plan.md");
        assertThat(Files.readString(files.resolveOutput(USER, SESSION, "earlier versions/plan (1).md").orElseThrow()))
                .isEqualTo("v1\n");
        assertThat(madeFiles()).extracting(Entry.File::name).containsExactly("outputs/plan.md", "outputs/plan.md");
    }

    @Test
    void aNoteTheAgentKeepsForItselfIsToldToTheModelButIsNotAResult_untilItIsCopiedOut() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("Bash")
                .thenTool("c1", "Bash", Map.of("command", "mkdir -p outputs/working-notes; echo '- [ ] a' > outputs/working-notes/TODO.md; "
                        + "echo asked > outputs/report.md")).thenText("noted")
                .thenTool("c2", "Bash", Map.of("command", "cp outputs/working-notes/TODO.md outputs/TODO.md")).thenText("here"), workspace());
        String first = run("keep a to-do list").workflowId();

        assertThat(madeFiles()).extracting(Entry.File::name).containsExactly("outputs/report.md");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("outputs/working-notes/TODO.md");

        session.say(new UserInput("give me the list"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && !c.workflowId().equals(first));
        assertThat(madeFiles()).extracting(Entry.File::name).containsExactly("outputs/report.md", "outputs/TODO.md");
        assertThat(files.resolveOutput(USER, SESSION, "working-notes/TODO.md")).isPresent();
    }

    @Test
    void aCsvWrittenByTheShellIsGuardedAndAnnouncedAsAFileWhenTheWorkflowEnds() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("Bash")
                .thenTool("c1", "Bash", Map.of("command",
                        "printf 'name,formula\\nrow,=1+1\\n' > outputs/report.csv"))
                .then(req -> LlmResponse.ofText(
                        "saved: " + ScriptedLlm.toolResults(req).get(0), "raw")), workspace());

        OrchestratorEvent.WorkflowCompleted completed = run("write a report");

        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        byte[] bytes = Files.readAllBytes(files.resolveOutput(USER, SESSION, "report.csv").orElseThrow());
        String text = new String(bytes, StandardCharsets.UTF_8);
        assertThat(bytes).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        assertThat(text).contains("'=1+1").doesNotContain(",=1+1");
        assertThat(madeFiles()).singleElement().satisfies(f -> assertThat(f.name()).isEqualTo("outputs/report.csv"));
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("\"changed\"")
                .contains("outputs/report.csv");
    }

    @Test
    void aShellReadsWhatThePersonUploadedAndCannotWriteOutsideOutputs() throws Exception {
        files.put(USER, SESSION, "codes.csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
        ScriptedLlm llm = open(llm().thenLoad("Bash")
                .thenTool("c1", "Bash", Map.of("command", "cat codes.csv; echo x > codes.csv"))
                .thenText("done"), workspace());

        run("read my file");

        String result = ScriptedLlm.toolResults(llm.requests.get(2)).get(1);
        assertThat(result).contains("a,b").contains("1,2");
        assertThat(new String(Files.readAllBytes(files.resolve(USER, SESSION, "codes.csv").orElseThrow()),
                StandardCharsets.UTF_8)).isEqualTo("a,b\n1,2\n");
        assertThat(madeFiles()).isEmpty();
    }

    @Test
    void writeFileMakesAnXlsxFromSheetsAndRefusesATextFileAndAPathOutsideOutputs() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("WriteFile")
                .then(req -> LlmResponse.ofToolCalls(List.of(
                        call("w1", Map.of("name", "sales.xlsx", "sheets", List.of(Map.of("name", "Q1",
                                "columns", List.of("region", "amount"),
                                "rows", List.of(List.of("east", 10), List.of("west", 20)))))),
                        call("w2", Map.of("name", "notes.md", "blocks", List.of())),
                        call("w3", Map.of("name", "../escape.xlsx", "sheets", List.of(Map.of("rows", List.of()))))),
                        null, "raw"))
                .thenText("done"), workspace());

        run("make a workbook");

        List<String> results = ScriptedLlm.toolResults(llm.requests.get(2)).subList(1, 4);
        assertThat(results.get(0)).contains("\"success\":true").contains("outputs/sales.xlsx");
        assertThat(results.get(1)).startsWith("{\"success\":false").contains("Bash");
        assertThat(results.get(2)).startsWith("{\"success\":false");
        assertThat(files.resolveOutput(USER, SESSION, "sales.xlsx")).isPresent();
        assertThat(files.list(USER, SESSION)).extracting(e -> e.name()).containsExactly("outputs/sales.xlsx");
        assertThat(madeFiles()).singleElement().satisfies(f -> {
            assertThat(f.name()).isEqualTo("outputs/sales.xlsx");
            assertThat(f.sizeBytes()).isPositive();
        });
    }

    @Test
    void writeFileOffersPlacementsAndEndpointsOnlyWhereTheDataServerGivesTheToolsTheyNeed() throws Exception {
        ScriptedLlm none = open(llm().thenLoad("WriteFile").thenText("hi"), workspace());
        run("hello");
        assertThat(writeFileProperties(none)).doesNotContainKeys("placements", "endpoints", "limit");
        session.close();

        mcp.advertised = List.of("lookup", FakeMcpServer.PAGE);
        ScriptedLlm pages = open(llm().thenLoad("WriteFile").thenText("hi"), workspace());
        run("hello");
        assertThat(writeFileProperties(pages)).containsKey("placements").doesNotContainKeys("endpoints", "limit");
        session.close();

        mcp.advertised = List.of("lookup", FakeMcpServer.ROWS);
        ScriptedLlm callOnly = open(llm().thenLoad("WriteFile").thenText("hi"), workspace());
        run("hello");
        assertThat(writeFileProperties(callOnly)).as("바꾸는 endpoint 를 가려낼 목록이 없다")
                .doesNotContainKeys("placements", "endpoints", "limit");
        session.close();

        mcp.advertised = List.of("lookup", FakeMcpServer.ROWS, FakeMcpServer.LIST);
        ScriptedLlm endpoints = open(llm().thenLoad("WriteFile").thenText("hi"), workspace());
        run("hello");
        assertThat(writeFileProperties(endpoints)).containsKeys("endpoints", "limit").doesNotContainKey("placements");
        session.close();

        mcp.advertised = List.of("lookup", FakeMcpServer.PAGE, FakeMcpServer.ROWS, FakeMcpServer.LIST);
        ScriptedLlm both = open(llm().thenLoad("WriteFile").thenText("hi"), workspace());
        run("hello");
        assertThat(writeFileProperties(both)).containsKeys("placements", "endpoints", "limit");
    }

    @Test
    void endpointRowsGoFromTheDataServerIntoThePageAsThePersonWithoutPassingThroughTheModel() throws Exception {
        mcp.advertised = List.of(FakeMcpServer.ROWS, FakeMcpServer.LIST);
        mcp.endpointRows = Map.of("endpointId", "ep-1", "columns", List.of(Map.of("name", "region", "type", "VARCHAR")),
                "rowCount", 1, "truncated", false, "rows", List.of(Map.of("region", "east")));
        ScriptedLlm llm = open(llm().thenLoad("Bash", "WriteFile")
                .thenTool("c1", "Bash", Map.of("command", "printf '<html><head></head><body>x</body></html>' > outputs/p.html"))
                .then(req -> LlmResponse.ofToolCalls(List.of(call("w1", Map.of("name", "p.html", "endpoints", List.of("ep-1")))),
                        null, "raw"))
                .thenText("done"), workspace());

        run("draw a page");

        String page = Files.readString(files.resolveOutput(USER, SESSION, "p.html").orElseThrow());
        assertThat(page).contains("window.quvi=Object.assign(window.quvi||{},{endpoints:{\"ep-1\":{")
                .contains("\"rows\":[{\"region\":\"east\"}]");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(3)).get(2)).contains("\"success\":true").contains("\"rowCount\":1")
                .doesNotContain("east");
        assertThat(mcp.calls).anySatisfy(c -> {
            assertThat(c.tool()).isEqualTo(FakeMcpServer.ROWS);
            assertThat(c.arguments()).containsEntry("endpointId", "ep-1");
            assertThat(c.authorization()).contains("tok");
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> writeFileProperties(ScriptedLlm llm) {
        // WriteFile 은 미뤄진 도구다 — LoadTools 로 펼친 다음 요청에서 정의째 실린다.
        return llm.requests.get(1).getTools().stream().filter(t -> "WriteFile".equals(t.getName())).findFirst()
                .map(t -> (Map<String, Object>) t.getParameters().get("properties")).orElseThrow();
    }

    private static ToolCall call(String id, Map<String, Object> args) {
        return ToolCall.builder().id(id).name("WriteFile").arguments(args).build();
    }
}
