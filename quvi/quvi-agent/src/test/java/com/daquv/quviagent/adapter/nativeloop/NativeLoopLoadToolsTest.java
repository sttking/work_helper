package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * invariant — 자체 루프는 Resident 만 정의째 싣고 나머지는 이름만 system prompt 에 세우며, 모델이 {@code LoadTools} 로 펼친 도구는 다음
 * 호출부터 실린다. 도구 배열은 펼치기 전과 같은 순서에 펼친 것만 끝에 붙고, system prompt 는 펼침과 무관하게 늘 같다(prompt cache).
 * 펼친 상태는 대화에서 읽어, 같은 대화의 다음 턴에도 이어진다. 미루는 도구가 없으면 {@code LoadTools} 도 이름 목록도 없다.
 * 붙은 서버의 도구는 이름과 무관하게 모두 미뤄지고, 그 서버의 이름 아래 instructions 첫 문장과 함께 한 묶음으로 선다.
 *
 * Rule: AGH-I27
 */
class NativeLoopLoadToolsTest {

    private static final String USER = "user-1";
    private static final String SESSION = "conv-load";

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

    private ScriptedLlm open(ScriptedLlm llm, Workspace workspace, ToolRules rules) {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT)
                .withToolRules((person, universe) -> rules).open(new OpenRequest(SESSION,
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

    private void run(String text) throws Exception {
        int done = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
        session.say(new UserInput(text));
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() > done);
    }

    private static List<String> offered(LlmRequest request) {
        return request.getTools() == null ? List.of()
                : request.getTools().stream().map(ToolDefinition::getName).toList();
    }

    @Test
    void onlyResidentToolsCarryTheirDefinition_theRestStandByNameAndLoadToolsExpandsThemFromTheNextCall() throws Exception {
        mcp.advertised = List.of("lookup", "FillSentence", "PeekRows");
        mcp.discoverResult = "{\"capabilities\":{\"tools\":{}},\"instructions\":\"Read the warehouse's tables. Ask "
                + "lookup first.\",\"_meta\":{\"io.modelcontextprotocol/serverInfo\":{\"name\":\"warehouse\"}}}";
        ScriptedLlm llm = open(llm()
                .thenTool("c1", "LoadTools", Map.of("names", List.of("Bash")))
                .thenTool("c2", "Bash", Map.of("command", "echo expanded"))
                .thenText("done"), workspace(), ToolRules.NONE);

        run("show me a file");

        List<String> first = offered(llm.requests.get(0));
        assertThat(first).contains("LoadTools", "AskUserQuestion", "delegate")
                .doesNotContain("Bash", "WriteFile", "SaveResultToFile", "UpdatePlan", "OpenInCanvas", "lookup",
                        "FillSentence", "PeekRows");
        assertThat(llm.requests.get(0).getSystemPrompt()).contains("# Deferred tools")
                .contains("- Files: Bash, WriteFile, SaveResultToFile — When reading, searching or changing a file")
                .contains("- Planning: UpdatePlan — ").contains("- Canvas: OpenInCanvas, LoadFromCanvas, LookAtCanvas, ControlCanvas — ")
                .contains("- warehouse: lookup, FillSentence, PeekRows — Read the warehouse's tables.");
        // 펼친 도구는 같은 배열의 끝에 붙고, 앞의 순서는 그대로다.
        assertThat(offered(llm.requests.get(1))).containsExactlyElementsOf(withAtEnd(first, "Bash"));
        assertThat(offered(llm.requests.get(2))).containsExactlyElementsOf(withAtEnd(first, "Bash"));
        assertThat(ScriptedLlm.toolResults(llm.requests.get(1)).get(0)).contains("\"loaded\":[\"Bash\"]")
                .contains("\"parameters\"");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("expanded");
        // system prompt 가 호출마다 바뀌면 prompt cache 가 통째로 떨어진다.
        assertThat(llm.requests.get(1).getSystemPrompt()).isEqualTo(llm.requests.get(0).getSystemPrompt());
        assertThat(llm.requests.get(2).getSystemPrompt()).isEqualTo(llm.requests.get(0).getSystemPrompt());
    }

    private static List<String> withAtEnd(List<String> names, String extra) {
        List<String> out = new java.util.ArrayList<>(names);
        out.add(extra);
        return out;
    }

    @Test
    void aDeferredToolCalledBeforeItIsExpandedIsRefusedWithTheWayToExpandIt() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("c1", "UpdatePlan", Map.of("todos", List.of(Map.of("content", "x", "status", "pending"))))
                .thenText("ok"), Workspace.none(), ToolRules.NONE);

