package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * boundary — a browser socket whose agent cannot be reached is closed at once with "service restarting", so the screen
 * falls back to SSE or retries instead of waiting on a socket that carries nothing.
 *
 * Rule: SHL-C4
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"quvi.web.agent-url=http://127.0.0.1:1", "quvi.web.agent-connect-timeout-ms=500"})
class StreamRelayAgentDownTest {

    @LocalServerPort
    private int port;

    @Test
    void theSocketIsClosedAsServiceRestartingWhenTheAgentCannotBeReached() throws Exception {
        BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();

        HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/ws"),
                new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
                        closed.add(code);
                        return null;
                    }
                }).get(10, TimeUnit.SECONDS);

        assertThat(closed.poll(10, TimeUnit.SECONDS)).isEqualTo(1012);
    }
}
