package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpServer;

/**
 * boundary — the sandbox's remote-call door answers the remote calls' paths on its own port only, and nothing else answers there:
 * the console's port and the net-relay door's do not answer them, and the door's port answers no other path. What it answers it
 * hands to the agent as it came — the method, the path, the conversation's token and the body — and the agent's status and words
 * come back as they are. A push and the app's result carry a file of up to 20 MB; every other path keeps the general bound.
 *
 * Rule: SBX-I14, RD-C2, RD-A20
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RemoteDoorTest {

    private static final List<String> ASKED = new CopyOnWriteArrayList<>();
    private static final HttpServer AGENT = fakeAgent();
    private static final FreePorts PORTS = FreePorts.pick();
    private static final int DOOR_PORT = PORTS.first();
    private static final int NET_PORT = PORTS.second();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", () -> "http://127.0.0.1:" + AGENT.getAddress().getPort());
        registry.add("quvi.web.remote-door-port", () -> DOOR_PORT);
        registry.add("quvi.web.net-relay-port", () -> NET_PORT);
    }

    @AfterAll
    static void stopAgent() {
        AGENT.stop(0);
    }

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    // The agent answers a refusal for a token it does not know and a call's id for the one it does.
    private static HttpServer fakeAgent() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String auth = exchange.getRequestHeaders().getFirst("Authorization");
                ASKED.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " | " + auth + " | "
                        + (body.length() > 1000 ? "<" + body.length() + " chars>" : body));
                boolean good = "Bearer good".equals(auth);
                byte[] answer = (good ? "{\"id\":\"0123abcd\",\"status\":\"asking\"}" : "{\"ok\":false,\"refused\":\"no token\"}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(good ? 200 : 401, answer.length);
                exchange.getResponseBody().write(answer);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpResponse<String> post(int onPort, String path, String auth, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + onPort + path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (auth != null) {
            b.header("Authorization", auth);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private int get(int onPort, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + onPort + path)).header("Authorization", "Bearer good").build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void theDoorHandsTheCallToTheAgentWithTheTokenAndTheBodyAndTheAnswerComesBack() throws Exception {
        HttpResponse<String> made = post(DOOR_PORT, "/remote/exec", "Bearer good", "{\"alias\":\"web1\",\"command\":\"ls\"}");

        assertThat(made.statusCode()).isEqualTo(200);
        assertThat(made.body()).isEqualTo("{\"id\":\"0123abcd\",\"status\":\"asking\"}");
        assertThat(ASKED.get(ASKED.size() - 1)).isEqualTo("POST /remote/exec | Bearer good | {\"alias\":\"web1\",\"command\":\"ls\"}");

        HttpResponse<String> refused = post(DOOR_PORT, "/remote/secret", "Bearer bad", "{}");
        assertThat(refused.statusCode()).isEqualTo(401);
        assertThat(refused.body()).contains("no token");

        assertThat(get(DOOR_PORT, "/remote/calls/0123abcd")).isEqualTo(200);
        assertThat(ASKED.get(ASKED.size() - 1)).startsWith("GET /remote/calls/0123abcd | Bearer good");

        // The conversation's remote servers as they are now — a command reads them, not the turn's copy.
        assertThat(get(DOOR_PORT, "/remote/dirs")).isEqualTo(200);
        assertThat(ASKED.get(ASKED.size() - 1)).startsWith("GET /remote/dirs | Bearer good");
    }

    @Test
    void aFileOfUpTo20MbPassesOnThePushAndTheAppsResultWhileEveryOtherPathKeepsTheGeneralBound() throws Exception {
        String file = "A".repeat(18 * 1024 * 1024);
        String push = "{\"alias\":\"web1\",\"path\":\"a.bin\",\"contentBase64\":\"" + file + "\"}";

        assertThat(post(DOOR_PORT, "/remote/push", "Bearer good", push).statusCode()).isEqualTo(200);
        assertThat(ASKED.get(ASKED.size() - 1)).isEqualTo("POST /remote/push | Bearer good | <" + push.length() + " chars>");
        assertThat(post(port, "/relay/0123abcd/result", null, "{\"ok\":true,\"contentBase64\":\"" + file + "\"}").statusCode())
                .as("reached the agent, which answered for the token").isEqualTo(401);
        assertThat(ASKED.get(ASKED.size() - 1)).startsWith("POST /relay/0123abcd/result");

        int before = ASKED.size();
        assertThat(post(DOOR_PORT, "/remote/exec", "Bearer good", push).statusCode()).isEqualTo(413);
        assertThat(post(port, "/relay/0123abcd/decision", null, push).statusCode()).isEqualTo(413);
        assertThat(post(DOOR_PORT, "/remote/push", "Bearer good", "A".repeat(28 * 1024 * 1024)).statusCode()).isEqualTo(413);
        assertThat(ASKED).as("none of these reached the agent").hasSize(before);
    }

    @Test
    void thePathsAnswerOnTheDoorsOwnPortOnlyAndNothingElseAnswersThere() throws Exception {
        int before = ASKED.size();

        assertThat(post(port, "/remote/exec", "Bearer good", "{}").statusCode()).as("the console's port").isEqualTo(404);
        assertThat(post(NET_PORT, "/remote/exec", "Bearer good", "{}").statusCode()).as("the net-relay door's port").isEqualTo(404);
        assertThat(get(port, "/remote/calls/0123abcd")).isEqualTo(404);
        assertThat(get(DOOR_PORT, "/api/me")).as("another path on the door's port").isEqualTo(404);
        assertThat(get(DOOR_PORT, "/relay/pending")).isEqualTo(404);
        assertThat(get(DOOR_PORT, "/remote/calls/0123abcd/../../../api/me")).isEqualTo(404);
        assertThat(get(DOOR_PORT, "/remote/calls/not-an-id")).isEqualTo(404);
        assertThat(post(DOOR_PORT, "/remote/other", "Bearer good", "{}").statusCode()).isEqualTo(404);
        assertThat(ASKED).as("none of these reached the agent").hasSize(before);
    }
}
