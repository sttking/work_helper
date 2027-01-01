package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — what the Groups that apply to a turn put on tools holds at the gate every model call passes: a tool they
 * turn off is neither offered to the model nor called, and a tool they make ask first is called only after the turn's
 * person approves the write-confirmation card, never when the card is rejected — even when the server itself asks
 * nothing — and under the name a tool carries when two attached servers offer it.
 *
 * Rule: PID-I31
 */
class GroupToolRulesTest {

    private static final JsonNode SCHEMA = JsonMappers.DEFAULT.valueToTree(Map.of("type", "object"));

    private HttpServer server;
    private final List<String> called = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-16T00:00:00Z")),
            AuditLog.none());

    @BeforeEach
    void startFakeQuvi() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        server.start();
    }

    @AfterEach
    void stopFakeQuvi() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        Object result = Map.of();
        if ("tools/list".equals(request.path("method").asText())) {
            result = Map.of("tools", List.of(tool("ListTables"), tool("ExecuteSql"), tool("SaveResult")));
        } else if ("tools/call".equals(request.path("method").asText())) {
            String name = request.path("params").path("name").asText();
            called.add(name);
            result = Map.of("content", List.of(Map.of("type", "text", "text", "served " + name)));
        }
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(
                Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private static Map<String, Object> tool(String name) {
        return Map.of("name", name, "description", name, "inputSchema", SCHEMA);
    }

    /** 확인 카드가 서면 곧 사람의 결정을 보낸다. */
    private final class Deciding implements GateWorkflow {
        private final Decision decision;
        final List<String> cards = new CopyOnWriteArrayList<>();

        Deciding(Decision decision) {
            this.decision = decision;
        }

        @Override
        public String workflowId() {
            return "turn-1";
        }

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void emit(OrchestratorEvent event) {
            if (event instanceof OrchestratorEvent.EntryStarted started
                    && started.entry() instanceof Entry.Confirmation card) {
                cards.add(card.tool());
                Thread decide = new Thread(() -> relay.decide(card.id(), decision, "ada"));
                decide.start();
            }
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    }

    private ToolGate gate() {
        return relay.gate("ada", "conv-1", HttpMcpClient.stateless(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), () -> "tok"),
                new ToolRules(Set.of("ExecuteSql"), Set.of("SaveResult")));
    }

    @Test
    void aToolTheGroupsTurnOffIsNeitherOfferedNorCalled() {
        ToolGate gate = gate();

        assertThat(gate.listTools()).extracting(McpToolSpec::name).containsExactly("ListTables", "SaveResult");
        assertThat(gate.offers("ExecuteSql")).isFalse();
        String answer = gate.call(new Deciding(Decision.APPROVE), "c1", "ExecuteSql", Map.of("sql", "SELECT 1"));

        assertThat(ToolResponse.isError(answer)).isTrue();
        assertThat(called).doesNotContain("ExecuteSql");
    }

    @Test
    void aToolTheGroupsMakeAskFirstRunsOnlyAfterThePersonApproves() {
        Deciding approving = new Deciding(Decision.APPROVE);
        assertThat(gate().call(approving, "c1", "SaveResult", Map.of())).isEqualTo("served SaveResult");
        assertThat(approving.cards).containsExactly("SaveResult");

        Deciding rejecting = new Deciding(Decision.REJECT);
        String refused = gate().call(rejecting, "c2", "SaveResult", Map.of());
        assertThat(ToolResponse.isError(refused)).isTrue();
        assertThat(called).containsExactly("SaveResult");

        Deciding untouched = new Deciding(Decision.APPROVE);
        assertThat(gate().call(untouched, "c3", "ListTables", Map.of())).isEqualTo("served ListTables");
        assertThat(untouched.cards).as("a tool no Group names asks nothing").isEmpty();
    }

    @Test
    void aRuleOnAToolHoldsWhenTwoAttachedServersMadeItsNameCarryTheServer() {
        ToolRules rules = new ToolRules(Set.of("ExecuteSql"), Set.of("SaveResult"));

        assertThat(rules.turnsOff("quvi-data__ExecuteSql")).isTrue();
        assertThat(rules.asksFirst("tickets__SaveResult")).isTrue();
        assertThat(rules.turnsOff("ListTables")).isFalse();
    }
}
