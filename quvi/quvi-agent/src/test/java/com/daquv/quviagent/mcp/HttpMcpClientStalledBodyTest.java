package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * incident — 2026-12-30: a tool call whose server had sent the headers and then nothing more held its agent for an hour. The
 * limit of the call ends it, straight or through the PC, and a server that is only silent while it works still answers.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class HttpMcpClientStalledBodyTest {

    private static final Duration SHORT = Duration.ofSeconds(1);

    private HttpServer server;
    private ExecutorService handlers;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final CountDownLatch leftByClient = new CountDownLatch(1);
    // How long the server says nothing between the headers and the answer. Negative: it never answers.
    private volatile long silentMs = -1;
    private volatile boolean keepsAlive;

    @BeforeEach
    void start() throws IOException {
        handlers = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(handlers);
        server.createContext("/mcp", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        stopped.countDown();
        server.stop(0);
        handlers.shutdownNow();
    }

    private void handle(HttpExchange ex) throws IOException {
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        ex.getResponseHeaders().add("Content-Type", "text/event-stream");
        ex.sendResponseHeaders(200, 0);
        OutputStream out = ex.getResponseBody();
        out.write(": open\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
        try {
            if (silentMs >= 0) {
                stopped.await(silentMs, TimeUnit.MILLISECONDS);
                String answer = JsonMappers.DEFAULT.writeValueAsString(Map.of("jsonrpc", "2.0", "id", request.get("id"),
                        "result", Map.of("content", List.of(Map.of("type", "text", "text", "late but whole")))));
                out.write(("data: " + answer + "\n\n").getBytes(StandardCharsets.UTF_8));
                ex.close();
                return;
            }
            while (!stopped.await(100, TimeUnit.MILLISECONDS)) {
                if (keepsAlive) {
                    out.write(": still here\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            }
        } catch (IOException e) {
            leftByClient.countDown();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private URI address() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
    }

    private McpCallResult call(PcRoute route, McpCall.Limits limits, String turn) {
        try (McpCall call = McpCall.open(audience -> turn, limits)) {
            return HttpMcpClient.stateless(address(), () -> "tok", route).call("screens", Map.of(), null);
        }
    }

    private static McpCall.Limits within(Duration request) {
        return new McpCall.Limits(request, Duration.ZERO);
    }

    @Test
    void aBodyThatStopsArrivingEndsAtTheLimitOfTheCall() {
        assertThatThrownBy(() -> call(null, within(SHORT), null)).isInstanceOf(McpClientException.class)
                .hasMessageContaining("응답을 멈췄거나").hasMessageContaining("1초");
    }

    @Test
    void aBodyThatStopsArrivingThroughThePcEndsAtTheLimitToo() {
        assertThatThrownBy(() -> call(throughPc(), within(SHORT), null)).isInstanceOf(McpClientException.class)
                .hasMessageContaining("응답을 멈췄거나").hasMessageContaining("1초");
    }

    @Test
    void theConnectionOfAnEndedCallIsLetGo() throws InterruptedException {
        keepsAlive = true;

        assertThatThrownBy(() -> call(null, within(SHORT), null)).isInstanceOf(McpClientException.class);
        assertThat(leftByClient.await(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aServerSilentForLessThanTheLimitStillAnswers() {
        silentMs = 1500;

        assertThat(said(call(null, within(Duration.ofSeconds(20)), null))).isEqualTo("late but whole");
        assertThat(said(call(throughPc(), within(Duration.ofSeconds(20)), null))).isEqualTo("late but whole");
    }

    @Test
    void aLimitOfZeroIsNoLimit() {
        silentMs = 1500;

        assertThat(said(call(null, McpCall.Limits.NONE, null))).isEqualTo("late but whole");
    }

    /** Such a server may say nothing while its PC call waits for the person. */
    @Test
    void aServerThatCanMakePcCallsIsGivenTheTimeOfOneAsWell() {
        silentMs = 1500;

        assertThat(said(call(null, new McpCall.Limits(SHORT, Duration.ofSeconds(20)), "turn"))).isEqualTo("late but whole");
        assertThatThrownBy(() -> call(null, new McpCall.Limits(SHORT, Duration.ofSeconds(20)), null))
                .isInstanceOf(McpClientException.class);
    }

    private static String said(McpCallResult result) {
        return ((McpCallResult.Done) result).text();
    }

    private static PcRoute throughPc() {
        return new PcRoute() {
            @Override
            public String sessionId() {
                return "s-1";
            }

            @Override
            public PcRoute as(String person) {
                return this;
            }

            @Override
            public void check(URI target) {
            }

            @Override
            public Socket open(URI target) {
                try {
                    return new Socket(target.getHost(), target.getPort());
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }
}
