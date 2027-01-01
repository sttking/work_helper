package com.daquv.quviagent.llmsetting;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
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
 * Purpose: incident — 2026-10-29 (#2551) 연결 테스트가 provider 실패 문구 속 {@code key=} 값을 화면에서는 가리고
 * INFO 로그에는 그대로 남겼다. 운영자가 llm_url 에 키를 쿼리로 실은 게이트웨이면 "Test LLM" 이 실패할 때마다 키가 로그에 남는다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class LlmConnectivityFailureLogRedactsKeyTest {

    private static final String SECRET = "gw-secret-4f9a";

    /** 요청 URL 을 문구에 되돌려 주는 게이트웨이 — 운영자가 llm_url 에 실은 키가 같이 온다. */
    private static final String ECHOED_URL_ERROR =
            "{\"error\":{\"message\":\"upstream rejected https://gw.example/v1?api_key=" + SECRET + "&x=1\"}}";

    private HttpServer server;
    private ExecutorService serverPool;
    private String baseUrl;
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @TempDir
    Path tempDir;

    private LlmConnectivityTester tester;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverPool = Executors.newFixedThreadPool(2);
        server.setExecutor(serverPool);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/v1/models", exchange -> respond(exchange, 401, ECHOED_URL_ERROR));
        server.createContext("/v1/responses", exchange -> respond(exchange, 401, ECHOED_URL_ERROR));

        tester = new LlmConnectivityTester(new LlmHttpTransport());
        ReflectionTestUtils.setField(tester, "testTimeoutMs", 10_000L);

        logger = (Logger) LoggerFactory.getLogger(LlmConnectivityTester.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        server.stop(0);
        serverPool.shutdownNow();
    }

    @Test
    @Timeout(30)
    void aFailedTestKeepsTheKeyOutOfTheLogAsWellAsTheScreen() throws IOException {
        ConnectivityTestResult result = tester.test(setting());

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("api_key=***").doesNotContain(SECRET);
        // 목록 실패와 실제 호출 실패 두 줄 모두 provider 문구를 싣는다 — 가린 채로
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                .filteredOn(line -> line.contains("api_key=***"))
                .hasSizeGreaterThanOrEqualTo(2);
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(line -> line.contains(SECRET));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getRequestBody().readAllBytes();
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
                .llmModelName("gpt-test")
                .llmUrl(baseUrl + "/v1")
                .llmStreaming(false)
                .llmMaxTokens(128)
                .llmTemperature(0.0)
                .build();
        return () -> RegisteredCredentials.config(settings, keys);
    }
}
