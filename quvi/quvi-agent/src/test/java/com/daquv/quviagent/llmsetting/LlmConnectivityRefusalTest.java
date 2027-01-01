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
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * Purpose: invariant — 모델 목록이 설정 모델명을 확인해 줘도, 실제 호출이 오류 키가 아닌 4xx 로 거부되면 연결
 * 테스트는 실패이고 provider 원문을 보여 준다. 오류 키(408·425·429·5xx)는 목록이 낸 판정을 뒤집지 않는다.
 *
 * Rule: LLM-I18
 */
class LlmConnectivityRefusalTest {

    private static final String MODEL = "gpt-5.6-luna";

    /** 2026-11-09 Azure 의 gpt-5.6-luna 가 temperature 를 실은 질의마다 돌려준 거부와 같은 꼴. */
    private static final String REFUSAL =
            "{\"error\":{\"message\":\"Unsupported parameter: 'temperature' is not supported with this model.\","
                    + "\"type\":\"invalid_request_error\",\"param\":\"temperature\",\"code\":\"unsupported_parameter\"}}";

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

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 422})
    @Timeout(30)
    void 오류_키가_아닌_4xx_거부는_목록이_이름을_확인해도_실패다(int status) throws IOException {
        server.createContext("/v1/responses", exchange -> respond(exchange, status, REFUSAL));

        ConnectivityTestResult result = tester.test(setting());

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("HTTP " + status).contains("Unsupported parameter");
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 425, 429, 500, 503})
    @Timeout(30)
    void 오류_키는_목록_판정을_뒤집지_않는다(int status) throws IOException {
        server.createContext("/v1/responses", exchange -> respond(exchange, status, "{\"error\":\"busy\"}"));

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
