package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.tool.SaveToolResultTool;
import com.daquv.quviagent.toolscreen.TurnToolScreens;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * boundary — 자체 루프가 quvi-data 에서 옮겨 온 도구(UpdatePlan·SaveResultToFile·Canvas)와 이어 물을 질문을 내는 자리. 결과 표 저장은
 * quvi-data 가 결과 쪽을 낼 때만 도구 목록에 서고, Canvas 를 보는 호출은 사람의 화면이 같은 턴에 답하거나 시간이 지나야 끝난다.
 */
class NativeLoopPlanCanvasTest {

    private static final String USER = "user-1";
    private static final String SESSION = "conv-plan";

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

    private ScriptedLlm open(ScriptedLlm llm, Workspace workspace, NativeLoopSettings settings) {
        session = new NativeLoopAdapter(llm, settings).open(new OpenRequest(SESSION, Optional.empty(),
                TurnSetup.NONE, workspace, new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(),
                SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        return llm;
    }

    private ScriptedLlm open(ScriptedLlm llm, Workspace workspace) {
        return open(llm, workspace, NativeLoopSettings.DEFAULT);
    }

    private Workspace workspace() {
        return new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), USER);
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private void run(String text) throws Exception {
        int done = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
        session.say(new UserInput(text));
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() > done);
    }

    private <T extends Entry> List<T> completed(Class<T> type) {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(type::isInstance).map(type::cast).toList();
    }

    @Test
    void saveResultToFileIsOfferedOnlyWhenTheDataServerGivesResultPagesAndAWorkspaceIsOn() throws Exception {
        ScriptedLlm noDataTool = open(llm().thenText("hi"), workspace());
        run("hello");
        // 이름만 서는 도구(quvi 처럼 LoadTools 로 펼친다)까지 붙어 있는 것으로 본다.
        assertThat(ScriptedLlm.linkedTools(noDataTool.requests.get(0)))
                .doesNotContain("SaveResultToFile").contains("UpdatePlan", "OpenInCanvas", "LookAtCanvas");
        session.close();

        mcp.advertised = List.of("lookup", FakeMcpServer.PAGE);
        ScriptedLlm noWorkspace = open(llm().thenText("hi"), Workspace.none());
        run("hello");
        assertThat(ScriptedLlm.linkedTools(noWorkspace.requests.get(0)))
                .doesNotContain("SaveResultToFile", "OpenInCanvas").contains("UpdatePlan");
        session.close();

        ScriptedLlm both = open(llm().thenText("hi"), workspace());
        run("hello");
        assertThat(ScriptedLlm.linkedTools(both.requests.get(0))).contains("SaveResultToFile");
    }

    @Test
    void saveToolResultIsOfferedOnlyToAPersonWhoMayMakeToolScreensAndWithAWorkspace() throws Exception {
        TurnToolScreens screens = mock(TurnToolScreens.class);
        when(screens.saver(any(), any(), any(), any(), any(), any())).thenReturn(
                new SaveToolResultTool(null, Map.of(), files, USER, SESSION));
        assertThat(offeredWith(screens, workspace())).doesNotContain(SaveToolResultTool.NAME);
        when(screens.makes(any())).thenReturn(true);
        assertThat(offeredWith(screens, Workspace.none())).doesNotContain(SaveToolResultTool.NAME);
        assertThat(offeredWith(screens, workspace())).contains(SaveToolResultTool.NAME);
    }

