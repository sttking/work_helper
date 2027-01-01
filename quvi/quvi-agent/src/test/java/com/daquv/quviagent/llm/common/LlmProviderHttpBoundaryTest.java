package com.daquv.quviagent.llm.common;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.runtime.llm.LlmCallRetry;
import com.daquv.quviagent.llm.auth.RequestSigner;
import com.sun.net.httpserver.HttpServer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — quvi-data ↔ LLM provider HTTP 경계에서 실패가 어떤 재시도 키로 올라오는가, 그리고 동시 호출 상한.
 * provider 가 429·503 에 실어 보낸 Retry-After 는 예외까지 살아 올라오고, 연결 거부·응답 도중 끊김은 연결 오류로,
 * 응답 없음은 타임아웃으로, 취소가 아닌 인터럽트는 오류 키 없는 실패로 분류된다. 실제 소켓 위에서 429 는 다시 보내 성공하고, 타임아웃은 제품 기본값에서 다시 보내지
 * 않는다. 동시 호출 상한은 실제 소켓 위에서도 지켜지고, 요청 인증(서명·토큰)은 자리를 쥔 뒤에 만들어진다.
 *
 * Rule: LLM-I12, LLM-I15
 */
class LlmProviderHttpBoundaryTest {

    private static final String PATH = "/v1/chat/completions";

