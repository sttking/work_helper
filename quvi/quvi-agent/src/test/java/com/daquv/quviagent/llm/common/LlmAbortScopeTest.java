package com.daquv.quviagent.llm.common;

import com.daquv.quviagent.llm.util.LlmAsync;
import com.daquv.quviagent.llm.util.LlmAsyncExecutorSwap;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Isolated;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 취소된 LLM 호출의 <b>회수 지연 상한</b>. 협조적 취소 플래그는 다음 iteration
 *          경계에서만 읽히므로, 이미 나가 있는 HTTP 호출은 응답이 오거나 request timeout(기본 300초)이
 *          칠 때까지 llmExecutor 스레드·소켓을 물고 토큰을 계속 생성한다. 여기서 잠그는 정량 보증은
 *          "취소 후 in-flight 호출이 {@link #ABORT_BUDGET_MS}ms 안에 반환한다" — 즉 상한이 timeout 이
 *          아니라 abort 라는 것. 이 성질이 깨지면 테스트는 request timeout 까지 걸려 실패한다.
 *
 *          <p>이 상한이 잠그는 계약: "취소는 진행 중인 외부 호출까지
 *          끊는다 — 다음 단계 경계로 미루지 않는다".
 *
 * Rule: NR-I1
 */
// 경과시간 상한을 단언한다 — 다른 테스트와 CPU 를 나눠 쓰면 상한이 부하 측정이 된다.
@Isolated
class LlmAbortScopeTest {

    /** 취소가 실제로 소켓을 끊었다면 이 안에 반환된다. request timeout(아래 30초)과 충분히 벌린 값. */
    private static final long ABORT_BUDGET_MS = 3_000;

    /** 테스트용 request timeout — 이 값까지 걸리면 "abort 가 아니라 timeout 이 끝냈다"는 뜻이다. */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private HttpServer server;
    private ExecutorService serverPool;
    private String baseUrl;

    /** 서버 핸들러를 붙잡아 두는 신호 — 테스트가 끝날 때 풀어준다. */
    private final CountDownLatch releaseServer = new CountDownLatch(1);
    /** 서버가 요청을 실제로 받았음(= 호출이 in-flight 임)을 알리는 신호. */
    private final CountDownLatch requestArrived = new CountDownLatch(1);

