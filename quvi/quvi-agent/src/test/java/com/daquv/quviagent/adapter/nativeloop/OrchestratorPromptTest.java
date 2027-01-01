package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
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
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * invariant — the self-run loop assembles a turn's prompt the way quvi-data's Orchestrator does: today's date in the
 * speaker's time zone, or the product's when they chose none; no rule of the agent's own added for a tool's name (the
 * server's instructions carry its tools' rules); the Product skill listed under Available skills only beside the
 * workspace and Canvas tools its body calls, its body loaded without asking any server, while a data server's skills come
 * from its own skills list; and the files the person uploaded named before the message that opened the turn, never kept
 * in the conversation's record.
 *
 * Rule: AGH-I27
 */
class OrchestratorPromptTest {

    // 서울은 이미 12월 15일, 로스앤젤레스는 아직 14일인 순간.
    private static final Instant NOW = Instant.parse("2026-12-14T20:00:00Z");
    private static final String OWNER = "owner-1";
    private static final String SESSION = "conv-1";

    @TempDir
    Path root;

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private void open(ScriptedLlm llm, McpEntry entry, Workspace workspace) {
        open(llm, entry, workspace, TurnSetup.NONE);
    }

    private void open(ScriptedLlm llm, McpEntry entry, Workspace workspace, TurnSetup setup) {
        TestClock clock = new TestClock(NOW);
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT,
                new Relay(RelaySettings.DEFAULT, clock, e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), clock)
                .open(new OpenRequest(SESSION, Optional.empty(), setup, workspace, entry,
                        CredentialSource.none(), SandboxTier.TIER_0, OWNER));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private McpEntry data(String... tools) {
        mcp.advertised = List.of(tools);
        return new McpEntry(mcp.address(), () -> "t");
    }

    private void say(UserInput input, int nth) throws InterruptedException {
        session.say(input);
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() >= nth);
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private static List<String> toolNames(LlmRequest request) {
        return request.getTools() == null ? List.of()
                : request.getTools().stream().map(ToolDefinition::getName).toList();
    }

    @Test
    void todayIsTheSpeakersDateAndTheProductZonesWhenTheyChoseNone() throws Exception {
        ScriptedLlm llm = llm().thenText("a").thenText("b");
        open(llm, McpEntry.none(), Workspace.none());

        say(new UserInput("what month is it?", OWNER, "en", List.of(), null, true), 1);
        say(new UserInput("and there?", OWNER, "en", List.of(), "America/Los_Angeles", true), 2);

        assertThat(llm.requests.get(0).getSystemPrompt()).contains("Today's date: 20261215")
                .doesNotContain("{today}");
        assertThat(llm.requests.get(1).getSystemPrompt()).contains("Today's date: 20261214");
    }

    @Test
    void whatTheWordsAnswerGoesBeforeThemInThatTurnOnly() throws Exception {
        ScriptedLlm llm = llm().thenText("a").thenText("b");
        open(llm, McpEntry.none(), Workspace.none());

        say(new UserInput("check this", OWNER, "en", List.of(), null, true, List.of(), "[answers]\n"), 1);
        say(new UserInput("and now?"), 2);

        assertThat(llm.requests.get(0).getMessages()).extracting(LlmMessage::getContent)
                .containsExactly("[answers]\ncheck this");
        assertThat(llm.requests.get(1).getMessages()).extracting(LlmMessage::getContent)
                .containsExactly("check this", "a", "and now?");
    }

    // 저장소의 문서는 어느 오케스트레이터에게도 가지 않으므로, 화면과 대화의 동등성은 지시로만 닿는다.
    @Test
    void aMissingToolForAScreenActionIsToldAsAGapNotAsInability() throws Exception {
        ScriptedLlm llm = llm().thenText("ok");
        open(llm, McpEntry.none(), Workspace.none());

        say(new UserInput("delete that conversation"), 1);

        assertThat(llm.requests.get(0).getSystemPrompt()).contains(PromptParts.PARITY);
    }

    // 부탁에는 표시만 붙으므로, 답하는 법은 턴마다 새로 서는 지시로만 닿는다 — 앞의 말이 요약돼도 남는다.
    @Test
    void howAVoiceRequestIsAnsweredIsToldInEveryTurnsInstructionsOnce() throws Exception {
        ScriptedLlm llm = llm().thenText("a").thenText("b");
        open(llm, McpEntry.none(), Workspace.none());

        say(new UserInput("typed"), 1);
        say(new UserInput("spoken\n\n[Asked by voice]"), 2);

        assertThat(llm.requests).hasSize(2).allSatisfy(r -> assertThat(r.getSystemPrompt()).containsOnlyOnce(PromptParts.VOICE));
    }

