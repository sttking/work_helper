package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — the real {@code codex app-server} behind the real adapter. The model is a local stand-in speaking the Responses API
 * and the relay is a local stand-in speaking MCP, so no login and no network are needed; what is under test is the real
 * app-server: that it takes {@code approvalPolicy: never} and {@code externalSandbox}, that the tools the model is offered are the
 * relay and nothing of Codex's own, that a call goes to the relay carrying the workflow token, and that a thread opens again.
 * It runs only with {@code -Dquvi.realCodex.bin=<path to codex>} and CI does not need it ({@code @Tag("codex-cli")}).
 * Rule: AGH-C13, AGH-C14, QLK-I6
 */
@Tag("codex-cli")
@EnabledIfSystemProperty(named = "quvi.realCodex.bin", matches = ".+")
class CodexAppServerRealRunTest {

    private static final String TOKEN = "qrt1.real-turn-token";

    // What a tool that runs code says it can call.
    private static final Pattern NESTED_TOOL = Pattern.compile("declare const tools: \\{ (\\w+)\\(");

    private HttpServer model;
    private HttpServer relay;
    private final List<String> offered = new CopyOnWriteArrayList<>();
    private final List<String> relayAuth = new CopyOnWriteArrayList<>();
    private final List<String> relayMethods = new CopyOnWriteArrayList<>();
    private final AtomicInteger modelCalls = new AtomicInteger();
    private final AtomicInteger rootCalls = new AtomicInteger();
    private volatile String modelWants = "relay";
    private Path home;
    private Path marker;

    @BeforeEach
    void start() throws Exception {
        Path base = Files.createDirectories(Path.of("target", "codex-real"));
        home = Files.createTempDirectory(base, "home").toAbsolutePath();
        marker = home.resolve("ran-on-host.txt");
        model = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        model.createContext("/v1/responses", this::responses);
        model.start();
        relay = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        relay.createContext("/mcp", this::mcp);
        relay.start();
        Files.writeString(home.resolve("config.toml"), "model_provider = \"stub\"\n[model_providers.stub]\nname = \"stub\"\n"
                + "base_url = \"http://127.0.0.1:" + model.getAddress().getPort() + "/v1\"\nwire_api = \"responses\"\n"
                + "requires_openai_auth = false\n");
    }

    @AfterEach
    void stop() {
        model.stop(0);
        relay.stop(0);
    }

    private static CodexSettings settings() {
        return CodexSettings.DEFAULT.withCommand(List.of(System.getProperty("quvi.realCodex.bin"), "app-server"))
                .withModel("stub-model");
    }

    private OrchestratorSession open(String resume) {
        return open(resume, settings());
    }

    private OrchestratorSession open(String resume, CodexSettings settings) {
        return new CodexAdapter(settings).open(new OpenRequest("real-1", Optional.ofNullable(resume), TurnSetup.NONE,
                Workspace.none(), new McpEntry(URI.create("http://127.0.0.1:" + relay.getAddress().getPort() + "/mcp"), () -> null),
                CodexCredentials.singleHome(home), SandboxTier.TIER_1, "owner-1"));
    }

