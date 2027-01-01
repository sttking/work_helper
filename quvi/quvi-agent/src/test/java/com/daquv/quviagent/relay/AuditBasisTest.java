package com.daquv.quviagent.relay;

import static com.daquv.quviagent.relay.AuditEntry.Action.CONFIRMATION_APPROVED;
import static com.daquv.quviagent.relay.AuditEntry.Action.CONFIRMATION_REJECTED;
import static com.daquv.quviagent.relay.AuditEntry.Action.CONFIRMATION_REQUESTED;
import static com.daquv.quviagent.relay.AuditEntry.Action.TOOL_RESULT;
import static com.daquv.quviagent.relay.AuditEntry.Basis.LIMIT;
import static com.daquv.quviagent.relay.AuditEntry.Basis.PERSON;
import static com.daquv.quviagent.relay.AuditEntry.Basis.RULE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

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
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — the lines of a tool call tell a person's press, a rule that asks nothing and an organization's limit apart: a tool a
 * Group closed is a blocked line, a card a Group made is asked on its limit, and a person's own no is an answer, not a block.
 *
 * Purpose: invariant
 * Rule: BND-I5, BND-I6, BND-C1
 */
class AuditBasisTest {

    private HttpServer server;
    private final List<AuditEntry> lines = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-28T00:00:00Z")), lines::add);

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", AuditBasisTest::handle);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static void handle(HttpExchange ex) throws IOException {
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        Object result = Map.of();
        if ("tools/list".equals(request.path("method").asText())) {
            result = Map.of("tools", List.of(tool("open"), tool("asked"), tool("closed")));
        } else if ("tools/call".equals(request.path("method").asText())) {
            result = Map.of("content", List.of(Map.of("type", "text", "text", "served")));
        }
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private static Map<String, Object> tool(String name) {
        return Map.of("name", name, "description", name, "inputSchema", Map.of("type", "object"));
    }

    private void call(String tool, Decision decision) {
        GateWorkflow turn = new GateWorkflow() {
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
                if (event instanceof OrchestratorEvent.EntryStarted started && started.entry() instanceof Entry.Confirmation card) {
                    new Thread(() -> relay.decide(card.id(), decision, "ada")).start();
                }
            }

            @Override
            public String modelNote(String toolCallId) {
                return null;
            }
        };
        relay.gate("ada", "conv-1", HttpMcpClient.stateless(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), () -> "tok"),
                new ToolRules(Set.of("closed"), Set.of("asked"))).call(turn, "c1", tool, Map.of());
    }

    @Test
    void aToolNoRuleAsksAboutRanOnTheRule() {
        call("open", Decision.APPROVE);

        assertThat(lines).filteredOn(l -> l.action() == TOOL_RESULT).singleElement().satisfies(l -> {
            assertThat(l.basis()).isEqualTo(RULE);
            assertThat(l.blocked()).isFalse();
        });
    }

    @Test
    void aToolAGroupClosedIsABlockedLine() {
        call("closed", Decision.APPROVE);

        assertThat(lines).filteredOn(l -> l.action() == TOOL_RESULT).singleElement().satisfies(l -> {
            assertThat(l.basis()).isEqualTo(LIMIT);
            assertThat(l.blocked()).isTrue();
        });
    }

    @Test
    void aCardAGroupMadeIsAskedOnTheLimitAndWhatFollowsIsThePersons() {
        call("asked", Decision.APPROVE);
        assertThat(lines).filteredOn(l -> l.basis() != null).extracting(AuditEntry::action, AuditEntry::basis, AuditEntry::blocked)
                .containsExactly(tuple(CONFIRMATION_REQUESTED, LIMIT, false), tuple(CONFIRMATION_APPROVED, PERSON, false),
                        tuple(TOOL_RESULT, PERSON, false));

        lines.clear();
        call("asked", Decision.REJECT);
        assertThat(lines).filteredOn(l -> l.basis() != null).extracting(AuditEntry::action, AuditEntry::basis, AuditEntry::blocked)
                .as("a person's no is an answer")
                .containsExactly(tuple(CONFIRMATION_REQUESTED, LIMIT, false), tuple(CONFIRMATION_REJECTED, PERSON, false),
                        tuple(TOOL_RESULT, PERSON, false));
    }
}
