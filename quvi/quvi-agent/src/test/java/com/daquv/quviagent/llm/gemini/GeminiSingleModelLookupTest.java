package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.ModelOutputLimits;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: boundary — a gateway that lists no entry for a model may still answer for that one model; the window comes
 * from there, and when neither answers the lookup is empty (the settings screen then says so).
 *
 * Rule: LLM-I29
 */
class GeminiSingleModelLookupTest {

    private HttpServer server;
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private volatile String singleBody = "";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            paths.add(ex.getRequestURI().getPath());
            boolean list = ex.getRequestURI().getPath().endsWith("/models");
            String body = list ? "{\"models\":[{\"name\":\"models/other\",\"inputTokenLimit\":8},"
                    + "{\"name\":\"models/another\",\"inputTokenLimit\":16}]}" : singleBody;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(list || !body.isEmpty() ? 200 : 404, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                ex.getResponseBody().write(bytes);
            }
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static LlmConfig configOf(GeminiClient client) {
        return (LlmConfig) org.springframework.test.util.ReflectionTestUtils.getField(client, "llmConfig");
    }

    private GeminiClient client(String model) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/models/" + model
                + ":generateContent";
        return new GeminiClient(LlmConfig.builder().url(url).modelName(model).modelType("gemini").temperature(0.1)
                .maxTokens(null).apiKey("k").build(), new LlmHttpTransport());
    }

    @Test
    void aModelMissingFromTheListIsAskedForOnItsOwn() {
        singleBody = "{\"name\":\"models/gw-model\",\"inputTokenLimit\":131072,\"outputTokenLimit\":8192}";
        GeminiClient client = client("gw-model");

        assertThat(client.fetchContextWindow()).isEqualTo(Optional.of(131072));
        assertThat(paths).contains("/v1beta/models", "/v1beta/models/gw-model");
        assertThat(ModelOutputLimits.lookup(configOf(client))).contains(8192);
    }

    @Test
    void whenNeitherTheListNorTheSingleLookupKnowsTheModelTheWindowIsEmpty() {
        singleBody = "";

        assertThat(client("unknown-model").fetchContextWindow()).isEmpty();
    }
}
