package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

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
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.StoredGenerationInputs;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: property — 한 턴마다 조립 기록이 그 Workflow 에 정확히 1건, 끝 진단도 1건 남고(실행 단계가 아니라 사건을 내지 않는다),
 * LLM 호출마다 모델에게 보낸 입력(system prompt·메시지·도구·tool choice)과 회차 번호·부른 도구가 남는다. 이 기록이 없으면
 * "왜 내 Skill 이 안 먹었나"·"무엇을 보내서 모델이 그렇게 답했나"·"왜 일반 오류 문장이 나갔나" 를 사후에 답할 곳이 없다 —
 * 답 자리의 문장은 일반 문장이고 프롬프트에는 Skill 이름이 없다. 조립 기록은 끝에서 한 번 더 쓰며 `skillsLoaded` 는 그때만 있다.
 * 압축 요약과 이어 물을 질문의 호출도 그 턴에 남고, 그 기록을 쓰지 못해도 턴은 실패가 되지 않는다.
 * quvi-data 의 `TurnAssemblyRecordTest`·`GenerationService` 기록에서 옮긴 것이다.
 * (CLAUDE.md `Testing > Test purpose` — property)
 *
 * Rule: TR-I4, TR-I5, TR-I21, ACC-C15
 */
@SpringBootTest
class TurnRecordTest {

    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    private FakeMcpServer mcp;
    private final List<OrchestratorSession> sessions = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup");
        mcp.serveSemanticContextFixtures();
    }

    @AfterEach
    void tearDown() {
        sessions.forEach(OrchestratorSession::close);
        mcp.close();
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private SessionRestoreTest.EventCollector run(ScriptedLlm llm, NativeLoopSettings settings, String text)
            throws Exception {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, settings, new Relay(),
                entry -> com.daquv.quviagent.mcp.HttpMcpClient.stateless(entry.address(), entry.token()),
                Clock.systemUTC(), store);
        OrchestratorSession session = adapter.open(new OpenRequest("conv-" + UUID.randomUUID(), Optional.empty(),
                TurnSetup.NONE, Workspace.none(), new McpEntry(mcp.address(), () -> "human-token"),
                CredentialSource.none(), SandboxTier.TIER_0));
        SessionRestoreTest.EventCollector events = new SessionRestoreTest.EventCollector();
        session.events().subscribe(events);
        sessions.add(session);
        session.say(new UserInput(text));
        events.awaitCompleted(1);
        return events;
    }

    private String workflowId(SessionRestoreTest.EventCollector events) {
        return events.of(com.daquv.quviagent.adapter.event.OrchestratorEvent.WorkflowCompleted.class).get(0)
                .workflowId();
    }

    private List<Map<String, Object>> nodes(String workflowId, String name) {
        return jdbc.queryForList("SELECT node_id, node_seq, node_status FROM quring_node WHERE workflow_id = ?"
                + " AND node_name = ? ORDER BY node_seq", workflowId, name);
    }

    private String body(String nodeId) {
        return jdbc.queryForObject("SELECT string_agg(content, '') FROM (SELECT content FROM quring_text_store"
                + " WHERE entity_type = 'node' AND entity_id = ? AND field_name = 'body' ORDER BY seq) t",
                String.class, nodeId);
    }

    private String generationField(String generationId, String field) {
        List<String> pieces = jdbc.queryForList("SELECT content FROM quring_text_store WHERE entity_type = "
                + "'generation' AND entity_id = ? AND field_name = ? ORDER BY seq", String.class, generationId, field);
        return pieces.isEmpty() ? null : String.join("", pieces);
    }

    @Test
    void oneAssemblyRecordAndOneTurnEndPerTurn_theAssemblyNamesWhatWasOfferedAndWhatTheModelPulledIn() throws Exception {
        ScriptedLlm llm = llm().thenTool("s1", "Skill", Map.of("skill", "monthly-close")).thenText("done");

        String workflow = workflowId(run(llm, NativeLoopSettings.DEFAULT, "close the month"));

        assertThat(nodes(workflow, "assembly")).hasSize(1);
        JsonNode assembly = JsonMappers.DEFAULT.readTree(body((String) nodes(workflow, "assembly").get(0).get("node_id")));
        assertThat(assembly.path("_schema").asInt()).isEqualTo(1);
        assertThat(assembly.path("entryType").asText()).isEqualTo("chat");
        assertThat(assembly.path("limits").path("maxIterations").asInt()).isZero();
        assertThat(assembly.path("assembledNodes").get(0).path("tools")).extracting(JsonNode::asText)
                .contains("Skill", "AskUserQuestion").doesNotContain("lookup");
        assertThat(assembly.path("assembledNodes").get(0).path("deferredTools")).extracting(JsonNode::asText)
                .contains("lookup");
        // 후보와 당겨 온 것이 갈린다 — 프롬프트에는 이름이 없다.
        assertThat(assembly.path("customContext").path("skillCandidates")).extracting(JsonNode::asText)
                .contains("monthly-close");
        assertThat(assembly.path("customContext").path("instructionsChars").asInt()).isPositive();
        assertThat(assembly.path("skillsLoaded")).extracting(JsonNode::asText).containsExactly("monthly-close");

        assertThat(nodes(workflow, "turnEnd")).hasSize(1);
        JsonNode end = JsonMappers.DEFAULT.readTree(body((String) nodes(workflow, "turnEnd").get(0).get("node_id")));
        assertThat(end.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(end.path("rounds").asInt()).isEqualTo(2);
        assertThat(end.path("toolCalls").path("Skill").asInt()).isEqualTo(1);
        assertThat(end.has("reason")).as("a clean turn has no reason").isFalse();
    }

    @Test
    void everyLlmCallKeepsWhatItWasSentAndItsRoundAndTheToolsItCalled() throws Exception {
        ScriptedLlm llm = llm().thenLoad("lookup").thenTool("c1", "lookup", Map.of("q", "revenue")).thenText("42");

        String workflow = workflowId(run(llm, NativeLoopSettings.DEFAULT, "revenue?"));

        List<Map<String, Object>> calls = nodes(workflow, "llmCall");
        // 첫 호출은 lookup 을 펼친 LoadTools 다.
        assertThat(calls).hasSize(3);
        JsonNode first = JsonMappers.DEFAULT.readTree(body((String) calls.get(1).get("node_id")));
        JsonNode second = JsonMappers.DEFAULT.readTree(body((String) calls.get(2).get("node_id")));
        assertThat(first.path("round").asInt()).isEqualTo(2);
        assertThat(first.path("toolCalls")).extracting(JsonNode::asText).containsExactly("lookup");
        assertThat(second.path("round").asInt()).isEqualTo(3);
        assertThat(second.path("toolCalls")).isEmpty();

        String generation = jdbc.queryForObject("SELECT source_id FROM quring_node WHERE node_id = ?",
                String.class, calls.get(2).get("node_id"));
        Map<String, String> input = StoredGenerationInputs.of(store, generation);
        assertThat(input.get("systemPrompt")).contains("Instructions from the MCP servers");
        JsonNode messages = JsonMappers.DEFAULT.readTree(input.get("messages"));
        assertThat(messages).extracting(m -> m.path("role").asText()).containsExactly("user", "assistant", "tool",
                "assistant", "tool");
        assertThat(messages.get(3).path("toolCalls").get(0).path("name").asText()).isEqualTo("lookup");
        assertThat(JsonMappers.DEFAULT.readTree(input.get("tools"))).extracting(t -> t.path("name").asText())
                .contains("lookup");
        assertThat(generationField(generation, "output")).isEqualTo("42");
    }

    @Test
    void aTurnThatEndsAtTheLoopCapKeepsWhyAndHowManyCallsPerTool_whileThePersonGetsOnlyTheGenericSentence()
            throws Exception {
        NativeLoopSettings capped = new NativeLoopSettings(3, 0.8);
        ScriptedLlm llm = llm().thenLoad("lookup").thenTool("c1", "lookup", Map.of("q", "a"))
                .thenTool("c2", "lookup", Map.of("q", "b"))
                .then(req -> LlmResponse.ofToolCalls(List.of(ScriptedLlm.call("c3", "lookup", Map.of("q", "c"))), null,
                        "raw"));

        SessionRestoreTest.EventCollector events = run(llm, capped, "dig");

        String workflow = workflowId(events);
        JsonNode end = JsonMappers.DEFAULT.readTree(body((String) nodes(workflow, "turnEnd").get(0).get("node_id")));
        assertThat(end.path("status").asText()).isEqualTo("FAILED");
        assertThat(end.path("reason").asText()).isEqualTo("max iterations reached: 3; the tools were taken away for one final answer"
                + "; the forced final answer came back with only tool calls");
        assertThat(end.path("toolCalls").path("lookup").asInt()).isEqualTo(2);
        assertThat(end.path("maxIterations").asInt()).isEqualTo(3);
        // 마지막 답을 강제한 호출(도구가 꺼진 요청)의 입력도 남는다.
        List<Map<String, Object>> calls = nodes(workflow, "llmCall");
        String last = jdbc.queryForObject("SELECT source_id FROM quring_node WHERE node_id = ?", String.class,
                calls.get(calls.size() - 1).get("node_id"));
        assertThat(generationField(last, "toolChoice")).isEqualTo("none");
        assertThat(events.entries().toString()).doesNotContain("max iterations");
    }

    @Test
    void theRecordsAreNotEntries_nothingOfThemReachesTheScreenFeed() throws Exception {
        ScriptedLlm llm = llm().thenText("hi");

        SessionRestoreTest.EventCollector events = run(llm, NativeLoopSettings.DEFAULT, "hello");

        String workflow = workflowId(events);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_event WHERE workflow_id = ? AND target_id IN"
                + " (SELECT node_id FROM quring_node WHERE workflow_id = ? AND node_name IN ('assembly',"
                + " 'turnEnd', 'llmCall'))", Integer.class, workflow, workflow)).isZero();
    }

    private static NativeLoopSettings followUps(boolean on) {
        NativeLoopSettings d = NativeLoopSettings.DEFAULT;
        return d.withTurnOptions(d.saveResultMaxRows(), d.canvasLookWaitMs(), d.canvasControlWaitMs(), on);
    }

    private Map<String, Object> awaitCall(String workflowId, String nodeName) throws Exception {
        return awaitCalls(workflowId, nodeName, () -> 1).get(0);
    }

    // 기록은 뒤에서 쓴다 — 부른 수만큼 설 때까지 기다린다.
    private List<Map<String, Object>> awaitCalls(String workflowId, String nodeName, IntSupplier made) throws Exception {
        long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (true) {
            List<Map<String, Object>> rows = jdbc.queryForList("SELECT g.generation_id, g.model, g.total_tokens,"
                    + " g.failure_category, n.node_status FROM quring_node n JOIN quring_generation g"
                    + " ON g.node_id = n.node_id WHERE n.workflow_id = ? AND n.node_name = ? ORDER BY n.node_seq", workflowId,
                    nodeName);
            if (!rows.isEmpty() && rows.size() == made.getAsInt() || System.nanoTime() > until) {
                assertThat(rows).as(nodeName).isNotEmpty().hasSize(made.getAsInt());
                return rows;
            }
            Thread.sleep(20);
        }
    }

    private static IntSupplier summariesOf(ScriptedLlm llm) {
        return () -> (int) llm.requests.stream().filter(ScriptedLlm::isSummary).count();
    }

    // 창 1100 − 출력 100 = 1000, 임계 0.8 → 마지막 도구 회차의 900 토큰이 압축을 부른다.
    private static ScriptedLlm foldingLlm(Supplier<LlmResponse> summary) {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, 1100, 100)) {
            @Override
            public CompletableFuture<LlmResponse> callLLM(String nodeName, LlmRequest request, String generationId,
                                                          String workflowId) {
                if (!isSummary(request)) {
                    return super.callLLM(nodeName, request, generationId, workflowId);
                }
                requests.add(request);
                try {
                    return CompletableFuture.completedFuture(summary.get());
                } catch (RuntimeException e) {
                    return CompletableFuture.failedFuture(e);
                }
            }
        }.thenLoad("lookup");
        for (int i = 1; i <= 3; i++) {
            String id = "call-" + i;
            int input = i == 3 ? 900 : 100;
            llm.then(req -> ScriptedLlm.withUsage(LlmResponse.ofToolCalls(
                    List.of(ScriptedLlm.call(id, "lookup", Map.of("q", id))), null, "raw"), input));
        }
        return llm.thenText("done");
    }

    @Test
    void theCallThatFoldsTheConversationKeepsWhatItWasSentWhatItWroteAndItsTokens() throws Exception {
        String written = "{\"summary\":\"## Goal\\nfolded earlier work\"}";
        ScriptedLlm llm = foldingLlm(() -> ScriptedLlm.withUsage(LlmResponse.ofText(written, "raw"), 70));

        String workflow = workflowId(run(llm, followUps(false), "dig into it"));

        Map<String, Object> call = awaitCalls(workflow, "compactionCall", summariesOf(llm)).get(0);
        assertThat(call.get("node_status")).isEqualTo("completed");
        assertThat(call.get("model")).isEqualTo("scripted");
        assertThat(((Number) call.get("total_tokens")).intValue()).isEqualTo(80);
        String generation = (String) call.get("generation_id");
        assertThat(generationField(generation, "output")).isEqualTo(written);
        Map<String, String> input = StoredGenerationInputs.of(store, generation);
        assertThat(input.get("systemPrompt")).contains("summarization agent");
        assertThat(input.get("messages")).contains("dig into it");
        // 요약 호출이 끼어도 뒤 회차의 입력은 그대로 되살아난다.
        List<Map<String, Object>> rounds = nodes(workflow, "llmCall");
        String last = jdbc.queryForObject("SELECT source_id FROM quring_node WHERE node_id = ?", String.class,
                rounds.get(rounds.size() - 1).get("node_id"));
        assertThat(StoredGenerationInputs.of(store, last).get("messages")).contains("folded earlier work");
    }

    @Test
    void aFoldingCallThatFailedIsKeptWithItsInputAndTheTurnStillCompletes() throws Exception {
        ScriptedLlm llm = foldingLlm(() -> {
            throw new IllegalArgumentException("no summary");
        });

        SessionRestoreTest.EventCollector events = run(llm, followUps(false), "dig into it");

        assertThat(events.of(OrchestratorEvent.WorkflowCompleted.class).get(0).status())
                .isEqualTo(WorkflowStatus.COMPLETED);
        Map<String, Object> call = awaitCalls(workflowId(events), "compactionCall", summariesOf(llm)).get(0);
        assertThat(call.get("node_status")).isEqualTo("failed");
        assertThat(call.get("failure_category")).isEqualTo("IllegalArgumentException");
        assertThat(StoredGenerationInputs.of(store, (String) call.get("generation_id")).get("messages"))
                .contains("dig into it");
    }

    @Test
    void theFollowUpQuestionsCallIsKeptOnTheTurnItReadsApartFromTheTurnsRounds() throws Exception {
        ScriptedLlm llm = llm().thenText("42").thenText("[\"by region?\"]");

        String workflow = workflowId(run(llm, followUps(true), "revenue?"));

        Map<String, Object> call = awaitCall(workflow, "followUpsCall");
        assertThat(generationField((String) call.get("generation_id"), "output")).isEqualTo("[\"by region?\"]");
        assertThat(StoredGenerationInputs.of(store, (String) call.get("generation_id")).get("messages"))
                .contains("revenue?");
        assertThat(nodes(workflow, "llmCall")).hasSize(1);
    }

    @Test
    void aSupportCallThatCannotBeWrittenDoesNotFailTheTurn() throws Exception {
        String session = "conv-" + UUID.randomUUID();
        String workflow = "workflow-" + UUID.randomUUID().toString().substring(0, 8);
        store.open(session, null, "nativeloop", "owner-1");
        WorkflowLog log = store.beginWorkflow(session, workflow, e -> { });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));

        // node_name 칸보다 긴 이름이라 DB 가 거절한다.
        log.supportCall("x".repeat(100), new WorkflowRecorder.Generation(UUID.randomUUID().toString(), "m", 1, 1, 2,
                "ok", null));
        log.supportCall("compactionCall", new WorkflowRecorder.Generation(UUID.randomUUID().toString(), "m", 1, 1, 2,
                "ok", null));
        awaitCall(workflow, "compactionCall");
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        assertThat(log.failed()).isFalse();
        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?",
                String.class, workflow)).isEqualTo("completed");
    }
}
