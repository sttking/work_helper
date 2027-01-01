package com.daquv.quviagent.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * incident — threads ran out for a while, and after they came back every sign-in and MCP call still failed with "selector manager
 * closed" until a restart (2026-12-25): the JDK's client does not outlive its selector thread. The call that meets the dead client fails
 * once and is not sent again; the next one goes through.
 */
class RenewingHttpClientTest {

    private final AtomicBoolean starved = new AtomicBoolean();
    private final AtomicInteger made = new AtomicInteger();
    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger sent = new AtomicInteger();
    private final List<String> arrived = new CopyOnWriteArrayList<>();
    private ExecutorService threads;
    private HttpServer server;
    private HttpRequest request;

    @BeforeEach
    void setUp() throws Exception {
        threads = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            arrived.add(exchange.getRequestURI().getPath());
            if ("POST".equals(exchange.getRequestMethod())) {
                starved.set(true);
                // A client task still running would read the answer itself, and the request would succeed before the client dies.
                while (running.get() > 0) {
                    Thread.onSpinWait();
                }
            }
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
        server.start();
        request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"))
                .timeout(Duration.ofSeconds(10)).build();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        threads.shutdownNow();
    }

    // 셀렉터 스레드가 일을 넘기려다 스레드를 만들지 못한 것과 같다.
    private HttpClient plain() {
        made.incrementAndGet();
        Executor executor = task -> {
            if (starved.get() && Thread.currentThread().getName().contains("SelectorManager")) {
                throw new OutOfMemoryError("unable to create native thread");
            }
            running.incrementAndGet();
            threads.execute(() -> {
                try {
                    task.run();
                } finally {
                    running.decrementAndGet();
                }
            });
        };
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).executor(executor).build();
    }

    private int send(HttpClient client) throws Exception {
        HttpRequest numbered = HttpRequest.newBuilder(request.uri().resolve("/" + sent.incrementAndGet()))
                .timeout(Duration.ofSeconds(10)).build();
        return client.send(numbered, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private void starve(HttpClient client) {
        starved.set(true);
        assertThatThrownBy(() -> send(client)).isInstanceOf(IOException.class);
        starved.set(false);
    }

    @Test
    void theJdkClientStaysDeadAfterThreadsComeBack() throws Exception {
        HttpClient client = plain();
        assertThat(send(client)).isEqualTo(200);
        starve(client);

        assertThatThrownBy(() -> send(client)).isInstanceOf(IOException.class).hasMessageContaining("selector manager closed");
    }

    @Test
    void aSendAfterThreadsComeBackGoesThroughANewClientAndNothingIsSentTwice() throws Exception {
        HttpClient client = new RenewingHttpClient(this::plain);
        assertThat(send(client)).isEqualTo(200);
        starve(client);

        assertThat(send(client)).isEqualTo(200);
        // Whether the failed request, /2, arrived is open: the connection /1 left can carry it out before the dying selector closes it.
        assertThat(arrived).doesNotHaveDuplicates().contains("/1", "/3");
        assertThat(made).hasValue(2);
    }

    @Test
    void anAsynchronousSendRenewsTheClientToo() throws Exception {
        HttpClient client = new RenewingHttpClient(this::plain);
        starved.set(true);
        assertThat(client.sendAsync(request, HttpResponse.BodyHandlers.ofString())).failsWithin(Duration.ofSeconds(10));
        starved.set(false);

        assertThat(send(client)).isEqualTo(200);
    }

    @Test
    void aRequestThatHadAlreadyArrivedWhenTheClientDiedIsNotSentAgain() throws Exception {
        HttpClient client = new RenewingHttpClient(this::plain);
        HttpRequest rotation = HttpRequest.newBuilder(request.uri()).timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=refresh_token")).build();

        assertThatThrownBy(() -> client.send(rotation, HttpResponse.BodyHandlers.ofString())).isInstanceOf(IOException.class);
        starved.set(false);

        assertThat(send(client)).isEqualTo(200);
        assertThat(arrived).containsExactly("/", "/1");
        assertThat(made).hasValue(2);
    }

    @Test
    void cancellingTheAnswerCancelsTheRequest() {
        CompletableFuture<HttpResponse<String>> request = new CompletableFuture<>();
        HttpClient jdk = mock(HttpClient.class);
        when(jdk.<String>sendAsync(any(), any())).thenReturn(request);

        new RenewingHttpClient(() -> jdk).sendAsync(this.request, HttpResponse.BodyHandlers.ofString()).cancel(true);

        assertThat(request).isCancelled();
    }

    @Test
    void anOrdinaryFailureKeepsTheClient() {
        HttpClient client = new RenewingHttpClient(this::plain);
        server.stop(0);

        assertThatThrownBy(() -> send(client)).isInstanceOf(IOException.class);
        assertThat(made).hasValue(1);
    }
}
