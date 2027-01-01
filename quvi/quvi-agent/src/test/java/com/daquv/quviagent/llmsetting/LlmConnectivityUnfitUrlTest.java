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
 * Purpose: incident — 2026-12-08 코드 리뷰(#9636): LLM 공급자를 claude 로 바꾸고 Endpoint URL 은 앞 공급자(vllm)의 꼴 그대로 둔 채
 * 연결 시험을 하면, 목록과 실제 호출이 같은 404 로 끝나 provider 문장만 두 번 서고 무엇을 고칠지는 말하지 않았다.
 *
 * <p>잠그는 주장: 목록이 답하지 못해 주소를 확인하지 못한 채 실제 호출이 404 면 결과는 주소가 그 공급자의 꼴이 아니라고 그 꼴과 함께 말하고, provider
 * 문장은 한 번만 싣는다. gpt 라도 주소가 다른 공급자의 꼴이면 vllm 을 권하지 않고 주소 꼴을 말한다 — 권하는
 * 대로 vllm 으로 바꿔도 같은 주소라 또 실패한다. 목록이 같은 주소에서 답했으면 404 를 주소 탓으로 말하지 않는다.
 */
class LlmConnectivityUnfitUrlTest {

    private static final String NOT_FOUND = "{\"detail\":\"route-not-found\"}";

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
        server.createContext("/", exchange -> respond(exchange, 404, NOT_FOUND));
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
    void 앞_공급자의_주소가_남아_404_면_이_공급자의_주소_꼴을_말한다() throws IOException {
        ConnectivityTestResult result = tester.test(setting());

        assertThat(result.ok()).isFalse();
        assertThat(result.message())
                .contains("claude 의 주소 꼴이 아닙니다")
                .contains("…/v1/messages")
                .contains("모델 이름");
        assertThat(result.message().split("route-not-found", -1)).hasSize(2);
    }

    @Test
    @Timeout(30)
    void 목록이_주소를_확인했으면_실제_호출의_404_를_주소_탓으로_말하지_않는다() throws IOException {
        server.createContext("/v1/models", exchange -> respond(exchange, 200, "{\"data\":[{\"id\":\"other-model\"}]}"));

        ConnectivityTestResult result = tester.test(setting("vllm", "/v1"));

        assertThat(result.ok()).isFalse();
        assertThat(result.message())
                .contains("모델 목록 1개에 claude-test 없음")
                .doesNotContain("주소 꼴이 아닙니다")
                .contains("route-not-found");
    }

    @Test
    @Timeout(30)
    void gpt_에_다른_공급자_꼴의_주소가_남아_404_면_vllm_을_권하지_않고_주소_꼴을_말한다() throws IOException {
        ConnectivityTestResult result = tester.test(setting("gpt", "/v1beta/models/gemini-test:generateContent"));

        assertThat(result.ok()).isFalse();
        assertThat(result.message())
                .contains("gpt 의 주소 꼴이 아닙니다")
                .doesNotContain("vllm 으로 두세요");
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
        return setting("claude", "/v1");
    }

    private Supplier<LlmConfig> setting(String modelType, String path) throws IOException {
        String keys =
                "{\"version\":\"1.0\",\"credentials\":{\"claude\":{\"type\":\"api_key\",\"api_key\":\"sk-ant-test\"},"
                        + "\"openai\":{\"type\":\"api_key\",\"api_key\":\"sk-test\"}}}";
        LlmSettings settings = LlmSettings.builder()
                .llmModelType(modelType)
                .llmModelName("claude-test")
                .llmUrl(baseUrl + path)
                .llmStreaming(false)
                .llmMaxTokens(128)
                .build();
        return () -> RegisteredCredentials.config(settings, keys);
    }
}
