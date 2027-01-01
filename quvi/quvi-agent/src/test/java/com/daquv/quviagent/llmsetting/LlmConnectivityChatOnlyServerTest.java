package com.daquv.quviagent.llmsetting;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import java.util.function.Supplier;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.sun.net.httpserver.HttpExchange;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-14 Chat Completions 만 받는 OpenAI 호환 서버에 {@code modelType=gpt} 로 붙였더니
 * 모델 목록에 이름이 있다는 이유로 연결 테스트가 성공했고, 실제 질의는 모두 {@code /v1/responses} 404 로 죽었다.
 *
 * <p>잠그는 주장: 목록이 모델명을 확인해 줘도, 실제 호출의 endpoint 가 없으면(404·405) 연결 테스트는 실패이고
 * 그 서버가 Responses API 를 받지 않는다고 말하며 provider 원문도 함께 보여 준다. 일시 오류(5xx)는 지금처럼 판정을 뒤집지 않는다.
 *
 * Rule: LLM-I7, LLM-I18
 */
class LlmConnectivityChatOnlyServerTest {

    private static final String MODEL = "gpt-5.5-mini";

    private HttpServer server;
    private ExecutorService serverPool;
    private String baseUrl;

    @TempDir
    Path tempDir;

    private LlmConnectivityTester tester;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverPool = Executors.newFixedThreadPool(2);
        server.setExecutor(serverPool);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/v1/models", exchange ->
                respond(exchange, 200, "{\"data\":[{\"id\":\"" + MODEL + "\"}]}"));

        tester = new LlmConnectivityTester(new LlmHttpTransport());
        ReflectionTestUtils.setField(tester, "testTimeoutMs", 10_000L);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        serverPool.shutdownNow();
    }

    @Test
    @Timeout(30)
    void responses_endpoint_가_404_면_목록이_이름을_확인해도_실패다() throws IOException {
        server.createContext("/v1/responses", exchange -> respond(exchange, 404, "{\"detail\":\"Not Found\"}"));

        ConnectivityTestResult result = tester.test(setting());

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("Responses API").contains("/v1/responses").contains("Not Found");
    }

    @Test
    @Timeout(30)
    void responses_endpoint_가_405_여도_실패다() throws IOException {
        server.createContext("/v1/responses", exchange -> respond(exchange, 405, "{\"detail\":\"Method Not Allowed\"}"));

        ConnectivityTestResult result = tester.test(setting());

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("Responses API").contains("Method Not Allowed");
    }

    @Test
    @Timeout(30)
    void 일시_오류는_목록_판정을_뒤집지_않는다() throws IOException {
        server.createContext("/v1/responses", exchange -> respond(exchange, 503, "{\"error\":\"overloaded\"}"));

        ConnectivityTestResult result = tester.test(setting());

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("토큰 비율 측정 실패");
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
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
