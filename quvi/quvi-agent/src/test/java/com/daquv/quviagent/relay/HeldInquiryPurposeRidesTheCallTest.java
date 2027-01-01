package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.identity.InquiryPurposeHolds;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: boundary — 사람이 화면에서 고른 조회 목적은 token 이 아니라 호출의 {@code inquiryPurpose} 인자로 quvi-data 에 닿는다. 서버가
 * 그 인자를 밝힌 도구(조회 목적을 받는 Universe)의 호출에만 실리고, 밝히지 않은 서버(받지 않는 Universe)의 호출은 달라지지 않는다.
 * 사람이 고른 것이 모델이 지은 값을 이기고, 조회마다 고르는 목적은 한 호출에 실리면 버려진다.
 *
 * Rule: IP-I4
 */
class HeldInquiryPurposeRidesTheCallTest {

    private static final String PERSON = "user1";

    private HttpServer server;
    private final List<JsonNode> calls = new CopyOnWriteArrayList<>();
    private volatile boolean declared = true;
    private final InquiryPurposeHolds holds = new InquiryPurposeHolds();

    @BeforeEach
    void startFakeQuviData() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        server.start();
    }

    @AfterEach
    void stopFakeQuviData() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        Object result;
        if ("tools/list".equals(request.path("method").asText())) {
            Map<String, Object> properties = declared
                    ? Map.of("question", Map.of("type", "string"), "inquiryPurpose", Map.of("type", "object"))
                    : Map.of("question", Map.of("type", "string"));
            result = Map.of("tools", List.of(Map.of("name", "AskData",
                    "inputSchema", Map.of("type", "object", "properties", properties))));
        } else {
            calls.add(request.path("params").path("arguments"));
            result = Map.of("content", List.of(Map.of("type", "text", "text", "{}")));
        }
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(
                Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private ToolGate gate() {
        URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        relay.purposes(person -> holds.take(person).map(h -> Map.<String, Object>of("code", h.code(), "reason", h.reason()))
                .orElse(null));
        ToolGate gate = relay.gate(PERSON, "s-1", HttpMcpClient.stateless(address, () -> "token"));
        gate.listTools();
        return gate;
    }

    private void hold(String code, boolean oneShot) {
        holds.hold(PERSON, new InquiryPurposeHolds.Held("login-1", code, code, "because", "inquiryPurpose",
                "inquiryPurposeReason", "2026-12-17T00:00:00", oneShot));
    }

    private void ask(ToolGate gate, Map<String, Object> arguments) {
        gate.call(new GateWorkflow() {
            public String workflowId() {
                return "wf-1";
            }

            public boolean isCancelled() {
                return false;
            }

            public void emit(OrchestratorEvent event) {
            }

            public String modelNote(String toolCallId) {
                return null;
            }
        }, "call-1", "AskData", arguments);
    }

    @Test
    void theHeldPurposeRidesACallWhoseToolDeclaresTheArgument() {
        hold("MARKETING", false);

        ask(gate(), Map.of("question", "sales"));

        assertThat(calls.get(0).path("inquiryPurpose").path("code").asText()).isEqualTo("MARKETING");
        assertThat(calls.get(0).path("inquiryPurpose").path("reason").asText()).isEqualTo("because");
    }

    @Test
    void nothingRidesWhereTheServerDoesNotDeclareTheArgument() {
        declared = false;
        hold("MARKETING", false);

        ask(gate(), Map.of("question", "sales"));

        assertThat(calls.get(0).has("inquiryPurpose")).isFalse();
    }

    @Test
    void thePersonsChoiceWinsOverWhatTheModelWrote() {
        hold("MARKETING", false);

        ask(gate(), Map.of("question", "sales", "inquiryPurpose", Map.of("code", "ANALYSIS")));

        assertThat(calls.get(0).path("inquiryPurpose").path("code").asText()).isEqualTo("MARKETING");
    }

    @Test
    void aModelsOwnValueStandsWhenThePersonHoldsNone() {
        ask(gate(), Map.of("question", "sales", "inquiryPurpose", Map.of("code", "ANALYSIS")));

        assertThat(calls.get(0).path("inquiryPurpose").path("code").asText()).isEqualTo("ANALYSIS");
    }

    @Test
    void aPurposeChosenForOneInquiryRidesOneCall() {
        hold("MARKETING", true);
        ToolGate gate = gate();

        ask(gate, Map.of("question", "one"));
        ask(gate, Map.of("question", "two"));

        assertThat(calls.get(0).path("inquiryPurpose").path("code").asText()).isEqualTo("MARKETING");
        assertThat(calls.get(1).has("inquiryPurpose")).isFalse();
    }
}
