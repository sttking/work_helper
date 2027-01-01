package com.daquv.quviagent.llmsetting;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import java.util.function.Supplier;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 실제 호출을 기다리다 스레드가 인터럽트되면 연결 테스트는 실패로 끝나되
 * 인터럽트 상태를 지우지 않는다(부른 쪽이 종료 신호를 이어받는다).
 */
class LlmConnectivityInterruptTest {

    private static final String MODEL = "gpt-5.6-luna";

    private HttpServer server;
    private ExecutorService serverPool;
    private String baseUrl;
    private final CountDownLatch chatReceived = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @TempDir
    Path tempDir;

    private LlmConnectivityTester tester;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverPool = Executors.newFixedThreadPool(4);
        server.setExecutor(serverPool);
        server.createContext("/v1/models", exchange -> {
            byte[] bytes = "{\"data\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.createContext("/v1/responses", exchange -> {
            chatReceived.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        tester = new LlmConnectivityTester(new LlmHttpTransport());
        ReflectionTestUtils.setField(tester, "testTimeoutMs", 20_000L);
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        server.stop(0);
        serverPool.shutdownNow();
    }

    @Test
    @Timeout(30)
    void 인터럽트된_연결_테스트는_실패로_끝나고_인터럽트_상태를_남긴다() throws Exception {
        AtomicReference<ConnectivityTestResult> result = new AtomicReference<>();
        AtomicBoolean interruptedAfter = new AtomicBoolean();
        Supplier<LlmConfig> setting = setting();
        Thread caller = new Thread(() -> {
            result.set(tester.test(setting));
            interruptedAfter.set(Thread.currentThread().isInterrupted());
        });
        caller.start();

        assertThat(chatReceived.await(15, TimeUnit.SECONDS)).isTrue();
        caller.interrupt();
        caller.join(15_000);

        assertThat(caller.isAlive()).isFalse();
        assertThat(result.get().ok()).isFalse();
        assertThat(interruptedAfter.get()).isTrue();
    }

    private Supplier<LlmConfig> setting() throws IOException {
        String keys =
                "{\"version\":\"1.0\",\"credentials\":{\"openai\":{\"type\":\"api_key\",\"api_key\":\"sk-test\"}}}";
        LlmSettings settings = LlmSettings.builder()
                .llmModelType("gpt")
                .llmModelName(MODEL)
                .llmUrl(baseUrl + "/v1")
                .llmStreaming(false)
                .llmMaxTokens(128)
                .llmTemperature(0.0)
                .build();
        return () -> RegisteredCredentials.config(settings, keys);
    }
}
