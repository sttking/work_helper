package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: boundary — quring 이 quvi-data 로 보내는 호출 하나는 모든 요청에 같은 호출 id 를 {@code X-Request-Id} 로 싣고, 그 호출의
 * 감사 줄 둘이 같은 id 를, 결과 줄이 보낸 token 의 jti 를 든다 — quvi-data 의 줄이 같은 두 값을 요청 ID·Token ID 로 들어 두 기록이
 * 이어진다. 호출마다 id 는 다르고, 호출 밖의 요청(도구 목록)도 id 를 싣는다. token 자체는 감사 줄 어디에도 실리지 않고, jti 를 읽을
 * 수 없는 token 의 결과 줄은 Token ID 가 비어 있다.
 *
 * Rule: AU-C16
 */
class CallIdReachesQuviDataTest {

    private static final String JTI = "5f0e8a1c-2b4d-4e6f-8a0c-1e3b5d7f9a2c";

    private HttpServer server;
    private final List<String> requestIds = new CopyOnWriteArrayList<>();
    private final List<AuditEntry> lines = new CopyOnWriteArrayList<>();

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
        requestIds.add(ex.getRequestHeaders().getFirst("X-Request-Id"));
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        Object result = "tools/list".equals(request.path("method").asText())
                ? Map.of("tools", List.of(Map.of("name", "AskData", "inputSchema", Map.of("type", "object"))))
                : Map.of("content", List.of(Map.of("type", "text", "text", "{\"rows\":3}")));
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(
                Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private ToolGate gate(String token) {
        URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
        return new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), lines::add)
                .reader("user1", "s-1", List.of(address), () -> token);
    }

    @Test
    void oneCallSendsOneIdAndBothItsLinesCarryIt_theResultLineAlsoTheTokensJti() {
        String token = jwt(Map.of("sub", "user1", "jti", JTI));

        gate(token).read("wf-1", "AskData", Map.of("question", "sales"));

        assertThat(requestIds).hasSize(1).doesNotContainNull();
        assertThat(lines).extracting(AuditEntry::action)
                .containsExactly(AuditEntry.Action.TOOL_CALL, AuditEntry.Action.TOOL_RESULT);
        assertThat(lines).extracting(AuditEntry::callId).containsOnly(requestIds.get(0));
        assertThat(lines.get(0).tokenId()).isNull();
        assertThat(lines.get(1).tokenId()).isEqualTo(JTI);
        assertThat(lines).allSatisfy(line -> assertThat(line.toString()).doesNotContain(token));
    }

    @Test
    void eachCallHasItsOwnId_andARequestOutsideACallStillCarriesOne() {
        ToolGate gate = gate(jwt(Map.of("sub", "user1", "jti", JTI)));

        gate.read("wf-1", "AskData", Map.of());
        gate.read("wf-1", "AskData", Map.of());
        gate.listAllTools();

        assertThat(requestIds).hasSize(3).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(lines.get(0).callId()).isEqualTo(requestIds.get(0));
        assertThat(lines.get(2).callId()).isEqualTo(requestIds.get(1));
    }

    @Test
    void aTokenWithNoReadableJtiLeavesTheTokenIdEmpty() {
        gate("opaque-token").read("wf-1", "AskData", Map.of());

        assertThat(lines.get(1).callId()).isEqualTo(requestIds.get(0));
        assertThat(lines.get(1).tokenId()).isNull();
    }

    private static String jwt(Map<String, Object> claims) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        try {
            return b64.encodeToString("{\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8)) + "."
                    + b64.encodeToString(JsonMappers.DEFAULT.writeValueAsBytes(claims)) + "."
                    + b64.encodeToString("sig".getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
