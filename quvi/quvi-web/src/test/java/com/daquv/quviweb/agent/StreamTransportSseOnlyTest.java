package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * invariant — a deployment that sets its streams to SSE only exposes no WebSocket door: the config says so and the upgrade
 * is refused.
 *
 * Rule: SHL-C4
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"quvi.web.stream-transport=sse", "quvi.web.agent-url=http://127.0.0.1:1"})
class StreamTransportSseOnlyTest {

    @LocalServerPort
    private int port;

    @Test
    void theConfigSaysSseAndTheSocketDoorIsShut() throws Exception {
        HttpClient http = HttpClient.newHttpClient();

        HttpResponse<String> config = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/ws/config"))
                .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(config.body()).isEqualTo("{\"transport\":\"sse\"}");
        assertThatThrownBy(() -> http.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/ws"),
                new WebSocket.Listener() { }).get(10, TimeUnit.SECONDS)).hasStackTraceContaining("404");
    }
}