    private final LlmAbortScope scope = new LlmAbortScope();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverPool = Executors.newFixedThreadPool(2);
        server.setExecutor(serverPool);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        releaseServer.countDown();
        server.stop(0);
        serverPool.shutdownNow();
    }

    @Test
    @Timeout(20)
    void abortEndsACallThatIsWaitingOnAServerThatNeverResponds() throws Exception {
        // Given — 요청은 도착했지만 서버가 응답을 시작조차 하지 않는 상태(헤더 대기에서 블로킹)
        server.createContext("/silent", exchange -> {
            requestArrived.countDown();
            awaitRelease();
            exchange.close();
        });
        CallResult call = callInBackground(() -> newClient().post(baseUrl + "/silent", "{}", jsonHeaders()));
        assertThat(requestArrived.await(5, TimeUnit.SECONDS)).isTrue();

        // When — 취소 확정
        long startedAt = System.nanoTime();
        scope.abort();

        // Then — 상한은 request timeout 이 아니라 abort 다. 여기서 이 성질이 깨지면 30초를 기다리게 된다.
        assertThat(call.finished.await(ABORT_BUDGET_MS, TimeUnit.MILLISECONDS)).isTrue();
        assertThat(elapsedMsSince(startedAt)).isLessThan(ABORT_BUDGET_MS);
        assertThat(call.thrown.get()).isInstanceOf(LlmCancelledException.class);
    }

    @Test
    @Timeout(20)
    void abortEndsAGetThatIsWaitingOnAServerThatNeverResponds() throws Exception {
        // Given — turn 중 캐시 miss 로 타는 메타데이터 GET 도 그 turn 의 외부 호출이다
        server.createContext("/silent-get", exchange -> {
            requestArrived.countDown();
            awaitRelease();
            exchange.close();
        });
        CallResult call = callInBackground(() -> newClient().get(baseUrl + "/silent-get", Map.of(), REQUEST_TIMEOUT));
        assertThat(requestArrived.await(5, TimeUnit.SECONDS)).isTrue();

        // When
        long startedAt = System.nanoTime();
        scope.abort();

        // Then
        assertThat(call.finished.await(ABORT_BUDGET_MS, TimeUnit.MILLISECONDS)).isTrue();
        assertThat(elapsedMsSince(startedAt)).isLessThan(ABORT_BUDGET_MS);
        assertThat(call.thrown.get()).isInstanceOf(LlmCancelledException.class);
        assertThat(call.interruptedOnExit.get()).isFalse();
    }

    @Test
    @Timeout(20)
    void abortEndsAStreamingCallWhileTokensAreStillArriving() throws Exception {
        // Given — 토큰이 계속 흘러 read 가 막히지 않는 스트림. 인터럽트에 기대지 않고도 끊겨야 한다.
        server.createContext("/stream", exchange -> {
            requestArrived.countDown();
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                while (releaseServer.getCount() > 0) {
                    out.write("data: token\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(10);
                }
            } catch (Exception ignored) {
                // 클라이언트가 스트림을 닫으면 write 가 깨진다 — 그게 정상 종료 경로다.
            } finally {
                exchange.close();
            }
        });
        List<String> received = new ArrayList<>();
        CallResult call = callInBackground(() -> {
            newClient().postStream(baseUrl + "/stream", "{}", jsonHeaders(),
                    line -> received.add(line));
            return null;
        });
        assertThat(requestArrived.await(5, TimeUnit.SECONDS)).isTrue();
        waitUntilLinesArrive(received);

        // When
        long startedAt = System.nanoTime();
        scope.abort();

        // Then — 스트림이 끝나기를 기다리지 않고 라인 경계에서 빠져나온다
        assertThat(call.finished.await(ABORT_BUDGET_MS, TimeUnit.MILLISECONDS)).isTrue();
        assertThat(elapsedMsSince(startedAt)).isLessThan(ABORT_BUDGET_MS);
        assertThat(call.thrown.get()).isInstanceOf(LlmCancelledException.class);
    }

    @Test
    @Timeout(20)
    void abortedScopeRejectsACallThatHasNotLeftYet() throws Exception {
        // Given — 취소가 먼저 도착한 뒤 시작되는 호출(체인이 이미 버려진 상태)
        AtomicBoolean serverTouched = new AtomicBoolean(false);
        server.createContext("/never", exchange -> {
            serverTouched.set(true);
            exchange.close();
        });
        scope.abort();

        // When
        CallResult call = callInBackground(() -> newClient().post(baseUrl + "/never", "{}", jsonHeaders()));

        // Then — 소켓을 열지도 않는다. 취소 뒤에 새 요청을 내보내면 취소가 무의미해진다.
        assertThat(call.finished.await(ABORT_BUDGET_MS, TimeUnit.MILLISECONDS)).isTrue();
        assertThat(call.thrown.get()).isInstanceOf(LlmCancelledException.class);
        assertThat(serverTouched).isFalse();
    }

    @Test
    @Timeout(20)
    void abortLeavesNoInterruptFlagOnTheWorkerThread() throws Exception {
        // Given — abort 는 인터럽트로 호출을 깨우는데, llmExecutor 는 스레드를 재사용한다.
        server.createContext("/silent2", exchange -> {
            requestArrived.countDown();
            awaitRelease();
            exchange.close();
        });
        CallResult call = callInBackground(() -> newClient().post(baseUrl + "/silent2", "{}", jsonHeaders()));
        assertThat(requestArrived.await(5, TimeUnit.SECONDS)).isTrue();

        // When
        scope.abort();
        assertThat(call.finished.await(ABORT_BUDGET_MS, TimeUnit.MILLISECONDS)).isTrue();

        // Then — 인터럽트 플래그를 남기고 반환하면 이 스레드가 받는 다음 작업이 엉뚱하게 깨진다
        assertThat(call.interruptedOnExit.get()).isFalse();
    }

    @Test
    @Timeout(20)
    void scopeCrossesTheAsyncSubmitBoundary() throws Exception {
        // Given — 실제 경로: node 가 제출 스레드에 bind → LlmAsync 가 worker 로 옮김 → LlmHttpClient 가 읽음.
        // 이 전달이 끊기면 위 세 성질이 전부 조용히 무력화된다(호출은 그냥 timeout 까지 산다).
        // executor 는 JVM 전역이라 앞서 뜬 context 의 llmExecutor 가 남아 있을 수 있다 — 이 테스트의 worker 로 고정한다.
        ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "llm-abort-test-worker"));
        AtomicReference<LlmAbortScope> seenOnWorker = new AtomicReference<>();
        AtomicReference<String> workerThread = new AtomicReference<>();

        // When
        try (LlmAsyncExecutorSwap swap = LlmAsyncExecutorSwap.use(worker);
             LlmAbortScope.Binding bound = LlmAbortScope.bind(scope)) {
            LlmAsync.supplyAsync(() -> {
                workerThread.set(Thread.currentThread().getName());
                seenOnWorker.set(LlmAbortScope.current());
                return null;
            }).join();
        } finally {
            worker.shutdownNow();
        }

        // Then
        assertThat(workerThread.get()).isEqualTo("llm-abort-test-worker");
        assertThat(seenOnWorker.get()).isSameAs(scope);
        // 제출 스레드의 바인딩은 원상복구된다 — 다음 turn 의 호출이 남의 scope 를 물려받지 않게.
        assertThat(LlmAbortScope.current()).isNull();
    }

    // ===== helpers =====

    /** 실제 provider 와 동일한 경로를 쓰되, version·타임아웃만 테스트용으로 고정한 client. */
    private LlmHttpClient newClient() {
        return new LlmHttpClient(new LlmHttpTransport(), LlmHttpClient.Options.DEFAULT
                .withVersion(HttpClient.Version.HTTP_1_1).withConnectTimeout(Duration.ofSeconds(5))
                .withRequestTimeout(REQUEST_TIMEOUT));
    }

    private static Map<String, String> jsonHeaders() {
        return Map.of("Content-Type", "application/json");
    }

    /** scope 를 바인딩한 별도 스레드에서 호출 — 취소는 언제나 다른 스레드에서 온다. */
    private CallResult callInBackground(ThrowingSupplier body) {
        CallResult result = new CallResult();
        Thread caller = new Thread(() -> {
            try (LlmAbortScope.Binding bound = LlmAbortScope.bind(scope)) {
                body.get();
            } catch (Throwable t) {
                result.thrown.set(t);
            } finally {
                result.interruptedOnExit.set(Thread.currentThread().isInterrupted());
                result.finished.countDown();
            }
        }, "llm-abort-test-caller");
        caller.setDaemon(true);
        caller.start();
        return result;
    }

    private void waitUntilLinesArrive(List<String> received) throws InterruptedException {
        for (int i = 0; i < 200 && received.isEmpty(); i++) {
            Thread.sleep(10);
        }
        assertThat(received).isNotEmpty();
    }

    private void awaitRelease() {
        try {
            releaseServer.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long elapsedMsSince(long startedAtNanos) {
        return (System.nanoTime() - startedAtNanos) / 1_000_000;
    }

    private static final class CallResult {
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        final AtomicBoolean interruptedOnExit = new AtomicBoolean();
    }

    @FunctionalInterface
    private interface ThrowingSupplier {
        Object get() throws Exception;
    }
}
