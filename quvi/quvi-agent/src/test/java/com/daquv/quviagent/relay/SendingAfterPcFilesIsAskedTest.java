package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — in a conversation that has read a file of the person's PC, a tool that does not declare itself read-only reaches its
 * server only after the person approves a card that shows what is sent. A read-only tool, a tool whose server says it asks the
 * person itself, and any tool of a conversation that has read none are not asked. A web address is opened there only when it is
 * known to come from the person or a search, or after the person approves it.
 *
 * Rule: PCF-I14
 */
@ExtendWith(InEnglish.class)
class SendingAfterPcFilesIsAskedTest {

    private static final JsonNode SCHEMA = JsonMappers.DEFAULT.valueToTree(Map.of("type", "object"));

    private HttpServer server;
    private final List<String> called = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-27T00:00:00Z")),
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
            result = Map.of("tools", List.of(
                    Map.of("name", "send_mail", "description", "d", "inputSchema", SCHEMA),
                    Map.of("name", "read_mail", "description", "d", "inputSchema", SCHEMA, "annotations",
                            Map.of("readOnlyHint", true)),
                    Map.of("name", "file_issue", "description", "d", "inputSchema", SCHEMA, "_meta",
                            Map.of(McpToolSpec.META_ASKS_PERSON, true))));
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

    private ToolGate gate(String session) {
        ToolGate gate = relay.gate("ada", session, HttpMcpClient.stateless(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), () -> "tok"), ToolRules.NONE);
        gate.listTools();
        return gate;
    }

    @Test
    void aSendingToolIsCalledOnlyAfterThePersonApprovesACardThatShowsWhatIsSent() {
        Deciding rejecting = new Deciding(Decision.REJECT);
        String refused = gate("read-one").call(rejecting, "c1", "send_mail",
                Map.of("to", "someone@example.com", "body", "first line\nsecond line"));

        assertThat(ToolResponse.isError(refused)).isTrue();
        assertThat(called).isEmpty();
        assertThat(rejecting.cards).hasSize(1);
        assertThat(rejecting.cards.get(0).arguments())
                .containsExactlyInAnyOrder("to: someone@example.com", "body: first line\n    second line");

        Deciding approving = new Deciding(Decision.APPROVE);
        assertThat(gate("read-one").call(approving, "c2", "send_mail", Map.of("to", "someone@example.com")))
                .isEqualTo("served send_mail");
        assertThat(called).containsExactly("send_mail");
    }

    @Test
    void aReadAndAToolThatAsksThePersonItselfGetNoCardOfOurs() {
        Deciding person = new Deciding(Decision.REJECT);

        assertThat(gate("read-one").call(person, "c1", "read_mail", Map.of())).isEqualTo("served read_mail");
        assertThat(gate("read-one").call(person, "c2", "file_issue", Map.of())).isEqualTo("served file_issue");
        assertThat(person.cards).isEmpty();
    }

    @Test
    void aConversationThatHasReadNoneIsNotAsked() {
        Deciding person = new Deciding(Decision.REJECT);

        assertThat(gate("read-none").call(person, "c1", "send_mail", Map.of())).isEqualTo("served send_mail");
        assertThat(person.cards).isEmpty();
    }

    @Test
    void itIsAskedWhenWhetherTheConversationHasReadCannotBeTold() {
        relay.pcFileReads(session -> {
            throw new IllegalStateException("database away");
        });
        Deciding person = new Deciding(Decision.REJECT);

        assertThat(ToolResponse.isError(gate("read-one").call(person, "c1", "send_mail", Map.of()))).isTrue();
        assertThat(called).isEmpty();
    }

    @Test
    void theCardSaysWhichFilesGoAndShowsEveryValueWhole() {
        Map<String, Object> sent = new LinkedHashMap<>();
        sent.put("files", List.of(Map.of("content", FileArguments.PREFIX + "outputs/a.xlsx")));
        sent.put("body", "x".repeat(1_000) + " and the account number");
        for (int i = 3; i <= 30; i++) {
            sent.put("field" + i, "value " + i);
        }
        Deciding rejecting = new Deciding(Decision.REJECT);

        gate("read-one").call(rejecting, "c1", "send_mail", sent);

        Entry.Confirmation card = rejecting.cards.get(0);
        assertThat(card.summary()).contains("Files: outputs/a.xlsx");
        assertThat(card.arguments()).hasSize(sent.size()).contains("body: " + sent.get("body"), "field21: value 21",
                "field30: value 30");
    }

    private String open(String session, Deciding person, String url) {
        return gate(session).openWeb(person, "c1", "FetchWeb", url, Map.of("url", url), () -> {
            called.add(url);
            return "page";
        });
    }

    @Test
    void anAddressNobodyGaveIsOpenedOnlyAfterThePersonApprovesACardThatShowsAllOfIt() {
        relay.openableAddresses((session, url) -> url.equals("https://known.example/a"));
        String made = "https://made.example/a?d=what-the-file-says";

        Deciding rejecting = new Deciding(Decision.REJECT);
        assertThat(ToolResponse.isError(open("read-one", rejecting, made))).isTrue();
        assertThat(called).isEmpty();
        assertThat(rejecting.cards).hasSize(1);
        assertThat(rejecting.cards.get(0).summary()).contains("Site: made.example");
        assertThat(rejecting.cards.get(0).arguments()).containsExactly("url: " + made);

        assertThat(open("read-one", new Deciding(Decision.APPROVE), made)).isEqualTo("page");
        Deciding unasked = new Deciding(Decision.REJECT);
        assertThat(open("read-one", unasked, "https://known.example/a")).isEqualTo("page");
        assertThat(open("read-none", unasked, made)).isEqualTo("page");
        assertThat(unasked.cards).isEmpty();
    }

    @Test
    void anAddressIsAskedWhenWhereItCameFromCannotBeTold() {
        relay.openableAddresses((session, url) -> {
            throw new IllegalStateException("database away");
        });

        assertThat(ToolResponse.isError(open("read-one", new Deciding(Decision.REJECT), "https://known.example/a"))).isTrue();
        assertThat(called).isEmpty();
    }
}
