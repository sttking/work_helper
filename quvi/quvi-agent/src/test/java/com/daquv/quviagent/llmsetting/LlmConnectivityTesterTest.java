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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-17 (#1339) 연결 테스트는 통과했는데 첫 질의가 400 으로 죽었다.
 * 게이트웨이({@code modelType=gpt})가 {@code GET /v1/models} 에 200 + 빈 목록으로 답했고, 그 GET 은
 * 요청에 {@code model} 을 싣지 않으므로 모델명에 대해 아무 말도 하지 않는데도 성공으로 판정됐다.
 * 실제 질의는 {@code Malformed publisher model 'gemini-3.8-flash'} 로 실패했다.
 *
 * <p>여기서 잠그는 계약: <b>목록이 설정 모델명을 확인해 주지 못하면 연결 테스트는 실제 호출 1회로
 * 내려간다 — 목록 조회 성공만으로 끝내지 않는다.</b> 반대로 목록이 이름을 확인해 주면 판정은 목록으로
 * 끝나고, 뒤따르는 토큰 측정 1회는 일시 오류로 실패해도 판정을 뒤집지 않는다. 관찰 대상은 결과(ok/message)와
 * 게이트웨이가 실제로 받은 요청 수다.
 *
 * Rule: LLM-I18
 */
class LlmConnectivityTesterTest {

    private static final String MODEL = "gemini-3.8-flash";

    /** 이번 사고에서 게이트웨이가 첫 질의에 돌려준 원문. */
    private static final String MALFORMED_MODEL_ERROR =
            "{\"error\":{\"message\":\"Malformed publisher model '" + MODEL
                    + "', expected '<publisher>/<model>'\"}}";

    private HttpServer server;
    private ExecutorService serverPool;
    private String baseUrl;

    /** chat 왕복이 실제로 일어났는지 — ping 으로 내려갔는지를 결과 밖에서 한 번 더 고정한다. */
    private final AtomicInteger chatCalls = new AtomicInteger();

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
    void emptyModelListDoesNotPassTheTestOnItsOwn() throws IOException {
        // Given — 게이트웨이가 목록에는 200 + 0개로 답하고, 실제 질의는 모델명을 거부한다
        serveModels("{\"data\":[]}");
        serveChat(400, MALFORMED_MODEL_ERROR);

        // When
        ConnectivityTestResult result = tester.test(setting(MODEL));

        // Then — 목록 0개는 "확인됨" 이 아니다. provider 원문 에러가 그대로 화면까지 올라온다.
        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("Malformed publisher model");
        assertThat(chatCalls.get()).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void aTwoHundredThatIsNotAListAtAllDoesNotPassTheTestEither() throws IOException {
        // Given — 엣지/프록시가 로그인 페이지나 에러 페이지를 200 으로 돌려주는 배포. 파서는
        // 목록 형태가 아닌 본문을 예외 없이 빈 목록으로 돌려주므로, 여기서 끊기지 않으면
        // "목록 조회 성공" 으로 둔갑한다.
        serveModels(200, "<html><body>Sign in to continue</body></html>");
        serveChat(400, MALFORMED_MODEL_ERROR);

        // When
        ConnectivityTestResult result = tester.test(setting(MODEL));

        // Then
        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("Malformed publisher model");
        assertThat(chatCalls.get()).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void aBlockedModelEndpointStillFallsBackToTheRealCall() throws IOException {
        // Given — 게이트웨이가 /models 만 막고 chat 은 열어 둔 배포. 목록 조회가 예외로 끝나는
        // 이 경로는 종전부터 있던 fallback 이다 — 이름 검사를 얹으면서 깨지지 않았는지 잠근다.
        serveModels(503, "{\"error\":\"models endpoint disabled\"}");
        serveChat(200, "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\","
                + "\"content\":[{\"type\":\"output_text\",\"text\":\"pong\"}]}]}");

        // When
        ConnectivityTestResult result = tester.test(setting(MODEL));

        // Then — 목록을 못 읽은 것만으로 실패로 단정하지 않는다. 판정은 실제 호출이 한다.
        assertThat(result.ok()).isTrue();
        // 성공 줄은 확인한 것이 앞서고, 목록을 못 읽은 사실은 HTTP 원문 없이 뒤에 짧게 선다
        assertThat(result.message()).startsWith("실제 호출 1회 성공")
                .contains("모델 목록은 이 주소에서 받지 못함")
                .doesNotContain("HTTP");
        assertThat(chatCalls.get()).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void whenTheListAndTheRealCallFailWithTheSameTextTheTextIsShownOnce() throws IOException {
        // Given — 목록과 실제 호출이 같은 원문으로 막힌다(예: 게이트웨이가 어느 경로든 같은 오류를 돌려준다)
        String blocked = "{\"error\":\"gateway unavailable\"}";
        serveModels(503, blocked);
        serveChat(503, blocked);

        // When
        ConnectivityTestResult result = tester.test(setting(MODEL));

        // Then — 같은 원문이 두 번 서지 않고, 두 호출이 다 막혔음을 말한다
        assertThat(result.ok()).isFalse();
        assertThat(result.message().split("gateway unavailable", -1)).hasSize(2);
        assertThat(chatCalls.get()).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void aListThatDoesNotMentionTheConfiguredModelIsNotAFailureOnItsOwn() throws IOException {
        // Given — 목록에 이름이 없어도 틀린 설정이라 할 근거는 없다(벤더 접두어 관례가 제각각).
        // 실제로 붙으면 성공이어야 한다.
        serveModels("{\"data\":[{\"id\":\"some-other-model\"}]}");
        serveChat(200, "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\","
                + "\"content\":[{\"type\":\"output_text\",\"text\":\"pong\"}]}]}");

        // When
        ConnectivityTestResult result = tester.test(setting(MODEL));

        // Then
        assertThat(result.ok()).isTrue();
        assertThat(chatCalls.get()).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void aListThatContainsTheConfiguredModelDecidesWithoutTheTokenSample() throws IOException {
        // Given — 이름이 목록에 그대로 있으면 endpoint·인증·모델명이 한 번에 확인된 것이다.
        // chat 은 500 으로 두어 토큰 측정이 일시 오류로 실패해도 판정이 뒤집히지 않는지 본다.
        serveModels("{\"data\":[{\"id\":\"" + MODEL + "\"}]}");
        serveChat(500, "{\"error\":\"sample failed\"}");

        // When
        ConnectivityTestResult result = tester.test(setting(MODEL));

        // Then — chat 1회는 측정이지 판정이 아니다
        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains(MODEL).contains("토큰 비율 측정 실패");
        assertThat(chatCalls.get()).isEqualTo(1);
    }

    // ===== helpers =====

    private void serveModels(String body) {
        serveModels(200, body);
    }

    private void serveModels(int status, String body) {
        server.createContext("/v1/models", exchange -> respond(exchange, status, body));
    }

    private void serveChat(int status, String body) {
        server.createContext("/v1/responses", exchange -> {
            // 성공한 테스트 뒤의 이미지 입력 확인(그림을 실은 요청)은 판정과 무관해 세지 않는다
            if (!new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).contains(";base64,")) {
                chatCalls.incrementAndGet();
            }
            respond(exchange, status, body);
        });
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /**
     * 실제 조립 경로를 그대로 타는 설정 — {@code LlmConfigFactory} 가 인증을 파일에서 읽으므로
     * 키 파일도 같이 만든다(없으면 설정 불완전으로 조기 반환되어 probe 자체가 일어나지 않는다).
     */
    private Supplier<LlmConfig> setting(String modelName) throws IOException {
        String keys =
                "{\"version\":\"1.0\",\"credentials\":{\"openai\":{\"type\":\"api_key\",\"api_key\":\"sk-test\"}}}";
        LlmSettings settings = LlmSettings.builder()
                .llmModelType("gpt")
                .llmModelName(modelName)
                .llmUrl(baseUrl + "/v1")
                .llmStreaming(false)
                .llmMaxTokens(128)
                .llmTemperature(0.0)
                .build();
        return () -> RegisteredCredentials.config(settings, keys);
    }
}
