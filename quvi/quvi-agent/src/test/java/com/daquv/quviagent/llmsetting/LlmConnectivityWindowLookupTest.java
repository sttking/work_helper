package com.daquv.quviagent.llmsetting;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.ProviderWindowCache;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: invariant — a provider that refuses the model list but answers the call still has the window looked up by the
 * connection test, and what came of it, a failure included, is what Settings reads.
 *
 * Rule: LLM-I29
 */
@Timeout(60)
class LlmConnectivityWindowLookupTest {

    private static final String MODEL = "gw-model";

    private HttpServer server;
    private LlmConfig config;
    private LlmConnectivityTester tester;
    private volatile String singleBody;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            String path = ex.getRequestURI().getPath();
            String body = path.endsWith(":generateContent")
                    ? "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"OK\"}]},"
                            + "\"finishReason\":\"STOP\"}]}"
                    : path.endsWith("/models/" + MODEL) ? singleBody : null;
            byte[] bytes = (body == null ? "{\"error\":\"blocked\"}" : body).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(body == null ? 403 : 200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();
        config = LlmConfig.builder().url("http://127.0.0.1:" + server.getAddress().getPort()).modelName(MODEL)
                .modelType("gemini").temperature(0.1).maxTokens(null).apiKey("k").build();
        tester = new LlmConnectivityTester(new LlmHttpTransport());
        ReflectionTestUtils.setField(tester, "testTimeoutMs", 10_000L);
    }

    @AfterEach
    void stop() {
        server.stop(0);
        ProviderWindowCache.shared().invalidate(config);
    }

    @Test
    void aWindowThatCouldNotBeReadIsRecordedAndSaidThoughTheTestPasses() {
        ConnectivityTestResult result = tester.test(() -> config);

        assertThat(result.ok()).as(result.message()).isTrue();
        assertThat(result.message()).contains("context window 자동 조회 실패");
        assertThat(ProviderWindowCache.shared().lookup(config)).get()
                .matches(ProviderWindowCache.Lookup::failed, "failed");
    }

    @Test
    void theModelIsAskedForOnItsOwnAndItsWindowReplacesAFailureJustRecorded() {
        ProviderWindowCache.shared().prime(config, Optional.empty());
        singleBody = "{\"name\":\"models/" + MODEL + "\",\"inputTokenLimit\":131072}";

        ConnectivityTestResult result = tester.test(() -> config);

        assertThat(result.ok()).as(result.message()).isTrue();
        assertThat(result.message()).doesNotContain("context window 자동 조회 실패");
        assertThat(ProviderWindowCache.shared().lookup(config)).get()
                .extracting(ProviderWindowCache.Lookup::window).isEqualTo(131072);
    }
}