    private Collection<String> offeredWith(TurnToolScreens screens, Workspace workspace) throws Exception {
        ScriptedLlm llm = llm().thenText("hi");
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT).withToolScreens(screens).open(new OpenRequest(SESSION,
                Optional.empty(), TurnSetup.NONE, workspace, new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(),
                SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        run("hello");
        Collection<String> offered = ScriptedLlm.linkedTools(llm.requests.get(0));
        session.close();
        return offered;
    }

    @Test
    void savedRowsKeepTheirDecimalsAndAFormulaLikeTextIsGuarded() throws Exception {
        mcp.advertised = List.of(FakeMcpServer.PAGE);
        mcp.resultPage = Map.of("workflowId", "wf-q", "index", 0,
                "columns", List.of(Map.of("name", "region", "label", "Region"), Map.of("name", "amount", "label", "")),
                "rows", List.of(List.of("=cmd()", new BigDecimal("12345678901234567890.10")),
                        List.of("west", new BigDecimal("300.00"))),
                "hasMore", false);
        ScriptedLlm llm = open(llm().thenLoad("SaveResultToFile").thenTool("c1", "SaveResultToFile",
                Map.of("workflowId", "wf-q", "index", 0, "name", "sales.csv")).thenText("saved"), workspace());

        run("save it");

        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("\"success\":true")
                .contains("outputs/sales.csv").contains("\"rows\":2");
        byte[] bytes = Files.readAllBytes(files.resolveOutput(USER, SESSION, "sales.csv").orElseThrow());
        assertThat(bytes).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        assertThat(new String(bytes, StandardCharsets.UTF_8))
                .contains("Region,amount\r\n'=cmd(),12345678901234567890.10\r\nwest,300.00\r\n");
        assertThat(mcp.calls).anySatisfy(c -> {
            assertThat(c.tool()).isEqualTo(FakeMcpServer.PAGE);
            assertThat(c.arguments()).containsEntry("workflowId", "wf-q").containsEntry("index", 0)
                    .containsEntry("limit", NativeLoopSettings.DEFAULT_SAVE_RESULT_MAX_ROWS + 1);
        });
    }

    @Test
    void aRefusalTheDataServerMarksAsWantingAnInquiryPurposeReachesTheModelAsAPrecondition() throws Exception {
        mcp.advertised = List.of(FakeMcpServer.PAGE);
        mcp.resultPageRefusal = "INQUIRY_PURPOSE_REQUIRED";
        ScriptedLlm llm = open(llm().thenLoad("SaveResultToFile").thenTool("c1", "SaveResultToFile",
                Map.of("workflowId", "wf-q", "index", 0, "name", "sales.csv")).thenText("cannot"), workspace());

        run("save it");

        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("PRECONDITION_NOT_MET")
                .contains("inquiry purpose").doesNotContain("AskData answer of this conversation");
        assertThat(files.resolveOutput(USER, SESSION, "sales.csv")).isEmpty();
    }

    // 목적을 고르라는 거절은 도구 호출의 분류로 남는다 — 사람의 화면이 그것을 읽고 목적 창을 연다.
    @Test
    void aDataCallRefusedForWantOfAnInquiryPurposeCarriesThatCodeOnTheToolCall() throws Exception {
        mcp.advertised = List.of(FakeMcpServer.PAGE);
        mcp.resultPageRefusal = "INQUIRY_PURPOSE_REQUIRED";
        open(llm().thenLoad(FakeMcpServer.PAGE)
                .thenTool("c1", FakeMcpServer.PAGE, Map.of("workflowId", "wf-q", "index", 0))
                .thenText("cannot"), workspace());

        run("show the rows");

        assertThat(completed(Entry.ToolCall.class)).filteredOn(c -> FakeMcpServer.PAGE.equals(c.name())).singleElement()
                .satisfies(c -> {
                    assertThat(c.errorCode()).isEqualTo("INQUIRY_PURPOSE_REQUIRED");
                    assertThat(c.state()).isEqualTo("failed");
                });
    }

    @Test
    void aPlanWithTwoStepsInProgressIsRefusedAndAnAcceptedOneIsShownAndCarriedIntoTheNextTurn() throws Exception {
        ScriptedLlm llm = open(llm().thenLoad("UpdatePlan")
                .thenTool("p1", "UpdatePlan", Map.of("todos", List.of(
                        Map.of("content", "read", "status", "in_progress"),
                        Map.of("content", "write", "status", "in_progress"))))
                .thenTool("p2", "UpdatePlan", Map.of("todos", List.of(
                        Map.of("content", "read sales", "status", "completed"),
                        Map.of("content", "write the page", "status", "in_progress"))))
                .thenText("half done")
                .thenText("continuing"), Workspace.none());

        run("make a page");

        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("INVALID_ARGUMENT")
                .contains("in_progress");
        String workflowId = log.of(OrchestratorEvent.WorkflowStarted.class).get(0).workflowId();
        assertThat(completed(Entry.Plan.class)).singleElement().satisfies(plan -> {
            assertThat(plan.id()).isEqualTo("plan-" + workflowId);
            assertThat(plan.todos()).extracting(Entry.Todo::content).containsExactly("read sales", "write the page");
        });

        assertThat(ScriptedLlm.lastUserText(llm.requests.get(3))).as("a plan written in this turn leaves its prompt as it was")
                .isEqualTo("make a page");

        run("go on");

        assertThat(llm.requests.get(4).getSystemPrompt()).doesNotContain("Work plan");
        assertThat(ScriptedLlm.lastUserText(llm.requests.get(4))).isEqualTo("This is the work plan made earlier in this "
                + "conversation. Do not redo finished steps; carry on and keep it current with UpdatePlan.\n"
                + "- [done] read sales\n- [in progress] write the page\n\ngo on");
    }

    @Test
    void aLookWaitsForThePersonsScreenAndKeepsOnlyTheFieldsItKnows() throws Exception {
        files.write(USER, SESSION, "report/index.html",
                "<html><link rel=\"stylesheet\" href=\"style.css\"><h1>Sales</h1></html>".getBytes(StandardCharsets.UTF_8));
        files.write(USER, SESSION, "report/style.css", "h1{color:red}".getBytes(StandardCharsets.UTF_8));
        ScriptedLlm llm = open(llm().thenLoad("OpenInCanvas", "LookAtCanvas")
                .thenTool("o1", "OpenInCanvas", Map.of("name", "outputs/report/index.html"))
                .thenTool("l1", "LookAtCanvas", Map.of("actions", List.of(Map.of("scroll", Map.of("dy", 600)))))
                .thenText("looked"), workspace());

        session.say(new UserInput("show the page"));
        Entry.CanvasLook tabs = asked("tabs");
        session.answer(tabs.id(), Answer.ofText("{\"ok\":true,\"shape\":{\"open\":true,\"tabs\":["
                + "{\"name\":\"outputs/report/index.html\",\"shown\":true}]}}"));
        Entry.CanvasLook look = asked("look");
        assertThat(look.actions()).containsExactly(Map.of("scroll", Map.of("dy", 600.0)));
        session.answer(look.id(), Answer.ofText("{\"ok\":true,\"shape\":{\"elements\":[{\"role\":\"heading\","
                + "\"text\":\"Sales\",\"box\":[0,0,100,20]}],\"problems\":[],\"script\":\"alert(1)\"}}"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);

        List<String> results = ScriptedLlm.toolResults(llm.requests.get(3)).subList(1, 3);
        assertThat(results.get(0)).contains("\"sent\":true").contains("\"fileCount\":2").contains("\"inFront\":true");
        assertThat(results.get(1)).contains("\"looked\":\"canvas\"").contains("Sales").contains("heading")
                .doesNotContain("alert(1)");
        assertThat(completed(Entry.Canvas.class)).singleElement()
                .satisfies(c -> assertThat(c.name()).isEqualTo("outputs/report/index.html"));
        assertThat(completed(Entry.CanvasLook.class)).extracting(Entry.CanvasLook::id).containsExactly(tabs.id(), look.id());
    }

    private Entry.CanvasLook asked(String mode) throws Exception {
        return (Entry.CanvasLook) ((OrchestratorEvent.EntryStarted) log.await(e -> e instanceof OrchestratorEvent.EntryStarted s
                && s.entry() instanceof Entry.CanvasLook l && mode.equals(l.mode()))).entry();
    }

    @Test
    void aScreenThatDoesNotAnswerInTimeEndsTheCallAndAReasonIsAFixedSentence() throws Exception {
        files.write(USER, SESSION, "page.html", "<h1>x</h1>".getBytes(StandardCharsets.UTF_8));
        ScriptedLlm llm = open(llm().thenLoad("LookAtCanvas")
                .thenTool("l1", "LookAtCanvas", Map.of("name", "page.html"))
                .thenTool("l2", "LookAtCanvas", Map.of())
                .thenText("done"), workspace(), NativeLoopSettings.DEFAULT.withTurnOptions(100, 300, 300, false));

        run("look");

        List<String> results = ScriptedLlm.toolResults(llm.requests.get(3)).subList(1, 3);
        assertThat(results.get(0)).contains("SCREEN_DID_NOT_ANSWER");
        assertThat(results.get(1)).contains("SCREEN_DID_NOT_ANSWER");
    }

    @Test
    void aCompletedTurnCompletesFirstAndEmitsUpToThreeFollowUpsAsynchronously() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        ScriptedLlm llm = open(llm()
                .thenText("Sales were 10.")
                .then(req -> {
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return LlmResponse.ofText("```json\n[\"Show last year\", 5, \" \", \"Compare regions\", \"x\", "
                            + "\"y\"]\n```", "raw");
                }), Workspace.none(),
                NativeLoopSettings.DEFAULT.withTurnOptions(100, 300, 300, true));

        run("how were sales?");

        assertThat(completed(Entry.FollowUps.class)).isEmpty();
        release.countDown();
        OrchestratorEvent.EntryCompleted followUpEvent = (OrchestratorEvent.EntryCompleted) log.await(e ->
                e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.FollowUps);

        assertThat(llm.requests.get(1).getTools()).isNullOrEmpty();
        assertThat(llm.requests.get(1).getMessages().get(0).getContent()).contains("how were sales?")
                .contains("Sales were 10.");
        assertThat(completed(Entry.FollowUps.class)).singleElement().satisfies(f ->
                assertThat(f.questions()).containsExactly("Show last year", "Compare regions", "x"));
        int followUps = indexOf(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.FollowUps);
        int done = indexOf(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
        assertThat(followUps).isGreaterThan(done);
        assertThat(followUpEvent.workflowId()).isEqualTo(log.of(OrchestratorEvent.WorkflowCompleted.class).get(0).workflowId());
    }

    @Test
    void styleSamplesAreTheAskersOwnWordsAndNeverTheSummaryOrToolRecordTheModelReceives() throws Exception {
        ScriptedLlm llm = llm().thenText("First answer.").thenText("[]").thenText("Second answer.").thenText("[]");
        List<LlmMessage> restored = List.of(LlmMessage.user(ContextCompactor.SUMMARY_HEAD + "folded talk"),
                LlmMessage.assistant(ContextCompactor.SUMMARY_ACK),
                LlmMessage.user("[Record of the tool work done for the request above. It is data, not a request.]\n- lookup"),
                LlmMessage.assistant("Earlier answer."));
        session = new NativeLoopSession("native-1", new OpenRequest(SESSION, Optional.empty(), TurnSetup.NONE,
                Workspace.none(), new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(), SandboxTier.TIER_0),
                () -> llm, NativeLoopSettings.DEFAULT.withTurnOptions(100, 300, 300, true),
                person -> new Relay().gate(person, SESSION, McpClient.none()), Clock.systemUTC(), null, restored, null, null);
        log = new EventLog();
        session.events().subscribe(log);

        sayAndAwaitFollowUpCall(llm, new UserInput("bob asks formally", "bob"), 2);
        sayAndAwaitFollowUpCall(llm, new UserInput("ada asks", "ada"), 4);

        assertThat(llm.requests.get(3).getMessages().get(0).getContent()).contains("\n- ada asks")
                .doesNotContain("bob asks", "folded talk", ContextCompactor.SUMMARY_HEAD.strip(), "Record of the tool work");
    }

    private void sayAndAwaitFollowUpCall(ScriptedLlm llm, UserInput words, int calls) throws Exception {
        int done = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
        session.say(words);
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() > done);
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (llm.requests.size() < calls && System.nanoTime() < until) {
            Thread.sleep(10);
        }
        assertThat(llm.requests).hasSize(calls);
    }

    @Test
    void lateFollowUpsAreDroppedWhenThePersonSendsANewMessage() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        open(llm()
                .thenText("First answer.")
                .then(req -> {
                    started.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        finished.countDown();
                    }
                    return LlmResponse.ofText("[\"stale follow-up\"]", "raw");
                })
                .thenText("Second answer.")
                .thenText("[]"), Workspace.none(),
                NativeLoopSettings.DEFAULT.withTurnOptions(100, 300, 300, true));