    // 도구 이름으로 덧붙이던 규칙(VOC·숫자)은 이제 그 도구를 낸 서버의 instructions 가 싣는다 — quvi-data 의 이름이 붙어도 이 agent 는
    // 제 규칙을 더하지 않는다.
    @Test
    void aDataServersToolNamesBringNoRuleOfTheAgentsOwn() throws Exception {
        ScriptedLlm llm = llm().thenText("ok");
        open(llm, data("AskData", "RegisterVoc", "MakeDataResponse"), Workspace.none());

        say(new UserInput("hi"), 1);

        assertThat(llm.requests.get(0).getSystemPrompt()).doesNotContain("## VOC").doesNotContain("## Cards")
                .doesNotContain("call RegisterVoc").doesNotContain("A data server is attached to this turn");
    }

    @Test
    void canvasReportsIsListedOnlyWhenTheWorkspaceAndCanvasToolsAreAttachedAndItsBodyAsksNoServer() throws Exception {
        ScriptedLlm without = llm().thenText("ok");
        open(without, data("lookup"), Workspace.none());
        say(new UserInput("draw monthly sales"), 1);
        session.close();

        SessionWorkspaceService files = SessionWorkspaceService.at(root, 5 * 1024 * 1024, 7);
        Workspace workspace = new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), OWNER);
        ScriptedLlm with = llm().thenTool("s1", "Skill", Map.of("skill", "Canvas Reports")).thenText("done");
        open(with, McpEntry.none(), workspace);
        say(new UserInput("draw monthly sales"), 1);

        assertThat(without.requests.get(0).getSystemPrompt()).doesNotContain("Canvas Reports");
        assertThat(with.requests.get(0).getSystemPrompt()).contains("# Available skills\n## Product skills\n"
                + "- Canvas Reports: When the user asks to make or fix a report");
        assertThat(ScriptedLlm.toolResults(with.requests.get(1)).get(0)).startsWith("# Canvas Reports");
        assertThat(mcp.resourceReadNames).isEmpty();
    }

    @Test
    void aDataServersSkillsAreListedFromItsSkillsListNotAsProductSkills() throws Exception {
        mcp.serveSemanticContextFixtures();
        ScriptedLlm llm = llm().thenText("ok");
        open(llm, data("lookup"), Workspace.none());

        say(new UserInput("close the month"), 1);

        assertThat(llm.requests.get(0).getSystemPrompt()).contains("## Data server skills\n- monthly-close: ")
                .doesNotContain("## Product skills");
    }

    @Test
    void withoutAWorkspaceOrADataServerNoSkillIsListedAndNoSkillToolStands() throws Exception {
        ScriptedLlm llm = llm().thenText("ok");
        open(llm, McpEntry.none(), Workspace.none());

        say(new UserInput("hi"), 1);

        assertThat(llm.requests.get(0).getSystemPrompt()).doesNotContain("Available skills");
        assertThat(toolNames(llm.requests.get(0))).doesNotContain("Skill");
    }

    @Test
    void uploadedFilesAreNamedBeforeTheTurnsOwnMessageOnly() throws Exception {
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 5 * 1024 * 1024, 7);
        files.put(OWNER, SESSION, "notes.txt", "q3 notes".getBytes(StandardCharsets.UTF_8));
        files.write(OWNER, SESSION, "made.txt", "by the agent".getBytes(StandardCharsets.UTF_8));
        ScriptedLlm llm = llm().thenText("read").thenText("again");
        open(llm, McpEntry.none(), new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), OWNER));

        say(new UserInput("summarise the attachment", OWNER), 1);
        say(new UserInput("shorter", OWNER), 2);

        List<LlmMessage> first = llm.requests.get(0).getMessages();
        assertThat(first.get(first.size() - 1).getContent()).isEqualTo("Files the user uploaded to this conversation: "
                + "`notes.txt`. When the user refers to an attached file, these are the files; read them with Bash "
                + "(a pdf, docx, pptx, hwp or hwpx as the .md beside it, an xlsx or xls as one .csv per sheet).\n\n"
                + "summarise the attachment");
        List<LlmMessage> second = llm.requests.get(1).getMessages();
        assertThat(second).extracting(LlmMessage::getContent)
                .contains("summarise the attachment")
                .endsWith("Files the user uploaded to this conversation: `notes.txt`. When the user refers to an "
                        + "attached file, these are the files; read them with Bash (a pdf, docx, pptx, hwp or hwpx as the .md "
                        + "beside it, an xlsx or xls as one .csv per sheet).\n\nshorter");
        assertThat(llm.requests.get(0).getSystemPrompt()).doesNotContain("notes.txt");
    }
}
