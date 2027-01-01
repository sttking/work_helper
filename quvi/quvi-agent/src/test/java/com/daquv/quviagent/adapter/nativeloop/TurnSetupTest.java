package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolRules;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — what a conversation runs with reaches its turns: the model name and the effort it chose ride on every
 * request to the deployment's provider, and a tool the Groups turn off is neither offered to the model nor run when the
 * model calls it anyway, wherever the tool comes from — judged at each turn, for the person who opened that turn.
 *
 * Rule: AGH-I27
 */
class TurnSetupTest {

    private final List<JsonNode> chats = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws IOException {
        mcp = new FakeMcpServer();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
        server.stop(0);
    }

    private void respond(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (exchange.getRequestURI().getPath().endsWith("/chat/completions")) {
            chats.add(new ObjectMapper().readTree(body));
        }
        byte[] bytes = ("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"},"
                + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,"
                + "\"total_tokens\":2}}").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private void open(LlmClient llm, TurnSetup setup) {
        open(llm, setup, (person, universe) -> ToolRules.NONE);
    }

    private void open(LlmClient llm, TurnSetup setup, BiFunction<String, Long, ToolRules> rules) {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT).withToolRules(rules).open(new OpenRequest("conv-1",
                Optional.empty(), setup, Workspace.none(), new McpEntry(mcp.address(), () -> "t", person -> "t"),
                CredentialSource.none(), SandboxTier.TIER_0, "owner-1"));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private void turn() throws InterruptedException {
        turnOf("owner-1");
    }

    private void turnOf(String person) throws InterruptedException {
        int done = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
        session.say(new UserInput("hi", person));
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() > done);
    }

    private static ToolRules off(String... tools) {
        return new ToolRules(Set.of(tools), Set.of());
    }

    private LlmClient deployment() {
        return new LlmClient(LlmConfig.builder().url("http://127.0.0.1:" + server.getAddress().getPort())
                .modelName("Qwen/Qwen4-35B-A3B-FP8").modelType("vllm").temperature(0).maxTokens(256)
                .streamingDefault(false).contextWindowTokens(32_000).build(), new LlmHttpTransport());
    }

    @Test
    void theChosenModelAndEffortRideOnTheDeploymentsProvider() throws Exception {
        open(deployment(), new TurnSetup("Qwen/Qwen4-122B-A10B", "high", null));

        turn();

        assertThat(chats).isNotEmpty().allSatisfy(body -> {
            assertThat(body.path("model").asText()).isEqualTo("Qwen/Qwen4-122B-A10B");
            assertThat(body.path("chat_template_kwargs").path("reasoning_effort").asText()).isEqualTo("xhigh");
        });
    }

    @Test
    void withoutThemTheDeploymentsModelRunsAsConfigured() throws Exception {
        open(deployment(), TurnSetup.NONE);

        turn();

        assertThat(chats).isNotEmpty().allSatisfy(body -> {
            assertThat(body.path("model").asText()).isEqualTo("Qwen/Qwen4-35B-A3B-FP8");
            assertThat(body.path("chat_template_kwargs").path("reasoning_effort").asText()).isNotEqualTo("xhigh");
        });
    }

    @Test
    void aToolTheGroupsTurnOffIsNotOfferedAndNotRunWhenCalledAnyway() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenTool("c1", "lookup", Map.of("q", "x"))
                .thenTool("c2", "AskUserQuestion", Map.of("question", "which?"))
                .thenText("done");
        open(llm, TurnSetup.NONE, (person, universe) -> off("lookup", "AskUserQuestion", "delegate"));

        turn();

        assertThat(llm.requests.get(0).getTools()).extracting(ToolDefinition::getName)
                .doesNotContain("lookup", "AskUserQuestion", "delegate");
        assertThat(ScriptedLlm.linkedTools(llm.requests.get(0))).contains("slow", "odd").doesNotContain("lookup");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(1)).get(0)).contains("TOOL_NOT_AVAILABLE");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("TOOL_NOT_AVAILABLE");
        assertThat(mcp.calls).isEmpty();
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .noneMatch(e -> e instanceof Entry.Question);
    }

    @Test
    void anotherParticipantsTurnRunsUnderTheirOwnGroups_notTheMakers() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenText("maker")
                .thenTool("c1", "delegate", Map.of("task", "x"))
                .thenText("participant");
        open(llm, TurnSetup.NONE, (person, universe) -> "owner-1".equals(person) ? off("AskUserQuestion") : off("delegate"));

        turnOf("owner-1");
        turnOf("user2");

        assertThat(offered(llm, 0)).contains("delegate").doesNotContain("AskUserQuestion");
        assertThat(offered(llm, 1)).contains("AskUserQuestion").doesNotContain("delegate");
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(0)).contains("TOOL_NOT_AVAILABLE");
    }

    @Test
    void aToolAGroupTurnsOffWhileTheSessionIsOpenIsGoneFromTheNextTurn() throws Exception {
        AtomicReference<ToolRules> now = new AtomicReference<>(ToolRules.NONE);
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("one").thenText("two");
        open(llm, TurnSetup.NONE, (person, universe) -> now.get());

        turn();
        now.set(off("delegate"));
        turn();

        assertThat(offered(llm, 0)).contains("delegate");
        assertThat(offered(llm, 1)).doesNotContain("delegate");
    }

    private static List<String> offered(ScriptedLlm llm, int request) {
        return llm.requests.get(request).getTools().stream().map(ToolDefinition::getName).toList();
    }
}
