package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpContext;
import com.daquv.quviagent.mcp.HttpMcpClient;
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
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.support.JsonMappers;

/**
 * boundary — quvi-data 가 MCP 표준 자리({@code instructions}·Skills 확장)로 내놓는 Semantic Context 를 {@code nativeloop} 이
 * 읽는 길(가짜 quvi, 실제 HTTP). 가짜 서버는 실제 응답과 바이트가 같은 고정 파일을 그대로 낸다.
 */
class SemanticContextTest {

    private static final Instant START = Instant.parse("2026-12-14T00:00:00Z");
    private static final String TOKEN = "human-token-4f9a";
    private static final String SKILL_URI = "skill://monthly-close/SKILL.md";
    private static final String SERVER_INSTRUCTIONS = fixtureInstructions();

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private TestClock clock;
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup");
        clock = new TestClock(START);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private void open(ScriptedLlm llm) {
        Relay relay = new Relay(RelaySettings.DEFAULT, clock, audit::add);
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay,
                entry -> com.daquv.quviagent.mcp.HttpMcpClient.stateless(entry.address(), entry.token()), clock)
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> TOKEN), CredentialSource.none(), SandboxTier.TIER_0,
                        "owner-1"));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private void workflow(String text, int nth) throws InterruptedException {
        session.say(new UserInput(text));
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() >= nth);
        assertThat(log.of(OrchestratorEvent.WorkflowCompleted.class).get(nth - 1).status())
                .isEqualTo(WorkflowStatus.COMPLETED);
    }

    private static String systemOf(LlmRequest request) {
        return request.getSystemPrompt();
    }

    private static List<String> toolNames(LlmRequest request) {
        return request.getTools().stream().map(ToolDefinition::getName).toList();
    }

    private long count(String method) {
        return mcp.methods.stream().filter(method::equals).count();
    }

    private static String fixtureInstructions() {
        try {
            return JsonMappers.DEFAULT.readTree(java.nio.file.Files.readString(java.nio.file.Path.of("..",
                    "contracts", "fixtures", "mcp-skills", "server-discover.json"))).path("instructions").asText();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theMemoryRidesWholeInThePromptAndASkillBodyIsReadOnlyWhenTheModelCallsIt() throws Exception {
        mcp.serveSemanticContextFixtures();
        ScriptedLlm llm = llm().thenTool("s1", "Skill", Map.of("skill", "monthly-close")).thenText("done");
        open(llm);

        workflow("close the month", 1);

        LlmRequest first = llm.requests.get(0);
        // Memory 를 포함한 instructions 는 서버가 준 글 그대로 — 잘리지 않는다.
        assertThat(systemOf(first)).contains(SERVER_INSTRUCTIONS);
        // Skill 은 이름·설명만, 본문은 아직 아니다.
        assertThat(systemOf(first)).contains("- monthly-close: How to read the monthly close")
                .contains("- skill-767e8f9c: 월말 결산").doesNotContain("Second paragraph");
        assertThat(toolNames(first)).contains("Skill");
        assertThat(ScriptedLlm.linkedTools(first)).contains("lookup");

        // 모델이 부르면 그때 resources/read 로 읽어 도구 결과로 준다.
        String body = ScriptedLlm.toolResults(llm.requests.get(1)).get(0);
        assertThat(body).isEqualTo("---\nname: monthly-close\ndescription: \"How to read the monthly close\"\n---\n\n"
                + "# Monthly close\n\nUse the closing date.\n\nSecond paragraph.\n");
        assertThat(mcp.resourceReadNames).containsExactly(SKILL_URI);
        assertThat(mcp.methods).containsSubsequence("server/discover", "skills/list", "tools/list", "resources/read");
        // 이 길도 사람의 토큰으로 가고, 읽은 글에 토큰이 섞이지 않는다.
        assertThat(mcp.authorizations).allMatch(a -> a.equals("Bearer " + TOKEN));
        assertThat(llm.requests).allSatisfy(r -> assertThat(systemOf(r)).doesNotContain(TOKEN));
    }

    // 규칙은 server/discover 에 실려 오지 않는다 — 그 자리는 규칙을 내는 자원의 주소뿐이고, 읽는 것은 규칙을 실을 수 있는 모델의 턴이다.
    @Test
    void whereTheDecodingRulesAreReadComesFromTheSameDiscover() throws Exception {
        mcp.discoverResult = JsonMappers.DEFAULT.writeValueAsString(Map.of("capabilities", Map.of("tools", Map.of()),
                "instructions", "guide", "ttlMs", 60000, "_meta",
                Map.of("com.daquv.quvi/decodingRules", Map.of("uri", "quvi://decoding-rules"))));
        McpContext read = HttpMcpClient.stateless(mcp.address(), () -> TOKEN).readContext();

        assertThat(read.decodingRules()).isEqualTo(new McpContext.DecodingRulesLink(null, "quvi://decoding-rules"));
        assertThat(read.instructions()).isEqualTo("guide");

        mcp.discoverResult = JsonMappers.DEFAULT.writeValueAsString(Map.of("capabilities", Map.of("tools", Map.of()),
                "instructions", "guide", "ttlMs", 60000));
        assertThat(HttpMcpClient.stateless(mcp.address(), () -> TOKEN).readContext().decodingRules())
                .as("a server that hands out nothing").isNull();
    }

    @Test
    void aMemoryLongerThanAnyPromptCapIsCarriedWithoutCuttingItsTail() throws Exception {
        String memory = ("Memory line that must survive. ").repeat(5_000) + "THE-TAIL";
        mcp.serveSemanticContextFixtures();
        mcp.discoverResult = JsonMappers.DEFAULT.writeValueAsString(Map.of("capabilities", Map.of("tools", Map.of(),
                "extensions", Map.of("io.modelcontextprotocol/skills", Map.of())), "instructions", "guide\n\n" + memory,
                "ttlMs", 60000));
        ScriptedLlm llm = llm().thenText("ok");
        open(llm);

        workflow("hi", 1);

        // 꼬리 바로 뒤에 skill 목록이 선다 — 잘렸으면 그 사이가 이어지지 않는다.
        assertThat(systemOf(llm.requests.get(0))).contains(memory + "\n\n# Available skills");
    }

    @Test
    void aServerThatAdvertisesNothingIsSkippedAndTheWorkflowStillRuns() throws Exception {
        // 기본 가짜 서버는 server/discover 를 JSON-RPC -32601 로 거절한다 — 광고도 목록도 없다.
        ScriptedLlm llm = llm().thenText("ok");
        open(llm);

        workflow("hi", 1);

        LlmRequest request = llm.requests.get(0);
        assertThat(systemOf(request)).doesNotContain("Instructions from the MCP servers")
                .doesNotContain("## Data server skills");
        assertThat(ScriptedLlm.linkedTools(request)).contains("lookup");
        assertThat(mcp.methods).doesNotContain("skills/list", "resources/read");
        assertThat(log.of(OrchestratorEvent.Notice.class)).isEmpty();
    }

    @Test
    void anotherServerWithoutTheSkillsExtensionKeepsItsInstructionsAndListsNoSkillOfIts() throws Exception {
        mcp.discoverResult = "{\"capabilities\":{\"tools\":{}},\"instructions\":\"Plain server guide.\"}";
        ScriptedLlm llm = llm().thenText("ok");
        open(llm);

        workflow("hi", 1);

        assertThat(systemOf(llm.requests.get(0))).contains("Plain server guide.")
                .doesNotContain("## Data server skills");
        assertThat(mcp.methods).doesNotContain("skills/list");
    }

    @Test
    void theContextIsReadAgainOnlyWhenTheServersTimeToLiveHasRunOut() throws Exception {
        mcp.serveSemanticContextFixtures();
        ScriptedLlm llm = llm().thenText("one").thenText("two").thenText("three");
        open(llm);

        workflow("first", 1);
        // 서버가 알린 ttlMs 60000 안 — 읽어 둔 것을 쓴다.
        clock.advance(Duration.ofSeconds(59));
        mcp.discoverResult = mcp.discoverResult.replace("Always state the fiscal year you used.", "Edited memory.");
        workflow("second", 2);
        assertThat(count("server/discover")).isEqualTo(1);
        assertThat(systemOf(llm.requests.get(1))).contains("Always state the fiscal year you used.");

        // 지나면 다음 턴 시작에 다시 읽고, 고친 Memory 가 보인다.
        clock.advance(Duration.ofSeconds(2));
        workflow("third", 3);
        assertThat(count("server/discover")).isEqualTo(2);
        assertThat(systemOf(llm.requests.get(2))).contains("Edited memory.")
                .doesNotContain("Always state the fiscal year you used.");
    }

    @Test
    void aServerThatStatesNoTimeToLiveIsReadAtEveryWorkflow() throws Exception {
        mcp.discoverResult = "{\"capabilities\":{\"tools\":{}},\"instructions\":\"Guide.\"}";
        ScriptedLlm llm = llm().thenText("one").thenText("two");
        open(llm);

        workflow("first", 1);
        workflow("second", 2);

        assertThat(count("server/discover")).isEqualTo(2);
    }

    @Test
    void theContextAndSkillReadsGoThroughTheGateAndLeaveAuditLinesWithoutTheirText() throws Exception {
        mcp.serveSemanticContextFixtures();
        ScriptedLlm llm = llm().thenTool("s1", "Skill", Map.of("skill", "monthly-close")).thenText("done");
        open(llm);

        workflow("close the month", 1);

        List<AuditEntry> reads = audit.stream().filter(a -> a.action() == AuditEntry.Action.CONTEXT_READ).toList();
        assertThat(reads).extracting(AuditEntry::tool).containsExactly("context", "context", "skill", "skill");
        assertThat(reads).allSatisfy(a -> assertThat(a.actor()).isEqualTo("owner-1"));
        assertThat(reads).extracting(AuditEntry::code).containsExactly(null, "OK", null, "OK");
        assertThat(reads.toString()).doesNotContain("Second paragraph").doesNotContain("fiscal year");
    }

    @Test
    void aSkillTheServerNeverListedIsNotReadAndTheModelIsToldWhatExists() throws Exception {
        mcp.serveSemanticContextFixtures();
        ScriptedLlm llm = llm().thenTool("s1", "Skill", Map.of("skill", "skill://elsewhere/SKILL.md")).thenText("ok");
        open(llm);

        workflow("try", 1);

        assertThat(ScriptedLlm.toolResults(llm.requests.get(1)).get(0)).contains("INVALID_ARGUMENT")
                .contains("monthly-close");
        assertThat(mcp.methods).doesNotContain("resources/read");
    }

    @Test
    void aSkillTheServerFailsToReadComesBackAsAToolFailureNotACrashedWorkflow() throws Exception {
        mcp.serveSemanticContextFixtures();
        mcp.resourceResults.clear();
        ScriptedLlm llm = llm().thenTool("s1", "Skill", Map.of("skill", "monthly-close")).thenText("sorry");
        open(llm);

        workflow("close the month", 1);

        assertThat(ScriptedLlm.toolResults(llm.requests.get(1)).get(0)).contains("MCP_UNAVAILABLE");
    }

    @Test
    void aSessionRevisionClientReadsTheInstructionsFromInitializeAndOpensAgainToSeeTheCurrentOnes() {
        mcp.initializeInstructions = "Guide v1.";
        var client = new com.daquv.quviagent.mcp.HttpMcpClient(mcp.address(), () -> TOKEN);

        assertThat(client.readContext().instructions()).isEqualTo("Guide v1.");
        mcp.initializeInstructions = "Guide v2.";
        assertThat(client.readContext().instructions()).isEqualTo("Guide v2.");
        assertThat(count("initialize")).isEqualTo(2);
    }

    @Test
    void onlyASkillAddressIsReadAsASkill() throws Exception {
        mcp.serveSemanticContextFixtures();
        var client = com.daquv.quviagent.mcp.HttpMcpClient.stateless(mcp.address(), () -> TOKEN);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> client.readSkill("file:///etc/passwd"))
                .isInstanceOf(com.daquv.quviagent.mcp.McpClientException.class);
        assertThat(mcp.methods).doesNotContain("resources/read");
    }
}