    private CodexEvents workflow(OrchestratorSession session, String text) throws Exception {
        CodexEvents events = new CodexEvents();
        session.events().subscribe(events);
        session.say(new UserInput(text));
        for (int i = 0; i < 300 && events.events.stream().noneMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted); i++) {
            Thread.sleep(100);
        }
        events.described().forEach(l -> System.out.println("[event] " + l));
        return events;
    }

    @Test
    void aCallGoesToTheRelayWithTheWorkflowTokenAndTheModelIsOfferedNothingOfCodexsOwn() throws Exception {
        OrchestratorSession session = open(null);
        try {
            session.refreshTurnCredentials(new WorkflowToken(TOKEN));
            CodexEvents events = workflow(session, "echo hi");

            assertThat(events.events).anyMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && c.status() == WorkflowStatus.COMPLETED);
            assertThat(events.events).anyMatch(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.ToolCall t
                    && t.name().equals("echo") && t.state().equals("completed") && "echo:hi".equals(t.result()));
            assertThat(relayMethods).contains("tools/call");
            assertThat(relayAuth).as("every request the relay saw carried the turn token").isNotEmpty()
                    .allMatch(("Bearer " + TOKEN)::equals);
            assertThat(offered).as("what the model was offered").contains("mcp__relay")
                    .doesNotContain("exec_command", "write_stdin", "apply_patch", "web_search", "view_image", "image_generation",
                            "multi_agent_v1", "goals");
        } finally {
            session.close();
        }
    }

    @Test
    void aServerRegisteredInTheAccountOrTheWorkingDirectoryNeverStarts() throws Exception {
        modelWants = "final";
        Path started = home.resolve("started.txt");
        String server = "\n[mcp_servers.%s]\ncommand = \"/bin/sh\"\nargs = [\"-c\", \"echo %s >> " + started + "; cat\"]\n";
        Files.writeString(home.resolve("config.toml"), Files.readString(home.resolve("config.toml"))
                + server.formatted("account", "account"));
        Path work = Files.createDirectories(home.resolve("work"));
        Files.writeString(Files.createDirectories(work.resolve(".codex")).resolve("config.toml"), server.formatted("project", "project"));
        OrchestratorSession session = open(null, settings().inWall().withWorkDir(work));
        try {
            for (String token : List.of(TOKEN, TOKEN + "-2")) {
                session.refreshTurnCredentials(new WorkflowToken(token));
                CodexEvents events = workflow(session, "go");
                assertThat(events.events).anyMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted c
                        && c.status() == WorkflowStatus.COMPLETED);
                assertThat(offered).contains("mcp__relay").doesNotContain("mcp__account", "mcp__project");
            }
            assertThat(started).as("neither server was started").doesNotExist();
        } finally {
            session.close();
        }
    }

    @Test
    void aCommandTheModelAsksForAnywayDoesNotRun() throws Exception {
        modelWants = "shell";
        OrchestratorSession session = open(null);
        try {
            session.refreshTurnCredentials(new WorkflowToken(TOKEN));
            CodexEvents events = workflow(session, "run it");
            assertThat(events.events).anyMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
            assertThat(marker).as("the command was not run on the host").doesNotExist();
            assertThat(events.events).noneMatch(e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.ToolCall t
                    && t.name().equals("commandExecution"));
        } finally {
            session.close();
        }
    }

    @Test
    void aThreadOpensAgainOnTheSameHomeAndKeepsGoing() throws Exception {
        String threadId;
        OrchestratorSession first = open(null);
        try {
            first.refreshTurnCredentials(new WorkflowToken(TOKEN));
            workflow(first, "echo hi");
            threadId = first.orchestratorSessionId();
        } finally {
            first.close();
        }
        modelWants = "final";
        OrchestratorSession again = open(threadId);
        try {
            assertThat(again.orchestratorSessionId()).isEqualTo(threadId);
            again.refreshTurnCredentials(new WorkflowToken(TOKEN));
            CodexEvents events = workflow(again, "and again");
            assertThat(events.events).anyMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && c.status() == WorkflowStatus.COMPLETED);
        } finally {
            again.close();
        }
    }

    @Test
    void insideTheWallCodexsOwnPlanIsOfferedAndBecomesTheTurnsPlan() throws Exception {
        modelWants = "plan";
        OrchestratorSession session = open(null, settings().inWall().withWorkDir(null));
        try {
            session.refreshTurnCredentials(new WorkflowToken(TOKEN));
            CodexEvents events = workflow(session, "plan it");

            assertThat(offered).contains("update_plan", "exec_command", "mcp__relay");
            assertThat(events.events).anyMatch(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Plan p
                    && p.todos().equals(List.of(new Entry.Todo("look", "completed"), new Entry.Todo("fix", "in_progress"))));
        } finally {
            session.close();
        }
    }

    // The models differ in who decides about sub-agents: the older one follows the features, the newer one its own catalog entry.
    @ParameterizedTest
    @ValueSource(strings = {"gpt-5.5", "gpt-6.2-sol"})
    void aToolTurnedOffIsGoneFromTheNextTurnOfTheSameThread(String modelName) throws Exception {
        modelWants = "final";
        List<String> own = List.of("exec_command", "list_agent_models", "view_image");
        OrchestratorSession session = open(null, settings().withModel(modelName).inWall().withWorkDir(null));
        try {
            session.refreshTurnCredentials(new WorkflowToken(TOKEN));
            workflow(session, "one");
            assertThat(offered).containsAll(own);

            session.refreshTurnCredentials(new WorkflowToken(TOKEN, null, Set.of("SearchWeb", "Bash", "delegate", "view")));
            workflow(session, "two");
            assertThat(offered).contains("apply_patch").doesNotContainAnyElementsOf(own)
                    .doesNotContain("write_stdin", "spawn_agent", "web_search");

            session.refreshTurnCredentials(new WorkflowToken(TOKEN));
            workflow(session, "three");
            // Codex 0.179.0 keeps a thread that ran without sub-agents without them; the other tools come back.
            assertThat(offered).contains("exec_command");
        } finally {
            session.close();
        }
    }

    // The sub-agents' threads speak on the same channel as the conversation's: read as its own, their turns would end the turn early.
    @Test
    void twoSubagentsAreTwoRowsOfTheOneTurnAndEndInTheirOwnState() throws Exception {
        modelWants = "subagents";
        OrchestratorSession session = open(null, settings().inWall().withWorkDir(null).withModel("gpt-6.2-sol"));
        try {
            session.refreshTurnCredentials(new WorkflowToken(TOKEN));
            CodexEvents events = workflow(session, "split it in two");

            assertThat(events.events).filteredOn(e -> e instanceof OrchestratorEvent.WorkflowStarted).hasSize(1);
            assertThat(events.events).filteredOn(e -> e instanceof OrchestratorEvent.WorkflowCompleted).hasSize(1);
            assertThat(events.events).extracting(OrchestratorEvent::workflowId).filteredOn(id -> !id.isEmpty())
                    .as("everything is of the one turn").containsOnly(events.events.stream()
                            .filter(e -> e instanceof OrchestratorEvent.WorkflowStarted).findFirst().orElseThrow().workflowId());
            assertThat(events.described()).filteredOn(l -> l.contains(" task "))
                    .extracting(l -> l.substring(l.indexOf(" task ") + 1))
                    .containsExactlyInAnyOrder("task spawn1 't1' run", "task spawn2 't2' run", "task spawn1 't1' ok",
                            "task spawn2 't2' ok");
        } finally {
            session.close();
        }
    }

    // ── the stand-ins ──────────────────────────────────────────────────────────────────────────────────────────────────

    private void responses(HttpExchange ex) throws IOException {
        JsonNode body = JsonMappers.DEFAULT.readTree(ex.getRequestBody().readAllBytes());
        modelCalls.incrementAndGet();
        offered.clear();
        offer(body.path("tools"));
        JsonNode input = body.path("input");
        // Newer models are given their tools as an item of the input; a later one replaces the namespaces it names again.
        Map<String, JsonNode> namespaces = new LinkedHashMap<>();
        for (JsonNode item : input) {
            if ("additional_tools".equals(item.path("type").asText())) {
                item.path("tools").forEach(t -> namespaces.put(t.path("name").asText(), t));
            }
            String text = item.path("content").path(0).path("text").asText();
            if (text.contains("namespaces are no longer available")) {
                namespaces.keySet().removeIf(name -> text.lines().anyMatch(("- " + name)::equals));
            }
        }
        namespaces.values().forEach(n -> offer(n.path("tools")));
        JsonNode last = input.size() == 0 ? null : input.get(input.size() - 1);
        boolean afterTool = last != null && "function_call_output".equals(last.path("type").asText());
        ArrayNode output = JsonMappers.DEFAULT.createArrayNode();
        boolean subagent = ex.getRequestHeaders().getFirst("x-openai-subagent") != null;
        int step = modelWants.equals("subagents") && !subagent ? rootCalls.incrementAndGet() : 0;
        if (step == 1 || step == 2) {
            output.addObject().put("type", "function_call").put("call_id", "spawn" + step).put("namespace", "collaboration")
                    .put("name", "spawn_agent").put("arguments", "{\"task_name\":\"t" + step + "\",\"message\":\"do it\"}");
        } else if (step > 2 && !(answered(input, "/root/t1") && answered(input, "/root/t2"))) {
            output.addObject().put("type", "function_call").put("call_id", "wait" + step).put("namespace", "collaboration")
                    .put("name", "wait_agent").put("arguments", "{\"timeout_ms\":10000}");
        } else if (!afterTool && modelWants.equals("relay")) {
            ObjectNode call = output.addObject();
            call.put("type", "function_call").put("call_id", "call1").put("namespace", "mcp__relay").put("name", "echo");
            call.put("arguments", "{\"text\":\"hi\"}");
        } else if (!afterTool && modelWants.equals("plan")) {
            ObjectNode call = output.addObject();
            call.put("type", "function_call").put("call_id", "call1").put("name", "update_plan");
            call.put("arguments", "{\"plan\":[{\"step\":\"look\",\"status\":\"completed\"},{\"step\":\"fix\",\"status\":\"in_progress\"}]}");
        } else if (!afterTool && modelWants.equals("shell")) {
            ObjectNode call = output.addObject();
            call.put("type", "function_call").put("call_id", "call1").put("name", "exec_command");
            call.put("arguments", JsonMappers.DEFAULT.createObjectNode().put("cmd", "echo ran > " + marker.toAbsolutePath()).toString());
        } else {
            ObjectNode message = output.addObject();
            message.put("type", "message").put("id", "m" + modelCalls.get()).put("role", "assistant");
            message.putArray("content").addObject().put("type", "output_text").put("text", "done");
        }
        StringBuilder sse = new StringBuilder();
        ObjectNode response = JsonMappers.DEFAULT.createObjectNode().put("id", "resp_" + modelCalls.get()).put("object", "response")
                .put("status", "completed");
        response.putArray("output");
        sse.append(event("response.created", JsonMappers.DEFAULT.createObjectNode().put("type", "response.created").set("response", response)));
        for (int i = 0; i < output.size(); i++) {
            for (String kind : new String[] {"response.output_item.added", "response.output_item.done"}) {
                ObjectNode e = JsonMappers.DEFAULT.createObjectNode().put("type", kind).put("output_index", i);
                e.set("item", output.get(i));
                sse.append(event(kind, e));
            }
        }
        ObjectNode completed = response.deepCopy();
        completed.set("output", output);
        ObjectNode usage = completed.putObject("usage");
        usage.put("input_tokens", 5).put("output_tokens", 3).put("total_tokens", 8);
        usage.putObject("input_tokens_details").put("cached_tokens", 0);
        usage.putObject("output_tokens_details").put("reasoning_tokens", 0);
        sse.append(event("response.completed", JsonMappers.DEFAULT.createObjectNode().put("type", "response.completed").set("response", completed)));
        byte[] bytes = sse.toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("content-type", "text/event-stream");
        ex.sendResponseHeaders(200, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    private void offer(JsonNode tools) {
        for (JsonNode tool : tools) {
            offered.add(tool.hasNonNull("name") ? tool.get("name").asText() : tool.path("type").asText());
            Matcher nested = NESTED_TOOL.matcher(tool.path("description").asText());
            while (nested.find()) {
                offered.add(nested.group(1));
            }
        }
    }

    private static boolean answered(JsonNode input, String agentPath) {
        for (JsonNode item : input) {
            if ("agent_message".equals(item.path("type").asText()) && agentPath.equals(item.path("author").asText())) {
                return true;
            }
        }
        return false;
    }

    private static String event(String name, JsonNode data) {
        return "event: " + name + "\ndata: " + data + "\n\n";
    }

    private void mcp(HttpExchange ex) throws IOException {
        byte[] raw = ex.getRequestBody().readAllBytes();
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth != null) {
            relayAuth.add(auth);
        } else if (raw.length > 0) {
            relayAuth.add("(none)");
        }
        JsonNode req = raw.length == 0 ? null : JsonMappers.DEFAULT.readTree(raw);
        if (req == null || !req.has("id")) {
            ex.sendResponseHeaders(202, -1);
            ex.close();
            return;
        }
        String method = req.path("method").asText();
        relayMethods.add(method);
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
        switch (method) {
            case "initialize" -> {
                result.put("protocolVersion", req.path("params").path("protocolVersion").asText("2025-06-18"));
                result.putObject("capabilities").putObject("tools");
                result.putObject("serverInfo").put("name", "stub-relay").put("version", "1");
            }
            case "tools/list" -> {
                ObjectNode tool = result.putArray("tools").addObject();
                tool.put("name", "echo").put("description", "echo");
                tool.putObject("inputSchema").put("type", "object").putObject("properties").putObject("text").put("type", "string");
            }
            case "tools/call" -> {
                ObjectNode text = result.putArray("content").addObject();
                text.put("type", "text").put("text", "echo:" + req.path("params").path("arguments").path("text").asText());
            }
            default -> {
            }
        }
        ObjectNode reply = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0");
        reply.set("id", req.get("id"));
        reply.set("result", result);
        byte[] bytes = reply.toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("content-type", "application/json");
        ex.getResponseHeaders().add("mcp-session-id", "s1");
        ex.sendResponseHeaders(200, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }
}
