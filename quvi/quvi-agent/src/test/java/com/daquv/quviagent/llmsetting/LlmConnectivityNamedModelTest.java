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
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-12-03 (#8895) gemini API key 연결에서 모델 이름을 없는 이름으로 바꿔 시험해도 초록
 * '연결됨 · 실제 호출 1회 성공' 이 떴다. 호출이 Endpoint URL 에 적힌 모델로 갔기 때문이다.
 *
 * <p>잠그는 것: 연결 시험은 등록한 이름의 모델을 부른다 — 없는 이름이면 주소에 있는 모델이 적혀 있어도 실패하고, 있는 이름이면
 * 주소에 다른 모델이 적혀 있어도 그 이름으로 성공한다.
 *
 * Rule: LLM-I30
 */
class LlmConnectivityNamedModelTest {

    private static final String URL_MODEL = "gemini-2.5-flash";

    private static final String OTHER_MODEL = "gemini-2.5-pro";

    private static final String ANSWER = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"OK\"}]},"
            + "\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":300,\"candidatesTokenCount\":1}}";

    private HttpServer server;
    private ExecutorService serverPool;
    private String baseUrl;
    private final List<String> generatePaths = new CopyOnWriteArrayList<>();

    @TempDir
    Path tempDir;

    private LlmConnectivityTester tester;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverPool = Executors.newFixedThreadPool(2);
        server.setExecutor(serverPool);
        server.createContext("/", this::respond);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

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
    void aNameTheServerDoesNotHaveFailsEvenWhenTheAddressNamesAModelThatExists() throws IOException {
        ConnectivityTestResult result = tester.test(setting("no-such-model"));

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("no-such-model").contains("model not found");
    }

    @Test
    @Timeout(30)
    void anotherModelOfTheServerIsTheOneCalled() throws IOException {
        ConnectivityTestResult result = tester.test(setting(OTHER_MODEL));

        assertThat(result.ok()).isTrue();
        assertThat(result.warning()).isNull();
        assertThat(generatePaths).isNotEmpty().allMatch(path -> path.contains("/models/" + OTHER_MODEL + ":"));
    }

    private void respond(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        String path = exchange.getRequestURI().getPath();
        String reply;
        int status = 200;
        if (path.contains("no-such-model")) {
            status = 404;
            reply = "{\"error\":{\"code\":404,\"message\":\"model not found\"}}";
        } else if (path.contains(":countTokens")) {
            reply = "{\"totalTokens\":300}";
        } else if (path.contains(":generateContent")) {
            generatePaths.add(path);
            reply = ANSWER;
        } else {
            reply = "{\"models\":[{\"name\":\"models/" + URL_MODEL + "\",\"inputTokenLimit\":1000000},"
                    + "{\"name\":\"models/" + OTHER_MODEL + "\",\"inputTokenLimit\":1000000}]}";
        }
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private Supplier<LlmConfig> setting(String modelName) throws IOException {
        String keys =
                "{\"version\":\"1.0\",\"credentials\":{\"gemini\":{\"type\":\"api_key\",\"api_key\":\"test-key\"}}}";
        LlmSettings settings = LlmSettings.builder()
                .llmModelType("gemini")
                .llmModelName(modelName)
                .llmUrl(baseUrl + "/v1beta/models/" + URL_MODEL + ":generateContent")
                .llmStreaming(false)
                .llmMaxTokens(128)
                .llmTemperature(0.0)
                .build();
        return () -> RegisteredCredentials.config(settings, keys);
    }
}
