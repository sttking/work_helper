package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.fixture.LinkedTools;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.pccall.ControlPcTool;
import com.daquv.quviagent.pccall.LookAtPcTool;
import com.daquv.quviagent.pccall.PcCameraTool;
import com.daquv.quviagent.pccall.PcShellTool;
import com.daquv.quviagent.runtime.subagent.DelegateTool;
import com.daquv.quviagent.runtime.tool.AskUserQuestionTool;
import com.daquv.quviagent.runtime.tool.SkillTool;
import com.daquv.quviagent.runtime.tool.UpdatePlanTool;
import com.daquv.quviagent.runtime.tool.context.AddContextTool;
import com.daquv.quviagent.runtime.tool.context.DeleteContextTool;
import com.daquv.quviagent.runtime.tool.context.EditContextTool;
import com.daquv.quviagent.runtime.tool.context.GetContextTool;
import com.daquv.quviagent.runtime.tool.context.ListContextsTool;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.ops.DesktopLogTools;
import com.daquv.quviagent.trigger.TriggerTools;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — quvi-data is one MCP server that may be attached, not a condition of the conversation: with no quvi
 * address the session surface starts, a turn runs to the end on the LLM alone with no data tool offered, a person whose
 * account is not usable still does not start one (and the refusal is recorded), and a table in an answer is as if there
 * were none.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "quvi.agent.issuer.url=https://quring.example", "test.llm.model-type=vllm", "test.llm.model=test-model"})
class SessionWithoutQuviDataTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }

        @Bean
        AnsweringLlm answeringLlm() {
            return new AnsweringLlm();
        }

        @Bean
        @Primary
        Supplier<LlmClient> testLlm(AnsweringLlm llm) {
            return () -> llm;
        }
    }

    private static final String ADA = "Bearer https://idp.example/realm|ada";

    @LocalServerPort
    private int port;
    @Autowired
    private AnsweringLlm llm;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clean() {
        for (String table : List.of("quring_audit_log", "quring_text_store", "quring_node",
                "quring_event", "quring_session_member", "quring_generation",
                "quring_workflow", "quring_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quvi_user WHERE user_id = 'ada'");
        TestPermissions.account(jdbc, TestPeople.idOf(ADA));
        llm.offered.clear();
    }

    @Test
    void aTurnRunsOnTheLlmAloneAndOffersNoDataTool() throws Exception {
        String id = newSession();

        Reply said = post("/api/sessions/" + id + "/messages", ADA, "{\"text\":\"hello\"}");

        assertThat(said.status()).as(String.valueOf(said.body())).isEqualTo(200);
        assertThat(finishedWorkflow(id)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE session_id = ?"
                + " AND workflow_type = 'AGENT'", String.class, id)).isEqualTo("completed");
        assertThat(llm.offered).isNotEmpty();
        Set<String> builtIn = new HashSet<>(Set.of(AskUserQuestionTool.NAME, UpdatePlanTool.NAME, DelegateTool.NAME,
                SendRoomMessageTool.NAME, EditRoomTool.NAME, OpenAccountCardTool.NAME, WaitForTool.NAME,
                AnswerCardTool.NAME, LookAtScreenTool.NAME, ControlScreenTool.NAME, StartVoiceTool.NAME,
                EditMergeBlockTool.NAME, CallHumanTool.NAME, RingMyPhoneTool.NAME, PcCameraTool.NAME, PcShellTool.NAME, LookAtPcTool.NAME, ControlPcTool.NAME,
                "LoadTools", ListContextsTool.NAME, GetContextTool.NAME, AddContextTool.NAME, EditContextTool.NAME,
                DeleteContextTool.NAME));
        builtIn.addAll(TriggerTools.NAMES);
        // 화면의 설정·운영 영역 도구 — 읽거나 쓸 영역이 있는 사람의 턴에 선다.
        builtIn.addAll(AreaTools.NAMES);
        // 자기 PC 의 앱에 닿는 도구는 누구의 턴에나 선다.
        builtIn.addAll(DesktopLogTools.NAMES);
        // 트리거 도구만으로 서는 Product skill 이 있어 Skill 도구도 내장으로 선다.
        builtIn.add(SkillTool.NAME);
        assertThat(llm.offered).allSatisfy(names -> assertThat(names).as("only the built-in tools")
                .isSubsetOf(builtIn));
    }

    @Test
    void aPersonWhoseAccountIsNotUsableStillStartsNoTurn() throws Exception {
        String id = newSession();
        jdbc.update("UPDATE quvi_user SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = 'ada'");

        Reply refused = post("/api/sessions/" + id + "/messages", ADA, "{\"text\":\"hello\"}");

        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body().path("code").asText()).isEqualTo("auth.accountUnavailable");
        assertThat(llm.offered).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE actor = 'ada'"
                + " AND verb = 'TOKEN_REFUSED' AND target = 'run' AND allowed = 0", Integer.class)).isEqualTo(1);
    }

    @Test
    void aTableInAnAnswerIsAsIfThereWereNone() throws Exception {
        String id = newSession();
        // 데이터 표를 낸 호출 — quvi-data 가 붙어 있던 때의 기록과 같은 모양이다.
        String workflowId = "turn-with-table";
        WorkflowLog log = store.beginWorkflow(id, workflowId, TestPeople.idOf(ADA), e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflowId));
        log.emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.ToolCall("call-1", "AskData",
                Map.of("question", "sales by region"), "completed", "{}", Instant.now(), Instant.now(), null, null,
                null, List.of(new Entry.ResultTable("wf-quvi-1", 0, List.of("region", "sales"), 2, false)))));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflowId, WorkflowStatus.COMPLETED, null));

        Reply refused = get("/api/sessions/" + id + "/workflows/" + workflowId + "/nodes/call-1/tables/0", ADA);

        assertThat(refused.status()).isEqualTo(404);
        assertThat(refused.body().path("code").asText()).isEqualTo("table.notFound");
    }

    @Test
    void aScreenToolIsAsIfThereWereNone() throws Exception {
        String id = newSession();

        Reply refused = post("/api/sessions/" + id + "/screen/ShapedSql", ADA, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");

        assertThat(refused.status()).isEqualTo(404);
        assertThat(refused.body().path("code").asText()).isEqualTo("data.notFound");
    }

    // ===== 도우미 =====

    private String newSession() throws Exception {
        Reply created = post("/api/sessions", ADA, "{\"clientRequestId\":\"r-" + System.nanoTime() + "\"}");
        assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(200);
        return created.body().path("id").asText();
    }

    private String finishedWorkflow(String id) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            List<String> done = jdbc.queryForList("SELECT workflow_id FROM quring_workflow WHERE session_id = ?"
                    + " AND workflow_type = 'AGENT' AND workflow_status <> 'running'", String.class, id);
            if (!done.isEmpty()) {
                return done.get(0);
            }
            Thread.sleep(25);
        }
        throw new AssertionError("the turn did not finish");
    }

    private record Reply(int status, JsonNode body) {
    }

    private Reply get(String path, String auth) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", auth)
                .GET());
    }

    private Reply post(String path, String auth, String body) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", auth)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private Reply send(HttpRequest.Builder request) throws Exception {
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(),
                response.body().isBlank() ? null : JsonMappers.DEFAULT.readTree(response.body()));
    }

    /** 가짜 LLM — 무엇을 물어도 한 마디로 답하고, 부를 때마다 모델에게 내놓인 도구의 이름을 남긴다. */
    static final class AnsweringLlm extends LlmClient {

        final List<List<String>> offered = new CopyOnWriteArrayList<>();

        AnsweringLlm() {
            super(LlmConfig.builder().url("http://127.0.0.1:1").modelName("test-model").modelType("vllm")
                    .temperature(0).maxTokens(1000).streamingDefault(false).build(), new LlmHttpTransport());
        }

        @Override
        public CompletableFuture<LlmResponse> callLLM(String nodeName, LlmRequest request, String generationId,
                                                      String workflowId) {
            // 이름만 서는 도구(quvi 처럼 LoadTools 로 펼친다)까지 붙어 있는 것으로 본다.
            offered.add(LinkedTools.of(request));
            return CompletableFuture.completedFuture(LlmResponse.ofText("hello back", "raw"));
        }

        @Override
        public CompletableFuture<LlmResponse> callLLMStream(String nodeName, LlmRequest request,
                                                            Consumer<StreamChunk> onChunk, String generationId,
                                                            String workflowId) {
            return callLLM(nodeName, request, generationId, workflowId);
        }

        @Override
        public Optional<Integer> fetchContextWindow() {
            return Optional.empty();
        }
    }
}
