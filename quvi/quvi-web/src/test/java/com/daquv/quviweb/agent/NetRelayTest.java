package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * boundary — the sandbox's door at {@code /net-relay} answers on its own port only and nothing else answers there; it joins the
 * sandbox's socket to the agent's frame for frame, carrying the sandbox's token and the address asked for; and a sandbox the agent
 * refuses is refused with the agent's status and its line of words, before any socket exists.
 *
 * Rule: SBX-I14
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NetRelayTest {

    private static final FakeNativeAgent AGENT = new FakeNativeAgent();
    private static final int DOOR_PORT = freePort();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
        registry.add("quvi.web.net-relay-port", () -> DOOR_PORT);
    }

    @AfterAll
    static void stopAgent() {
        AGENT.close();
    }

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private static int freePort() {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private WebSocket connect(int onPort, String query, String authorization, BlockingQueue<byte[]> binaries, BlockingQueue<Integer> closed)
            throws Exception {
        var builder = http.newWebSocketBuilder();
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return builder.buildAsync(URI.create("ws://127.0.0.1:" + onPort + "/net-relay" + query), new WebSocket.Listener() {
            @Override
            public void onOpen(WebSocket ws) {
                ws.request(1);
            }

            @Override
            public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
                byte[] bytes = new byte[data.remaining()];
                data.get(bytes);
                binaries.add(bytes);
                ws.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
                closed.add(code);
                return null;
            }
        }).get(5, TimeUnit.SECONDS);
    }

    @Test
    void theSandboxsBytesGoToTheAgentAndTheAgentsComeBackAndTheAgentIsAskedWithTheTokenAndTheAddress() throws Exception {
        BlockingQueue<byte[]> binaries = new LinkedBlockingQueue<>();
        BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        WebSocket sandbox = connect(DOOR_PORT, "?host=db.corp&port=5432", "Bearer good", binaries, closed);

        sandbox.sendBinary(ByteBuffer.wrap("hello".getBytes()), true).get(5, TimeUnit.SECONDS);
        long until = System.currentTimeMillis() + 5000;
        while (AGENT.netBinaries.isEmpty() && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertThat(new String(AGENT.netBinaries.get(0))).isEqualTo("hello");
        assertThat(AGENT.netAsked.get(AGENT.netAsked.size() - 1)).isEqualTo("host=db.corp&port=5432 | Bearer good");

        AGENT.netSayBytes("reply".getBytes());
        assertThat(new String(binaries.poll(5, TimeUnit.SECONDS))).isEqualTo("reply");

        AGENT.netHangUp();
        assertThat(closed.poll(5, TimeUnit.SECONDS)).isNotNull();
    }

    @Test
    void aSandboxTheAgentRefusesIsRefusedWithItsStatusAndOnePlainLine() throws Exception {
        assertThatThrownBy(() -> connect(DOOR_PORT, "?host=example.com&port=443", "Bearer good", new LinkedBlockingQueue<>(), new LinkedBlockingQueue<>()))
                .satisfies(e -> assertThat(refusal(e)).startsWith("403 ").contains("public addresses do not go through the PC"));
        assertThatThrownBy(() -> connect(DOOR_PORT, "?host=db.corp&port=1", "Bearer wrong", new LinkedBlockingQueue<>(), new LinkedBlockingQueue<>()))
                .satisfies(e -> assertThat(refusal(e)).startsWith("401 "));
    }

    @Test
    void aCallWithNoTokenNeverReachesTheAgent() throws Exception {
        int before = AGENT.netAsked.size();

        assertThatThrownBy(() -> connect(DOOR_PORT, "?host=db.corp&port=1", null, new LinkedBlockingQueue<>(), new LinkedBlockingQueue<>()))
                .satisfies(e -> assertThat(refusal(e)).startsWith("401 "));
        assertThat(AGENT.netAsked).hasSize(before);
    }

    @Test
    void thePathAnswersOnItsOwnPortOnlyAndNothingElseAnswersThere() throws Exception {
        assertThat(status("http://127.0.0.1:" + port + "/net-relay?host=db.corp&port=1")).as("the console's port").isEqualTo(404);
        assertThat(status("http://127.0.0.1:" + DOOR_PORT + "/api/me")).as("another path on the door's port").isEqualTo(404);
        assertThat(status("http://127.0.0.1:" + DOOR_PORT + "/net-relay/../api/me")).isEqualTo(404);
        assertThat(status("http://127.0.0.1:" + DOOR_PORT + "/")).isEqualTo(404);
    }

    private int status(String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    // "<status> <body>" of the refused handshake as the client library gives it.
    private static String refusal(Throwable e) {
        Throwable t = e;
        while (t != null && !(t instanceof WebSocketHandshakeException)) {
            t = t.getCause();
        }
        if (t == null) {
            return "no handshake failure: " + e;
        }
        HttpResponse<?> response = ((WebSocketHandshakeException) t).getResponse();
        Object body = response.body();
        String text = body instanceof java.io.InputStream in ? readAll(in) : String.valueOf(body);
        return response.statusCode() + " " + text.trim();
    }

    private static String readAll(java.io.InputStream in) {
        try {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
