package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.common.LlmErrorTaxonomy;
import com.daquv.quviagent.llm.common.LlmResponseParseException;
import com.daquv.quviagent.ops.GetAgentLogTool;
import com.daquv.quviagent.ops.GetAgentWorkflowTraceTool;
import com.daquv.quviagent.ops.ListAgentWorkflowsTool;
import com.daquv.quviagent.ops.OperationTools;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.llm.NoModelException;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.store.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * incident — a turn died because the deployment had no model registered ("workflow crashed", 2026-12-19) and the fact was only in
 * the container log, so an operator had to leave the product to read it. A turn that ends in failure, or ends with the no-model
 * guidance line, is now readable with quring's own operation tools — the log ring's TURN FAILED event with its root cause, the
 * turn record's failure kind, and the trace that joins both — and a secret the cause carried does not come out.
 *
 * Rule: OBS-I14
 */
@SpringBootTest
class FailedTurnIsReadableByOperationToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SECRET = "token=sup3rs3cretvalue987";

    @Autowired
    private SessionStore store;
    @Autowired
    private OperationTools tools;

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private String conversation;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        conversation = "conv-" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private OrchestratorEvent.WorkflowCompleted ask(McpEntry entry, ScriptedLlm llm) throws Exception {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(),
                e -> com.daquv.quviagent.mcp.HttpMcpClient.stateless(e.address(), e.token()), Clock.systemUTC(), store);
        session = adapter.open(new OpenRequest(conversation, Optional.empty(), TurnSetup.NONE, Workspace.none(), entry,
                CredentialSource.none(), SandboxTier.TIER_0, "owner-1"));
        EventLog log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput("what is the secret question text"));
        log.await(e -> !log.of(OrchestratorEvent.WorkflowCompleted.class).isEmpty());
        return log.of(OrchestratorEvent.WorkflowCompleted.class).get(0);
    }

    // 실패의 종류는 턴이 끝났다는 사건 뒤에 쓰인다 — 사건만 기다리고 읽으면 아직 없을 수 있다.
    private void awaitFailureKind(String workflowId) throws Exception {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (System.nanoTime() < deadline) {
            JsonNode trace = call(handler(GetAgentWorkflowTraceTool.NAME, true), GetAgentWorkflowTraceTool.NAME,
                    Map.of("workflowId", workflowId)).path("data").path("body");
            if (trace.hasNonNull("failureKind")) {
                return;
            }
            Thread.sleep(20);
        }
    }

    private JsonNode call(ToolHandler handler, String name, Map<String, Object> args) throws Exception {
        return JSON.readTree(handler.execute(new WorkflowControl("workflow-1", e -> { }), "call-1", name, args));
    }

    private ToolHandler handler(String name, boolean admin) {
        return tools.handlers("admin-1", person -> admin, ZoneId.of("Asia/Seoul"), () -> 20_000).stream()
                .filter(h -> h.canHandle(name)).findFirst().orElseThrow();
    }

    @Test
    void aTurnThatEndedForWantOfAModelIsReadFromTheLogTheTurnRecordAndTheTrace() throws Exception {
        McpEntry entry = new McpEntry(mcp.address(), () -> {
            throw new NoModelException("No model is registered " + SECRET, true);
        });

        OrchestratorEvent.WorkflowCompleted done = ask(entry, new ScriptedLlm(ScriptedLlm.config(false, null, 1000)));

        assertThat(done.status()).as("the person is answered, the turn is not failed").isEqualTo(WorkflowStatus.COMPLETED);
        awaitFailureKind(done.workflowId());
        JsonNode log = call(handler(GetAgentLogTool.NAME, true), GetAgentLogTool.NAME,
                Map.of("sourceName", "agent", "command", "grep 'TURN FAILED' | grep " + done.workflowId()))
                .path("data");
        assertThat(log.path("output").asText())
                .contains("TURN FAILED workflow=" + done.workflowId() + " session=" + conversation + " user=")
                .contains("kind=no-model").contains("NoModelException: No model is registered")
                .doesNotContain("sup3rs3cretvalue987").doesNotContain("secret question text");

        JsonNode listed = call(handler(ListAgentWorkflowsTool.NAME, true), ListAgentWorkflowsTool.NAME,
                Map.of("sessionId", conversation, "failed", true)).path("data").path("body");
        assertThat(listed.path("totalElements").asLong()).isEqualTo(1);
        assertThat(listed.path("workflows").get(0).path("workflowId").asText()).isEqualTo(done.workflowId());
        assertThat(listed.path("workflows").get(0).path("failureKind").asText()).isEqualTo("no-model");
        assertThat(listed.path("workflows").get(0).path("status").asText()).isEqualTo("completed");

        String traceText = handler(GetAgentWorkflowTraceTool.NAME, true).execute(new WorkflowControl("workflow-1", e -> { }), "call-2",
                GetAgentWorkflowTraceTool.NAME, Map.of("workflowId", done.workflowId()));
        JsonNode trace = JSON.readTree(traceText).path("data").path("body");
        assertThat(trace.path("failureKind").asText()).isEqualTo("no-model");
        assertThat(trace.path("sessionId").asText()).isEqualTo(conversation);
        assertThat(trace.path("logEvents").toString()).contains("TURN FAILED").contains("kind=no-model");
        assertThat(traceText).doesNotContain("sup3rs3cretvalue987").doesNotContain("secret question text");
    }

    @Test
    void aTurnThatCrashedIsAFailedTurnWithItsKindAndItsCause() throws Exception {
        McpEntry entry = new McpEntry(mcp.address(), () -> {
            throw new IllegalStateException("outer", new IllegalArgumentException("registry is empty " + SECRET));
        });

        OrchestratorEvent.WorkflowCompleted done = ask(entry, new ScriptedLlm(ScriptedLlm.config(false, null, 1000)));

        assertThat(done.status()).isEqualTo(WorkflowStatus.FAILED);
        awaitFailureKind(done.workflowId());
        JsonNode listed = call(handler(ListAgentWorkflowsTool.NAME, true), ListAgentWorkflowsTool.NAME,
                Map.of("sessionId", conversation, "failed", true)).path("data").path("body");
        assertThat(listed.path("workflows").get(0).path("failureKind").asText()).isEqualTo("crash");
        JsonNode log = call(handler(GetAgentLogTool.NAME, true), GetAgentLogTool.NAME,
                Map.of("sourceName", "agent", "command", "grep " + done.workflowId() + " | grep -c 'cause=IllegalArgumentException'"))
                .path("data");
        assertThat(log.path("output").asText().strip()).isEqualTo("1");
        JsonNode spike = call(handler(ListAgentWorkflowsTool.NAME, true), ListAgentWorkflowsTool.NAME,
                Map.of("view", "errorSpike")).path("data").path("body");
        assertThat(spike.path("window").asText()).isEqualTo("5m");
        assertThat(spike.path("errors").asLong()).isPositive();
    }

    @Test
    void aModelCallThatFailedWhileTheTurnRanIsKindLlmWithItsRootCause() throws Exception {
        OrchestratorEvent.WorkflowCompleted done = ask(new McpEntry(mcp.address(), () -> "human-token"),
                new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).then(request -> {
                    throw new LlmResponseParseException("the call failed", "vllm", new IllegalStateException("no such field"));
                }));

        assertThat(done.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(failureKindOf(done)).isEqualTo("llm");
        assertThat(failedEventOf(done)).contains("kind=llm cause=IllegalStateException: no such field");
    }

    @Test
    void aProvidersRefusalIsKindLlmWithoutTheBodyThatEchoesTheQuestion() throws Exception {
        String body = "{\"input\":\"what is the secret question text\"}";
        OrchestratorEvent.WorkflowCompleted done = ask(new McpEntry(mcp.address(), () -> "human-token"),
                new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).then(request -> {
                    throw LlmErrorTaxonomy.fromStatus("HTTP request failed: 401 - " + body, "vllm", 401, body,
                            new IllegalStateException("401 " + body));
                }));

        assertThat(failureKindOf(done)).isEqualTo("llm");
        assertThat(failedEventOf(done)).contains("kind=llm cause=LlmAuthenticationException: ")
                .contains("authentication failed (401)").doesNotContain("secret question text");
    }

    @Test
    void aTurnThatGaveUpOnEmptyResponsesIsKindLoop() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
        for (int i = 0; i < 10; i++) {
            llm.thenText("");
        }

        OrchestratorEvent.WorkflowCompleted done = ask(new McpEntry(mcp.address(), () -> "human-token"), llm);

        assertThat(done.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(failureKindOf(done)).isEqualTo("loop");
        assertThat(failedEventOf(done)).contains("kind=loop cause=The model returned an empty response.");
    }

    private String failureKindOf(OrchestratorEvent.WorkflowCompleted done) throws Exception {
        awaitFailureKind(done.workflowId());
        return call(handler(ListAgentWorkflowsTool.NAME, true), ListAgentWorkflowsTool.NAME,
                Map.of("sessionId", conversation, "failed", true)).path("data").path("body")
                .path("workflows").get(0).path("failureKind").asText();
    }

    private String failedEventOf(OrchestratorEvent.WorkflowCompleted done) throws Exception {
        return call(handler(GetAgentLogTool.NAME, true), GetAgentLogTool.NAME,
                Map.of("sourceName", "agent", "command", "grep 'TURN FAILED' | grep " + done.workflowId()))
                .path("data").path("output").asText();
    }

    @Test
    void aTurnThatCompletedIsNotAFailedTurn() throws Exception {
        McpEntry entry = new McpEntry(mcp.address(), () -> "human-token");

        OrchestratorEvent.WorkflowCompleted done = ask(entry,
                new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("hello"));

        assertThat(done.status()).isEqualTo(WorkflowStatus.COMPLETED);
        JsonNode failed = call(handler(ListAgentWorkflowsTool.NAME, true), ListAgentWorkflowsTool.NAME,
                Map.of("sessionId", conversation, "failed", true)).path("data").path("body");
        assertThat(failed.path("totalElements").asLong()).isZero();
        JsonNode all = call(handler(ListAgentWorkflowsTool.NAME, true), ListAgentWorkflowsTool.NAME,
                Map.of("sessionId", conversation)).path("data").path("body");
        assertThat(all.path("totalElements").asLong()).isEqualTo(1);
        assertThat(all.path("workflows").get(0).has("failureKind")).isFalse();
    }

    @Test
    void aPersonWhoIsNotASystemAdminReadsNoneOfIt() throws Exception {
        for (String name : OperationTools.NAMES) {
            JsonNode refused = call(handler(name, false), name, Map.of("sourceName", "agent", "workflowId", "x"));
            assertThat(refused.path("success").asBoolean()).as(name).isFalse();
            assertThat(refused.path("error").path("code").asText()).as(name).isEqualTo("NOT_AUTHORIZED");
        }
        assertThat(List.of(tools.definitions().size())).containsExactly(OperationTools.NAMES.size());
    }
}
