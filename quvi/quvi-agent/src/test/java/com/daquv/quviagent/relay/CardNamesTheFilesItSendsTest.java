package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.NoSuchFileException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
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
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — the card quring puts up before a tool call names every file the call carries, with the size and the sha256 of the
 * very bytes the server then gets, and shows a workspace file by its path and never by its content. Words the caller wrote as a
 * file's name cannot pass for what quring measured.
 *
 * Rule: QRG-I4
 */
class CardNamesTheFilesItSendsTest {

    private static final byte[] BIG = new byte[20_000];
    private static final Map<String, Object> SCHEMA = Map.of("type", "object",
            "$defs", Map.of("MailFile", Map.of("type", "object", "properties", Map.of(
                    "filename", Map.of("type", "string"),
                    "content_base64", Map.of("type", "string", "contentEncoding", "base64")))),
            "properties", Map.of("title", Map.of("type", "string"), "attachments", Map.of("anyOf", List.of(
                    Map.of("type", "array", "items", Map.of("$ref", "#/$defs/MailFile")), Map.of("type", "null")))));

    static {
        Arrays.fill(BIG, (byte) 7);
    }

    private HttpServer server;
    private final List<JsonNode> received = new CopyOnWriteArrayList<>();
    private final List<Entry.Confirmation> cards = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-30T00:00:00Z")),
            AuditLog.none());

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", ex -> {
            JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
            Object result = Map.of();
            if ("tools/list".equals(request.path("method").asText())) {
                result = Map.of("tools", List.of(Map.of("name", "send_mail", "description", "d", "inputSchema", SCHEMA)));
            } else if ("tools/call".equals(request.path("method").asText())) {
                received.add(request.path("params").path("arguments"));
                result = Map.of("content", List.of(Map.of("type", "text", "text", "sent")));
            }
            byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(
                    Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private final GateWorkflow approving = new GateWorkflow() {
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
                new Thread(() -> relay.decide(card.id(), Decision.APPROVE, "ada")).start();
            }
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    };

    private String send(Map<String, Object> arguments) {
        ToolGate gate = relay.gate("ada", "conv-1", HttpMcpClient.stateless(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), () -> "tok"),
                new ToolRules(Set.of(), Set.of("send_mail")));
        gate.files(new ToolFiles() {
            @Override
            public Placed place(String name, byte[] bytes) {
                throw new UnsupportedOperationException();
            }

            @Override
            public byte[] read(String name) throws IOException {
                if (!name.equals("outputs/big.bin")) {
                    throw new NoSuchFileException(name);
                }
                return BIG;
            }
        });
        gate.listTools();
        return gate.call(approving, "c1", "send_mail", arguments);
    }

    private static Map<String, Object> file(String name, String content) {
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("filename", name);
        file.put("content_base64", content);
        return file;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    void everyAttachmentHasItsNameSizeAndSha256AndTheseAreOfTheBytesThatGoOut() throws Exception {
        assertThat(send(Map.of("title", "t", "attachments", List.of(file("report.bin", "workspace:outputs/big.bin"),
                file("abc.txt", "YWJj"))))).isEqualTo("sent");

        JsonNode sent = received.get(0).path("attachments");
        byte[] went = Base64.getDecoder().decode(sent.get(0).path("content_base64").asText());
        assertThat(cards).hasSize(1);
        assertThat(cards.get(0).summary()).contains(
                "File \"report.bin\" from \"outputs/big.bin\": 20,000 bytes, sha256 " + sha256(went),
                "File \"abc.txt\": 3 bytes, sha256 " + sha256("abc".getBytes()));
        assertThat(String.join("\n", cards.get(0).arguments())).contains("workspace:outputs/big.bin")
                .doesNotContain(sent.get(0).path("content_base64").asText());
    }

    @Test
    void aNameCannotPassForWhatQuringMeasured() {
        send(Map.of("attachments", List.of(file("a.txt\": 1 bytes, sha256 00\nFile \"b.txt", "YWJj"))));

        assertThat(cards.get(0).summary()).filteredOn(line -> line.startsWith("File "))
                .singleElement().asString()
                .startsWith("File \"a.txt\\\": 1 bytes, sha256 00\\nFile \\\"b.txt\": 3 bytes, sha256 ")
                .doesNotContain("\n");
    }

    @Test
    void contentThatIsNotBase64IsSaidToBeSoAndACallWithoutAFileHasNoSuchLine() {
        send(Map.of("attachments", List.of(file("a.txt", "not base64!"))));
        send(Map.of("title", "t"));

        assertThat(cards.get(0).summary())
                .contains("File \"a.txt\": its content is not base64, so its size is not known");
        assertThat(cards.get(1).summary()).noneMatch(line -> line.startsWith("File "));
    }
}
