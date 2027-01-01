package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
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
 * boundary — the desktop app's socket at {@code /native/relay} is joined to the agent's, text and binary frames alike and in
 * order, carrying the app's sign-in cookie and origin and nothing else of its cookies; an app the agent refuses is refused with the
 * agent's own status before any socket exists; either side closing closes the other.
 *
 * Rule: SHL-C8
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NativeRelayTest {

    private static final FakeNativeAgent AGENT = new FakeNativeAgent();

    @DynamicPropertySource
    static void agent(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
    }

    @AfterAll
    static void stopAgent() {
        AGENT.close();
    }

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private final class App {
        final BlockingQueue<String> texts = new LinkedBlockingQueue<>();
        final BlockingQueue<byte[]> binaries = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        final WebSocket socket;

        App(String cookie, String origin) throws Exception {
            StringBuilder partial = new StringBuilder();
            var builder = http.newWebSocketBuilder();
            if (cookie != null) {
                builder.header("Cookie", cookie);
            }
            if (origin != null) {
                builder.header("Origin", origin);
            }
            socket = builder.buildAsync(URI.create("ws://127.0.0.1:" + port + "/native/relay"), new WebSocket.Listener() {
                @Override
                public void onOpen(WebSocket ws) {
                    ws.request(1);
                }

                @Override
                public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                    partial.append(data);
                    if (last) {
                        texts.add(partial.toString());
                        partial.setLength(0);
                    }
                    ws.request(1);
                    return null;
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
    }

    @Test
    void framesOfBothKindsGoBothWaysInOrderAndOnlyTheSignInCookieAndOriginAreCarried() throws Exception {
        App app = new App("other=1; quvi_login=good; SESSION=x", "https://quring.example");

        app.socket.sendText("{\"type\":\"hello\"}", true).get(5, TimeUnit.SECONDS);
        app.socket.sendBinary(ByteBuffer.wrap(new byte[] {0, 0, 0, 7, 'h', 'i'}), true).get(5, TimeUnit.SECONDS);
        app.socket.sendText("{\"type\":\"close\",\"channel\":7}", true).get(5, TimeUnit.SECONDS);
        long until = System.currentTimeMillis() + 5000;
        while ((AGENT.texts.size() < 2 || AGENT.binaries.isEmpty()) && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertThat(AGENT.texts).containsExactly("{\"type\":\"hello\"}", "{\"type\":\"close\",\"channel\":7}");
        assertThat(AGENT.binaries).hasSize(1);
        assertThat(AGENT.binaries.get(0)).containsExactly(0, 0, 0, 7, 'h', 'i');
        assertThat(AGENT.cookies.get(AGENT.cookies.size() - 1)).isEqualTo("quvi_login=good");
        assertThat(AGENT.origins.get(AGENT.origins.size() - 1)).isEqualTo("https://quring.example");

        AGENT.say("{\"type\":\"ready\"}");
        AGENT.sayBytes(new byte[] {0, 0, 0, 7, 'y', 'o'});
        assertThat(app.texts.poll(5, TimeUnit.SECONDS)).isEqualTo("{\"type\":\"ready\"}");
        assertThat(app.binaries.poll(5, TimeUnit.SECONDS)).containsExactly(0, 0, 0, 7, 'y', 'o');

        AGENT.hangUp();
        assertThat(app.closed.poll(5, TimeUnit.SECONDS)).isNotNull();
    }

    /** A piece of a file on a kept account's domain: 256 KiB in base64, one text frame (RD-I35). */
    @Test
    void aFilesPieceInOneTextFrameGoesBothWaysWhole() throws Exception {
        App app = new App("quvi_login=good", "https://quring.example");
        String piece = "{\"type\":\"sftp_op\",\"data\":\"" + "QUJD".repeat(256 * 1024 / 3 + 1) + "\"}";

        app.socket.sendText(piece, true).get(5, TimeUnit.SECONDS);
        long until = System.currentTimeMillis() + 5000;
        while (!AGENT.texts.contains(piece) && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertThat(AGENT.texts.contains(piece)).as("the agent has the frame whole").isTrue();
        AGENT.texts.remove(piece);
        AGENT.say(piece);
        assertThat(piece.equals(app.texts.poll(5, TimeUnit.SECONDS))).as("the app has the frame whole").isTrue();
        AGENT.closedWhy.clear();
        app.socket.abort();
        // The agent hears of it later: left unread, the next test takes it for its own app's closing.
        assertThat(AGENT.closedWhy.poll(5, TimeUnit.SECONDS)).startsWith("app side: ");
    }

    @Test
    void anAppTheAgentRefusesIsRefusedWithTheAgentsStatusAndAnAppWithoutASignInNeverReachesTheAgent() throws Exception {
        assertThatThrownBy(() -> new App("quvi_login=bad", "https://quring.example"))
                .satisfies(e -> assertThat(status(e)).isEqualTo(401));
        assertThatThrownBy(() -> new App("quvi_login=good", "https://evil.example"))
                .satisfies(e -> assertThat(status(e)).isEqualTo(403));

        int before = AGENT.cookies.size();
        assertThatThrownBy(() -> new App("other=1", "https://quring.example")).satisfies(e -> assertThat(status(e)).isEqualTo(401));
        assertThat(AGENT.cookies).as("no sign-in cookie: the agent was not asked").hasSize(before);
    }

    @Test
    void theAppClosingClosesTheAgentsSocket() throws Exception {
        AGENT.closed.clear();
        AGENT.closedWhy.clear();
        App app = new App("quvi_login=good", "https://quring.example");

        app.socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);

        assertThat(AGENT.closed.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(AGENT.closedWhy.poll(5, TimeUnit.SECONDS)).isEqualTo("app side: 1000");
    }

    @Test
    void anAppThatIsGoneWithoutClosingIsToldFromOneThatClosed() throws Exception {
        App app = new App("quvi_login=good", "https://quring.example");
        AGENT.closed.clear();
        AGENT.closedWhy.clear();

        app.socket.abort();

        assertThat(AGENT.closedWhy.poll(5, TimeUnit.SECONDS)).startsWith("app side: ").isNotEqualTo("app side: 1000");
    }

    private static int status(Throwable e) {
        Throwable t = e;
        while (t != null && !(t instanceof WebSocketHandshakeException)) {
            t = t.getCause();
        }
        return t == null ? -1 : ((WebSocketHandshakeException) t).getResponse().statusCode();
    }
}