    private HttpServer server;
    private ExecutorService serverPool;
    private String url;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverPool = Executors.newFixedThreadPool(16);
        server.setExecutor(serverPool);
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + PATH;
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        serverPool.shutdownNow();
    }

    private LlmHttpClient client(int maxConcurrent, Duration requestTimeout) {
        LlmHttpTransport transport = new LlmHttpTransport(() -> new LlmCallPolicy(maxConcurrent, LlmRetryPolicy.DEFAULT));
        return new LlmHttpClient(transport, LlmHttpClient.Options.DEFAULT.withVersion(HttpClient.Version.HTTP_1_1)
                .withConnectTimeout(Duration.ofSeconds(2)).withRequestTimeout(requestTimeout));
    }

    private void reply(int status, String body, Map<String, String> headers) {
        server.createContext(PATH, exchange -> {
            exchange.getRequestBody().readAllBytes();
            headers.forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    @Test
    @Timeout(30)
    @DisplayName("429 의 Retry-After(초)는 예외까지 살아 올라온다")
    void rateLimitCarriesRetryAfterSeconds() {
        reply(429, "{\"error\":\"slow down\"}", Map.of("Retry-After", "7"));

        assertThatThrownBy(() -> client(4, Duration.ofSeconds(5)).post(url, "{}", Map.of()))
                .isInstanceOfSatisfying(LlmRateLimitException.class, e -> {
                    assertThat(e.getRetryAfterSeconds()).isEqualTo(7L);
                    assertThat(LlmRetryPolicy.keyOf(e)).isEqualTo("429");
                });
    }

    @Test
    @Timeout(30)
    @DisplayName("Retry-After 가 HTTP-date 여도 남은 초로 읽는다")
    void retryAfterAsHttpDate() {
        String at = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(90));
        reply(429, "{}", Map.of("Retry-After", at));

        assertThatThrownBy(() -> client(4, Duration.ofSeconds(5)).post(url, "{}", Map.of()))
                .isInstanceOfSatisfying(LlmRateLimitException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isBetween(80L, 90L));
    }

    @Test
    @Timeout(30)
    @DisplayName("503 도 Retry-After 를 싣고 자기 status 를 키로 갖는다")
    void serviceUnavailableCarriesRetryAfter() {
        reply(503, "{\"error\":\"overloaded\"}", Map.of("Retry-After", "3"));

        assertThatThrownBy(() -> client(4, Duration.ofSeconds(5)).post(url, "{}", Map.of()))
                .isInstanceOfSatisfying(LlmHttpException.class, e -> {
                    assertThat(e).isNotInstanceOf(LlmRateLimitException.class);
                    assertThat(e.getRetryAfterSeconds()).isEqualTo(3L);
                    assertThat(LlmRetryPolicy.keyOf(e)).isEqualTo("503");
                });
    }

    @Test
    @Timeout(30)
    @DisplayName("Retry-After 가 없으면 null — 정책이 지수 backoff 로 정한다")
    void noRetryAfterHeader() {
        reply(429, "{}", Map.of());

        assertThatThrownBy(() -> client(4, Duration.ofSeconds(5)).post(url, "{}", Map.of()))
                .isInstanceOfSatisfying(LlmRateLimitException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isNull());
    }

    @Test
    @Timeout(30)
    @DisplayName("401 은 인증 실패이고 키가 없다 — 다시 보내지 않는다")
    void unauthorizedIsNotRetryable() {
        reply(401, "{\"error\":\"invalid key\"}", Map.of());

        assertThatThrownBy(() -> client(4, Duration.ofSeconds(5)).post(url, "{}", Map.of()))
                .isInstanceOfSatisfying(LlmAuthenticationException.class,
                        e -> assertThat(LlmRetryPolicy.keyOf(e)).isNull());
    }

    @Test
    @Timeout(30)
    @DisplayName("연결 거부는 연결 오류(connection 키)로 분류된다")
    void refusedConnectionIsAConnectionError() throws IOException {
        int closedPort = RefusingPort.take();

        assertThatThrownBy(() -> client(4, Duration.ofSeconds(5))
                .post("http://127.0.0.1:" + closedPort + PATH, "{}", Map.of()))
                .isInstanceOfSatisfying(LlmConnectionException.class,
                        e -> assertThat(LlmRetryPolicy.keyOf(e)).isEqualTo(LlmRetryPolicy.CONNECTION));
    }

    @Test
    @Timeout(30)
    @DisplayName("응답이 오지 않아 시간이 다 되면 타임아웃(timeout 키)이고, 제품 기본값은 다시 보내지 않는다")
    void silentServerIsATimeout() {
        server.createContext(PATH, exchange -> {
            try {
                Thread.sleep(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });

        assertThatThrownBy(() -> client(4, Duration.ofMillis(300)).post(url, "{}", Map.of()))
                .isInstanceOfSatisfying(LlmTimeoutException.class, e -> {
                    assertThat(LlmRetryPolicy.keyOf(e)).isEqualTo(LlmRetryPolicy.TIMEOUT);
                    assertThat(LlmRetryPolicy.DEFAULT.retriesFor(e)).isZero();
                });
    }

    @Test
    @Timeout(30)
    @DisplayName("취소가 아닌 인터럽트는 타임아웃이 아니다 — 오류 키가 없어 timeout 횟수로 다시 하지 않고, 인터럽트 플래그는 남는다")
    void interruptThatIsNotACancellationHasNoErrorKey() throws Exception {
        CountDownLatch arrived = new CountDownLatch(1);
        server.createContext(PATH, exchange -> {
            arrived.countDown();
            try {
                Thread.sleep(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        LlmHttpClient client = client(4, Duration.ofSeconds(10));
        LlmRetryPolicy timeoutRetried = new LlmRetryPolicy(Map.of(LlmRetryPolicy.TIMEOUT, 3), 0, 0);
        CompletableFuture<RuntimeException> thrown = new CompletableFuture<>();
        CompletableFuture<Boolean> flagKept = new CompletableFuture<>();
        Thread caller = new Thread(() -> {
            try {
                client.post(url, "{}", Map.of());
                thrown.complete(null);
            } catch (RuntimeException e) {
                thrown.complete(e);
            }
            flagKept.complete(Thread.currentThread().isInterrupted());
        });
        caller.start();
        assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();

        caller.interrupt();

        RuntimeException failure = thrown.get(10, TimeUnit.SECONDS);
        assertThat(failure).isNotNull().isNotInstanceOf(LlmTimeoutException.class);
        assertThat(LlmRetryPolicy.keyOf(failure)).isNull();
        assertThat(timeoutRetried.retriesFor(failure)).isZero();
        assertThat(flagKept.get(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @Timeout(30)
    @DisplayName("스트림 도중 연결이 끊기면 연결 오류로 올라온다")
    void streamCutMidBodyIsAConnectionError() {
        server.createContext(PATH, exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 10_000);
            OutputStream out = exchange.getResponseBody();
            out.write("data: {\"partial\":true}\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            // 약속한 길이를 다 보내지 않고 닫는다
            try {
                exchange.close();
            } catch (RuntimeException ignored) {
                // 서버 쪽 정리 실패는 이 시험의 관심이 아니다
            }
        });
        List<String> lines = new ArrayList<>();

        assertThatThrownBy(() -> client(4, Duration.ofSeconds(5)).postStream(url, "{}", Map.of(), lines::add))
                .isInstanceOf(LlmException.class)
                .satisfies(e -> assertThat(LlmRetryPolicy.keyOf(e)).isEqualTo(LlmRetryPolicy.CONNECTION));
    }

    @Test
    @Timeout(60)
    @DisplayName("동시 호출 상한은 실제 소켓 위에서도 지켜지고, 초과분은 실패하지 않고 모두 끝난다")
    void concurrentCallCapHoldsOnTheWire() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        server.createContext(PATH, exchange -> {
            peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                exchange.getRequestBody().readAllBytes();
                Thread.sleep(60);
                byte[] ok = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, ok.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(ok);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
        });
        LlmHttpClient client = client(2, Duration.ofSeconds(20));

        ExecutorService callers = Executors.newFixedThreadPool(10);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                results.add(callers.submit(() -> client.post(url, "{}", Map.of())));
            }
            for (Future<String> r : results) {
                assertThat(r.get(30, TimeUnit.SECONDS)).contains("ok");
            }
        } finally {
            callers.shutdownNow();
        }

        assertThat(peak.get()).isLessThanOrEqualTo(2);
    }

    @Test
    @Timeout(30)
    @DisplayName("요청 인증은 자리를 쥔 뒤에 만든다 — 자리를 기다리는 동안 서명이 낡지 않는다")
    void signsOnlyAfterTheSlotIsHeld() throws Exception {
        CountDownLatch firstAtServer = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        server.createContext(PATH, exchange -> {
            try {
                exchange.getRequestBody().readAllBytes();
                firstAtServer.countDown();
                releaseFirst.await(10, TimeUnit.SECONDS);
                byte[] ok = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, ok.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(ok);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        LlmHttpTransport transport = new LlmHttpTransport(() -> new LlmCallPolicy(1, LlmRetryPolicy.DEFAULT));
        AtomicInteger signed = new AtomicInteger();
        RequestSigner counting = (method, uri, body, headers) -> signed.incrementAndGet();
        LlmHttpClient client = new LlmHttpClient(transport, LlmHttpClient.Options.DEFAULT.withVersion(HttpClient.Version.HTTP_1_1)
                .withConnectTimeout(Duration.ofSeconds(2)).withRequestTimeout(Duration.ofSeconds(20)), counting);

        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = callers.submit(() -> client.post(url, "{}", Map.of()));
            assertThat(firstAtServer.await(10, TimeUnit.SECONDS)).isTrue();
            Future<String> queued = callers.submit(() -> client.post(url, "{}", Map.of()));

            Thread.sleep(500);
            assertThat(signed.get()).as("자리를 기다리는 호출이 벌써 서명했다").isEqualTo(1);

            releaseFirst.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).contains("ok");
            assertThat(queued.get(10, TimeUnit.SECONDS)).contains("ok");
            assertThat(signed.get()).isEqualTo(2);
        } finally {
            releaseFirst.countDown();
            callers.shutdownNow();
        }
    }

    @Test
    @Timeout(30)
    @DisplayName("429 는 실제 소켓 위에서 다시 보내 성공하고, 타임아웃은 제품 기본값에서 한 번만 보낸다")
    void retriesOnTheWireByKey() {
        AtomicInteger hits = new AtomicInteger();
        server.createContext(PATH, exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean limited = hits.incrementAndGet() <= 2;
            if (limited) exchange.getResponseHeaders().add("Retry-After", "0");
            byte[] body = (limited ? "{\"error\":\"slow down\"}" : "{\"ok\":true}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(limited ? 429 : 200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        LlmHttpClient client = client(4, Duration.ofSeconds(5));
        LlmRetryPolicy noWait = new LlmRetryPolicy(LlmRetryPolicy.DEFAULT.retries(), 0, 0);

        String answer = LlmCallRetry.run(() -> CompletableFuture.supplyAsync(() -> client.post(url, "{}", Map.of())),
                noWait, () -> true, null, "boundary").join();

        assertThat(answer).contains("ok");
        assertThat(hits.get()).isEqualTo(3);
    }

    @Test
    @Timeout(30)
    @DisplayName("응답 없는 서버에는 제품 기본값에서 한 번만 보낸다 — 최악 대기가 배가 되지 않는다")
    void timeoutIsNotRepeatedByDefault() {
        AtomicInteger hits = new AtomicInteger();
        server.createContext(PATH, exchange -> {
            hits.incrementAndGet();
            try {
                Thread.sleep(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        LlmHttpClient client = client(4, Duration.ofMillis(300));
        LlmRetryPolicy noWait = new LlmRetryPolicy(LlmRetryPolicy.DEFAULT.retries(), 0, 0);

        assertThatThrownBy(() -> LlmCallRetry.run(
                () -> CompletableFuture.supplyAsync(() -> client.post(url, "{}", Map.of())),
                noWait, () -> true, null, "boundary").join())
                .hasCauseInstanceOf(LlmTimeoutException.class);
        assertThat(hits.get()).isEqualTo(1);
    }
}