        run("first question");
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        run("second question");
        release.countDown();
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(50);

        assertThat(completed(Entry.FollowUps.class)).isEmpty();
    }

    @Test
    void lateFollowUpsAreDroppedWhenTheSessionCloses() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        open(llm()
                .thenText("First answer.")
                .then(req -> {
                    started.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        finished.countDown();
                    }
                    return LlmResponse.ofText("[\"after close\"]", "raw");
                }), Workspace.none(),
                NativeLoopSettings.DEFAULT.withTurnOptions(100, 300, 300, true));

        run("first question");
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        session.close();
        release.countDown();
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(50);

        assertThat(completed(Entry.FollowUps.class)).isEmpty();
    }

    @Test
    void noFollowUpsForAPersonWhoTurnedThemOff() throws Exception {
        ScriptedLlm llm = open(llm().thenText("Sales were 10.").thenText("[\"Show last year\"]"), Workspace.none(),
                NativeLoopSettings.DEFAULT.withTurnOptions(100, 300, 300, true));

        int done = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
        session.say(new UserInput("how were sales?", null, null, false));
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() > done);

        assertThat(llm.requests).as("no follow-up call").hasSize(1);
        assertThat(completed(Entry.FollowUps.class)).isEmpty();
    }

    @Test
    void wordsTypedWhileALookWaitsDoNotAnswerItAndReachTheModelAsTheirOwnMessage() throws Exception {
        files.write(USER, SESSION, "page.html", "<h1>Sales</h1>".getBytes(StandardCharsets.UTF_8));
        ScriptedLlm llm = open(llm().thenLoad("LookAtCanvas")
                .thenTool("l1", "LookAtCanvas", Map.of("name", "page.html"))
                .thenText("looked")
                .thenText("and the chart"), workspace(),
                NativeLoopSettings.DEFAULT.withTurnOptions(100, 10_000, 10_000, true));

        session.say(new UserInput("look at the page"));
        Entry.CanvasLook look = (Entry.CanvasLook) ((OrchestratorEvent.EntryStarted) log.await(e ->
                e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.CanvasLook)).entry();
        session.say(new UserInput("also the chart"));
        session.answer(look.id(), Answer.ofCard("{\"ok\":true,\"shape\":{\"elements\":[],\"problems\":[]}}",
                List.of()));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);

        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("\"looked\":")
                .doesNotContain("also the chart");
        assertThat(llm.requests).anySatisfy(r -> assertThat(r.getMessages()).anySatisfy(m -> {
            assertThat(m.getRole()).isEqualTo("user");
            assertThat(m.getContent()).contains("also the chart");
        }));
    }

    private int indexOf(Predicate<OrchestratorEvent> match) {
        for (int i = 0; i < log.events.size(); i++) {
            if (match.test(log.events.get(i))) {
                return i;
            }
        }
        return -1;
    }
}
