package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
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
 * boundary — the browser's socket at {@code /api/ws} is joined to the agent's, frame for frame and in order, whole however
 * large the frame; either side closing closes the other, and an agent that cannot be reached closes the browser's socket at
 * once so its screen falls back to SSE.
 *
 * Rule: SHL-C4
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StreamRelayTest {

    private static final FakeSocketAgent AGENT = new FakeSocketAgent();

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

    /** A browser's socket: what it was sent and how it was closed. */
    private final class Browser {
        final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        final WebSocket socket;

        Browser(int port) throws Exception {
            StringBuilder partial = new StringBuilder();
            socket = http.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/ws"),
                    new WebSocket.Listener() {
                        @Override
                        public void onOpen(WebSocket ws) {
                            ws.request(1);
                        }

                        @Override
                        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                            partial.append(data);
                            if (last) {
                                frames.add(partial.toString());
                                partial.setLength(0);
                            }
                            ws.request(1);
                            return null;
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
                            closed.add(code);
                            return null;
                        }
                    }).get(10, TimeUnit.SECONDS);
        }
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    @Test
    void framesGoBothWaysAsTheyWereAndInOrderWhateverTheirSize() throws Exception {
        Browser browser = new Browser(port);
        String subscribe = "{\"op\":\"subscribe\",\"sub\":\"s1\",\"stream\":\"session\",\"token\":\"t\",\"sessionId\":\"c-1\"}";
        int before = AGENT.received.size();

        browser.socket.sendText(subscribe, true).get(10, TimeUnit.SECONDS);
        browser.socket.sendText("{\"op\":\"unsubscribe\",\"sub\":\"s1\"}", true).get(10, TimeUnit.SECONDS);
        waitFor(() -> AGENT.received.size() >= before + 2);

        assertThat(AGENT.received.subList(before, before + 2)).containsExactly(subscribe,
                "{\"op\":\"unsubscribe\",\"sub\":\"s1\"}");
        String big = "{\"op\":\"event\",\"sub\":\"s1\",\"data\":{\"text\":\"" + "한".repeat(300_000) + "\"}}";
        AGENT.say("{\"op\":\"subscribed\",\"sub\":\"s1\"}");
        AGENT.say(big);
        assertThat(browser.frames.poll(10, TimeUnit.SECONDS)).isEqualTo("{\"op\":\"subscribed\",\"sub\":\"s1\"}");
        assertThat(browser.frames.poll(10, TimeUnit.SECONDS)).isEqualTo(big);
    }

    @Test
    void theBrowserLeavingClosesTheAgentsSocketAndTheAgentHangingUpClosesTheBrowsers() throws Exception {
        AGENT.closed.clear();
        Browser leaving = new Browser(port);
        waitFor(() -> AGENT.opened.get() >= 1);
        leaving.socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(10, TimeUnit.SECONDS);
        assertThat(AGENT.closed.poll(10, TimeUnit.SECONDS)).as("the agent's socket closed").isNotNull();

        int opened = AGENT.opened.get();
        Browser kept = new Browser(port);
        waitFor(() -> AGENT.opened.get() > opened);
        AGENT.hangUp();
        assertThat(kept.closed.poll(10, TimeUnit.SECONDS)).as("the browser's socket closed").isNotNull();
    }

    @Test
    void theConfigNamesHowTheScreenCarriesItsStreams() throws Exception {
        HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/ws/config"))
                .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo("{\"transport\":\"auto\"}");
        assertThat(answer.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    }

    @Test
    void aPlainRequestToTheSocketPathIsNotServedAsAProxiedPage() throws Exception {
        HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/ws"))
                .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(answer.statusCode()).as("an upgrade is asked for, not a stream proxied").isBetween(400, 499);
    }
}