        run("plan it");

        assertThat(ScriptedLlm.toolResults(llm.requests.get(1)).get(0)).contains("TOOL_NOT_AVAILABLE")
                .contains("deferred").contains("LoadTools").contains("[\\\"UpdatePlan\\\"]");
    }

    @Test
    void anExpandedToolIsStillThereOnTheNextTurnOfTheConversation() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("c1", "LoadTools", Map.of("names", List.of("UpdatePlan")))
                .thenText("loaded")
                .thenText("next"), Workspace.none(), ToolRules.NONE);

        run("first");
        run("second");

        assertThat(offered(llm.requests.get(0))).doesNotContain("UpdatePlan");
        assertThat(offered(llm.requests.get(2))).contains("UpdatePlan");
    }

    @Test
    void loadingAnUnknownNameLoadsNothingAndSaysWhichToolsAreDeferred() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("c1", "LoadTools", Map.of("names", List.of("UpdatePlan", "NoSuchTool")))
                .thenText("ok"), Workspace.none(), ToolRules.NONE);

        run("load");

        assertThat(ScriptedLlm.toolResults(llm.requests.get(1)).get(0)).contains("\"success\":false")
                .contains("NoSuchTool").contains("Deferred tools: [lookup, slow, odd, UpdatePlan]");
        assertThat(offered(llm.requests.get(1))).doesNotContain("UpdatePlan");
    }

    @Test
    void whenTheGroupsTurnOffEveryDeferredTool_noLoadToolsAndNoNameListAreOffered() throws Exception {
        ScriptedLlm llm = open(llm().thenText("hi"), Workspace.none(),
                new ToolRules(Set.of("UpdatePlan", "lookup", "slow", "odd"), Set.of()));

        run("hello");

        assertThat(offered(llm.requests.get(0))).doesNotContain("LoadTools", "UpdatePlan", "lookup")
                .contains("AskUserQuestion");
        assertThat(llm.requests.get(0).getSystemPrompt()).doesNotContain("Deferred tools");
    }

    @Test
    void aToolTheModelNamedForASubagentCarriesItsDefinitionThere_andWithoutNamesTheSubagentDefersAsTheParentDoes() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "read it", "tools", List.of("Bash")))
                .thenTool("d2", "delegate", Map.of("task", "just work"))
                .thenText("done"), workspace(), ToolRules.NONE);
        llm.when(r -> r.getSystemPrompt() != null && r.getSystemPrompt().contains("You are a subagent"))
                .thenText("named").thenText("plain");

        run("delegate twice");

        List<LlmRequest> children = llm.requests.stream()
                .filter(r -> r.getSystemPrompt() != null && r.getSystemPrompt().contains("You are a subagent")).toList();
        assertThat(children).hasSize(2);
        assertThat(offered(children.get(0))).containsExactly("Bash", "AskUserQuestion");
        assertThat(children.get(0).getSystemPrompt()).doesNotContain("Deferred tools");
        assertThat(offered(children.get(1))).contains("LoadTools", "lookup").doesNotContain("Bash", "WriteFile");
        assertThat(children.get(1).getSystemPrompt()).contains("# Deferred tools").contains("- Files:")
                .contains("  - Bash — ");
    }
}
