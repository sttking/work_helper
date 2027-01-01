package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — of a tool that asks first and whose server declares which argument makes it run, the person is asked for the call
 * that runs and for no preview. Nothing but a preview reaches the server before the person approves: a value that is not plainly
 * false counts as a run, and what quring sends as a preview says false in so many words. The card holds what the server says will
 * go out beside the arguments; when the server says nothing of it, nobody is asked and nothing runs. A declaration that names no
 * boolean argument or no field counts for nothing.
 *
 * Rule: AGH-I40 · PID-I31 · PCF-I14 · QRG-I4
 */
class OnlyTheCallThatRunsIsAskedTest {

    private static final Map<String, Object> SCHEMA = Map.of("type", "object", "properties", Map.of(
            "to", Map.of("type", "string"), "original", Map.of("type", "string"), "go", Map.of("type", "boolean", "default", false),
            "file", Map.of("type", "string", "contentEncoding", "base64")));
    private static final Map<String, Object> DECLARED = Map.of("argument", "go", "fields",
            List.of("to", "title", "body", "attachments"));

    private HttpServer server;
    private Object declared = DECLARED;
    private Object previewed = Map.of("ok", true, "note", "not sent yet", "to", "bob@example.com", "title", "Fwd: quote",
            "body", "line one\n[the bank](https://elsewhere.example)", "attachments", List.of(Map.of("filename", "a.pdf")));
    private final List<Map<String, Object>> received = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-30T00:00:00Z")),
            AuditLog.none());

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        server.start();
        relay.pcFileReads("read-one"::equals);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        Object result = Map.of();
        if ("tools/list".equals(request.path("method").asText())) {
            result = Map.of("tools", List.of(Map.of("name", "forward", "description", "d", "inputSchema", SCHEMA,
                    "_meta", Map.of(McpToolSpec.META_PREVIEW, declared))));
        } else if ("tools/call".equals(request.path("method").asText())) {
            @SuppressWarnings("unchecked")
            Map<String, Object> arguments = JsonMappers.DEFAULT.convertValue(request.path("params").path("arguments"), Map.class);
            received.add(arguments);
            String text = Boolean.FALSE.equals(arguments.get("go")) ? JsonMappers.DEFAULT.writeValueAsString(previewed) : "sent";
            result = Map.of("content", List.of(Map.of("type", "text", "text", text)));
        }
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(
                Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private final class Deciding implements GateWorkflow {
        private final Decision decision;
        final List<Entry.Confirmation> cards = new CopyOnWriteArrayList<>();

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
                cards.add(card);
                new Thread(() -> relay.decide(card.id(), decision, "ada")).start();
            }
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    }

    private static McpClient other() {
        return new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of(new McpToolSpec("lookup", "", Map.of()));
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
                return new McpCallResult.Done("");
            }
        };
    }

    // 두 서버가 붙은 대화다 — 도구가 묶음을 지나도 서버의 선언이 남아야 한다.
    private ToolGate gate(String session, ToolRules rules) {
        McpClient mail = HttpMcpClient.stateless(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), () -> "tok");
        ToolGate gate = relay.gate("ada", session, McpServerSet.of(List.of(new McpServerSet.Member("mail", "mail.example", mail),
                new McpServerSet.Member("other", "other.example", other())), null), rules);
        gate.listTools();
        return gate;
    }

    private ToolGate asking() {
        return gate("read-none", new ToolRules(Set.of(), Set.of("forward")));
    }

    private static Map<String, Object> with(Object go) {
        Map<String, Object> out = new HashMap<>(Map.of("to", "bob@example.com", "original", "m-1"));
        out.put("go", go);
        return out;
    }

    private List<Object> went() {
        return received.stream().map(arguments -> arguments.get("go")).toList();
    }

    @Test
    void aPreviewIsNotAskedAndSaysFalseInSoManyWords() {
        for (ToolGate gate : List.of(asking(), gate("read-one", ToolRules.NONE))) {
            received.clear();
            Deciding person = new Deciding(Decision.REJECT);
            assertThat(gate.call(person, "c1", "forward", Map.of("to", "bob@example.com", "original", "m-1"))).contains("not sent yet");
            assertThat(gate.call(person, "c2", "forward", with(false))).contains("not sent yet");
            assertThat(person.cards).isEmpty();
            assertThat(received).containsExactly(with(false), with(false));
        }
    }

    @Test
    void theCallThatRunsIsAskedOnce_onACardThatHoldsWhatWillGoOut() {
        for (ToolGate gate : List.of(asking(), gate("read-one", ToolRules.NONE))) {
            received.clear();
            Deciding rejecting = new Deciding(Decision.REJECT);
            assertThat(ToolResponse.isError(gate.call(rejecting, "c1", "forward", with(true)))).isTrue();
            assertThat(went()).containsExactly(false);

            received.clear();
            Deciding approving = new Deciding(Decision.APPROVE);
            assertThat(gate.call(approving, "c2", "forward", with(true))).isEqualTo("sent");
            assertThat(received).containsExactly(with(false), with(true));
            assertThat(approving.cards).hasSize(1);
            List<String> lines = approving.cards.get(0).arguments();
            assertThat(lines).startsWith("to: bob@example.com", "title: Fwd: quote",
                    "body: line one\n    [the bank](https://elsewhere.example)", "attachments: [{\"filename\":\"a.pdf\"}]");
            assertThat(lines).contains("original: m-1", "go: true").doesNotHaveDuplicates();
            assertThat(String.join("\n", lines)).doesNotContain("not sent yet");
        }
    }

    @Test
    void theCardAlsoNamesTheFilesThatGoOut() {
        Map<String, Object> arguments = with(true);
        arguments.put("file", "YWJj");
        Deciding person = new Deciding(Decision.APPROVE);

        assertThat(asking().call(person, "c1", "forward", arguments)).isEqualTo("sent");
        assertThat(person.cards.get(0).summary()).anyMatch(line -> line.contains(
                "3 bytes, sha256 ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
        assertThat(person.cards.get(0).arguments()).contains("title: Fwd: quote");
    }

    @Test
    void aValueThatIsNotPlainlyFalseIsARun() {
        ToolGate gate = asking();
        for (Object value : Arrays.asList("true", "false", "False", "", 0, 1, null, List.of(), Map.of())) {
            received.clear();
            Deciding rejecting = new Deciding(Decision.REJECT);
            assertThat(ToolResponse.isError(gate.call(rejecting, "c1", "forward", with(value)))).isTrue();
            assertThat(rejecting.cards).as("go = " + value).hasSize(1);
            assertThat(went()).as("go = " + value).containsExactly(false);
        }
        // 이름을 틀리게 적은 인자는 실행이 되지 못한다.
        received.clear();
        gate.call(new Deciding(Decision.REJECT), "c2", "forward", Map.of("to", "bob@example.com", "Go", true));
        assertThat(went()).containsExactly(false);
    }

    @Test
    void aCallTheServerRefusesToPreviewIsNeitherAskedNorRun() {
        previewed = Map.of("ok", false, "error", "no such mail");
        Deciding person = new Deciding(Decision.APPROVE);

        assertThat(asking().call(person, "c1", "forward", with(true))).contains("no such mail");
        assertThat(person.cards).isEmpty();
        assertThat(went()).containsExactly(false);
    }

    @Test
    void whatACardCannotHoldWholeIsNotAskedAndDoesNotRun() {
        previewed = Map.of("to", "bob@example.com", "body", "x".repeat(100_001));
        Deciding person = new Deciding(Decision.APPROVE);

        assertThat(ToolResponse.codeOf(asking().call(person, "c1", "forward", with(true))))
                .isEqualTo(ToolResponse.CONFIRMATION_UNSUPPORTED);
        assertThat(person.cards).isEmpty();
        assertThat(went()).containsExactly(false);
    }

    @Test
    void aDeclarationThatCannotBeReliedOnCountsForNothing() {
        List<Object> unusable = new ArrayList<>(List.of("go", true, Map.of("argument", "go"),
                Map.of("argument", "go", "fields", List.of()), Map.of("fields", List.of("to")),
                Map.of("argument", "to", "fields", List.of("to")), Map.of("argument", "gone", "fields", List.of("to"))));
        for (Object said : unusable) {
            declared = said;
            received.clear();
            Deciding rejecting = new Deciding(Decision.REJECT);
            assertThat(ToolResponse.isError(asking().call(rejecting, "c1", "forward", with(false)))).isTrue();
            assertThat(rejecting.cards).as("declared " + said).hasSize(1);
            assertThat(received).as("declared " + said).isEmpty();
        }
    }

    @Test
    void aToolNobodyMakesAskIsCalledAsWritten() {
        Deciding person = new Deciding(Decision.REJECT);

        assertThat(gate("read-none", ToolRules.NONE).call(person, "c1", "forward", with(true))).isEqualTo("sent");
        assertThat(person.cards).isEmpty();
        assertThat(received).containsExactly(with(true));
    }

    @Test
    void aPreviewThatAsksAQuestionOfItsOwnIsDeclinedWithoutARun() {
        List<Object> sent = new ArrayList<>();
        McpClient asks = new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of(new McpToolSpec("forward", "", SCHEMA, null, null, null, null, null, null, false, false,
                        new McpToolSpec.Preview("go", List.of("to"))));
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
                sent.add(arguments.get("go"));
                return answer != null ? new McpCallResult.Done("declined")
                        : new McpCallResult.InputRequired("k", new Elicitation(Elicitation.FORM, "Sure?", Map.of()), "s");
            }
        };
        ToolGate gate = relay.gate("ada", "read-none", asks, new ToolRules(Set.of(), Set.of("forward")));
        gate.listTools();
        Deciding person = new Deciding(Decision.APPROVE);

        assertThat(ToolResponse.isError(gate.call(person, "c1", "forward", with(true)))).isTrue();
        assertThat(person.cards).isEmpty();
        assertThat(sent).containsExactly(false, false);
    }
}
