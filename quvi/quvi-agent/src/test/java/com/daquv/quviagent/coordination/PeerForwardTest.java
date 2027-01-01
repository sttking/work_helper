package com.daquv.quviagent.coordination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.sun.net.httpserver.HttpServer;

/** boundary — a request passed to another instance is waited for longer the larger its body is, so a large file is not cut off. */
class PeerForwardTest {

    private static final long ANSWERS_AFTER_MS = 1_000;

    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final PeerForward peers = new PeerForward(new AgentInstance("a", "boot-a", true), Duration.ofMillis(200));
    private HttpServer peer;

    @BeforeEach
    void start() throws Exception {
        peer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        peer.setExecutor(threads);
        peer.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            try {
                Thread.sleep(ANSWERS_AFTER_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        peer.start();
    }

    @AfterEach
    void stop() {
        peer.stop(0);
        threads.shutdownNow();
    }

    @Test
    void aLargeBodyIsGivenTheTimeItsSizeTakesAndASmallOneIsNot() throws Exception {
        assertThat(send(1024 * 1024).getStatus()).isEqualTo(204);
        assertThatThrownBy(() -> send(1)).isInstanceOf(HttpTimeoutException.class);
    }

    private MockHttpServletResponse send(int size) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/sessions/c1/files");
        request.setContent(new byte[size]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        peers.send(URI.create("http://127.0.0.1:" + peer.getAddress().getPort()), request, response);
        return response;
    }
}
