package com.daquv.quviagent.llm;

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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import com.daquv.quviagent.llm.common.ImageInputSupport;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmConfigFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — reading from a screen whether a model takes images returns at once even when the model server
 * does not answer: no part of the background probe, the context-window lookup that precedes every call included, runs
 * on the reader's thread. A real HTTP server holds the model-list request open.
 *
 * Rule: LLM-I20
 */
@Isolated
class ImageInputReadWireTest {

    private static final String OK = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"OK\"},"
            + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";

    private final CountDownLatch modelListHeld = new CountDownLatch(1);
    private final CountDownLatch modelListAsked = new CountDownLatch(1);
    private final ExecutorService serverThreads = Executors.newCachedThreadPool();
    private HttpServer server;
    private String baseUrl;
    private LlmConfig config;

    @TempDir
    Path tempDir;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/", this::respond);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        modelListHeld.countDown();
        server.stop(0);
        serverThreads.shutdownNow();
        if (config != null) {
            ImageInputSupport.forget(config);
        }
    }

    @Test
    @Timeout(30)
    void anUnknownModelReadsAsNoAtOnceWhileTheModelServerHoldsTheWindowLookup() throws Exception {
        LlmClient client = client();

        long started = System.nanoTime();
        boolean read = client.supportsImageInputWithoutWaiting();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(read).isFalse();
        assertThat(modelListAsked.await(10, TimeUnit.SECONDS)).as("the probe still runs, in the background").isTrue();
        // 창 조회의 타임아웃(초 단위)보다 훨씬 짧다 — 읽는 스레드가 그 조회를 기다렸다면 넘는다
        assertThat(elapsedMs).isLessThan(1000);

        modelListHeld.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!client.supportsImageInputWithoutWaiting() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(client.supportsImageInputWithoutWaiting()).as("the background probe's answer is read next").isTrue();
    }

    private LlmClient client() throws IOException {
        LlmSettings setting = LlmSettings.builder()
                .llmModelType("vllm")
                .llmModelName("served-model")
                .llmUrl(baseUrl)
                .llmStreaming(false)
                .llmMaxTokens(128)
                .llmTemperature(0.0)
                .build();
        config = RegisteredCredentials.config(setting, "{\"credentials\":{\"vllm\":{\"type\":\"none\"}}}");
        return new LlmClient(config, new LlmHttpTransport());
    }

    private void respond(HttpExchange exchange) throws IOException {
        String reply = OK;
        if ("GET".equals(exchange.getRequestMethod()) && exchange.getRequestURI().getPath().endsWith("/models")) {
            modelListAsked.countDown();
            try {
                modelListHeld.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            reply = "{\"object\":\"list\",\"data\":[{\"id\":\"served-model\",\"max_model_len\":8192}]}";
        } else {
            exchange.getRequestBody().readAllBytes();
        }
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
