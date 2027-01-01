package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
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
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.customcontext.TurnCustomContext.Item;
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
 * invariant — quring's organization and person memories and skills load at the end of the Orchestrator's system
 * prompt in quvi-data's one slot and fixed order (organization memory, user memory, then the skill list: Product,
 * organization, user, data server), after the data server's own instructions and apart from them; memory blocks carry
 * bodies only, never names; with nothing to load the prompt is unchanged. Only the person who opened the turn has
 * their items read. A Product skill shadows a custom skill of its name. A failure to read them never fails the turn.
 *
 * Rule: ACC-I8, ACC-I11-S, ACC-I12, ACC-I15, ACC-I5e, ACC-I23, ACC-I25, ACC-I27
 */
class OrchestratorCustomContextTest {

    private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");
    private static final String OWNER = "ann";
    private static final String GUEST = "bob";

    @TempDir
    Path root;

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private final List<String> askedFor = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup");
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private void open(ScriptedLlm llm, McpEntry entry, TurnSetup setup, TurnCustomContext.Source source) {
        open(llm, entry, setup, source, Workspace.none());
    }

    private void open(ScriptedLlm llm, McpEntry entry, TurnSetup setup, TurnCustomContext.Source source,
                      Workspace workspace) {
        TestClock clock = new TestClock(NOW);
        TurnCustomContext.Source recorded = (initiator, universe) -> {
            askedFor.add(String.valueOf(initiator));
            return source.forTurn(initiator, universe);
        };
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(RelaySettings.DEFAULT, clock, e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), clock).withCustomContext(recorded)
                .open(new OpenRequest("conv-1", Optional.empty(), setup, workspace, entry,
                        CredentialSource.none(), SandboxTier.TIER_0, OWNER));
        log = new EventLog();
        session.events().subscribe(log);
    }

    // Product skill 은 그 본문이 부르는 작업 공간·Canvas 도구가 붙어야 선다.
    private Workspace workspace() {
        return new Workspace(SessionWorkspaceService.at(root, 5 * 1024 * 1024, 7),
                new WorkspaceExtracts(new FileTextExtractor()), OWNER);
    }

    private McpEntry data() {
        return new McpEntry(mcp.address(), () -> "t");
    }

    private void say(UserInput input, int nth) throws InterruptedException {
        session.say(input);
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() >= nth);
        assertThat(log.of(OrchestratorEvent.WorkflowCompleted.class).get(nth - 1).status())
                .isEqualTo(WorkflowStatus.COMPLETED);
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private static List<String> toolNames(LlmRequest request) {
        return request.getTools() == null ? List.of()
                : request.getTools().stream().map(ToolDefinition::getName).toList();
    }

    private static TurnCustomContext everything() {
        return new TurnCustomContext(
                List.of(new Item("House style", null, "ORG-MEMORY-BODY")),
                List.of(new Item("Integers", null, "USER-MEMORY-BODY")),
                List.of(new Item("Quarter close", "When the user closes a quarter", "QC-BODY")),
                List.of(new Item("Totals", "When the user asks for totals", "TOTALS-BODY")));
    }

    @Test
    void theSlotStandsAfterTheDataServersInstructionsInQuvisOrder() throws Exception {
        mcp.serveSemanticContextFixtures();
        ScriptedLlm llm = llm().thenText("ok");
        open(llm, data(), TurnSetup.NONE, (initiator, universe) -> everything(), workspace());

        say(new UserInput("hi"), 1);

        String system = llm.requests.get(0).getSystemPrompt();
        assertThat(system).contains("# Organization memory\nORG-MEMORY-BODY\n\n# User memory\nUSER-MEMORY-BODY\n\n"
                + "# Available skills\n## Product skills\n- Canvas Reports: ");
        assertThat(system).contains("## Organization skills\n- Quarter close: When the user closes a quarter\n"
                + "## User skills\n- Totals: When the user asks for totals\n## Data server skills\n"
                + "- monthly-close: How to read the monthly close");
        List<String> order = List.of("## Instructions from the MCP servers", "# Organization memory", "# User memory",
                "# Available skills", "## Product skills", "## Organization skills", "## User skills",
                "## Data server skills");
        for (int i = 1; i < order.size(); i++) {
            assertThat(system.indexOf(order.get(i))).as(order.get(i)).isGreaterThan(system.indexOf(order.get(i - 1)));
        }
        // 이름은 memory 블록에 싣지 않고, skill 본문은 목록에 싣지 않는다.
        assertThat(system).doesNotContain("House style").doesNotContain("Integers").doesNotContain("QC-BODY")
                .doesNotContain("TOTALS-BODY");
    }

    @Test
    void withNothingToLoadThePromptIsUnchanged() throws Exception {
        ScriptedLlm without = llm().thenText("ok");
        open(without, data(), TurnSetup.NONE, TurnCustomContext.Source.NONE);
        say(new UserInput("hi"), 1);
        session.close();

        ScriptedLlm empty = llm().thenText("ok");
        open(empty, data(), TurnSetup.NONE, (initiator, universe) -> TurnCustomContext.NONE);
        say(new UserInput("hi"), 1);

        String system = empty.requests.get(0).getSystemPrompt();
        assertThat(system).isEqualTo(without.requests.get(0).getSystemPrompt());
        assertThat(system).doesNotContain("# Organization memory").doesNotContain("# User memory")
                .doesNotContain("## Organization skills").doesNotContain("## User skills");
    }

    @Test
    void aFailureToReadThemProceedsWithoutThem() throws Exception {
        ScriptedLlm llm = llm().thenText("ok");
        open(llm, data(), TurnSetup.NONE, (initiator, universe) -> {
            throw new IllegalStateException("store down");
        });

        say(new UserInput("hi"), 1);

        assertThat(llm.requests.get(0).getSystemPrompt()).doesNotContain("# Organization memory");
    }

    @Test
    void onlyThePersonWhoOpenedTheTurnHasTheirItemsRead() throws Exception {
        ScriptedLlm llm = llm().thenText("a").thenText("b");
        open(llm, new McpEntry(mcp.address(), () -> "t", person -> "t-" + person), TurnSetup.NONE, (initiator, universe) -> new TurnCustomContext(List.of(),
                List.of(new Item("mine", null, "MEMORY-OF-" + initiator)), List.of(), List.of()));

        say(new UserInput("first", OWNER), 1);
        say(new UserInput("second", GUEST), 2);

        assertThat(askedFor).containsExactly(OWNER, GUEST);
        assertThat(llm.requests.get(0).getSystemPrompt()).contains("MEMORY-OF-" + OWNER)
                .doesNotContain("MEMORY-OF-" + GUEST);
        assertThat(llm.requests.get(1).getSystemPrompt()).contains("MEMORY-OF-" + GUEST)
                .doesNotContain("MEMORY-OF-" + OWNER);
    }

    @Test
    void anOrganizationSkillIsPulledWithQuvisResultHeadEvenWithoutADataServer() throws Exception {
        ScriptedLlm llm = llm().thenTool("s1", "Skill", Map.of("skill", "Quarter close")).thenText("done");
        open(llm, McpEntry.none(), TurnSetup.NONE, (initiator, universe) -> everything());

        say(new UserInput("close Q3"), 1);

        assertThat(toolNames(llm.requests.get(0))).contains("Skill");
        assertThat(llm.requests.get(0).getSystemPrompt()).doesNotContain("QC-BODY");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(1)).get(0))
                .isEqualTo("Launching skill: Quarter close\n\nQC-BODY");
    }

    @Test
    void aProductSkillShadowsACustomSkillOfItsName() throws Exception {
        ScriptedLlm llm = llm().thenTool("s1", "Skill", Map.of("skill", "Canvas Reports")).thenText("done");
        open(llm, data(), TurnSetup.NONE, (initiator, universe) -> new TurnCustomContext(List.of(), List.of(),
                List.of(new Item("canvas reports", "When anything", "IMPOSTOR-BODY")), List.of()), workspace());

        say(new UserInput("draw monthly sales"), 1);

        assertThat(llm.requests.get(0).getSystemPrompt()).doesNotContain("## Organization skills")
                .doesNotContain("When anything");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(1)).get(0)).startsWith("# Canvas Reports")
                .doesNotContain("IMPOSTOR-BODY");
    }
}
