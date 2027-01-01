package com.daquv.quviagent.llm;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import com.daquv.quviagent.llm.common.DecodingProcessorSupport;
import com.daquv.quviagent.llm.common.DecodingProcessorSupport.Verdict;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmConfigFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — the decoding processor (quvllm-plugin) answers with its marker only to a text completion whose
 * {@code vllm_xargs.quvi_value_penalty} is the JSON string {@code {"probe": true}}. So the probe goes to the
 * {@code /v1/completions} sibling of the chat endpoint, whatever form the operator wrote the URL in, with a raw
 * prompt, a few tokens and that extra argument as a string (vLLM refuses nested objects there), and with the provider
 * entry's key, headers and body adjustment like every other vllm call — an entry that drops {@code vllm_xargs} drops it
 * from the probe too, so the probe cannot report a processor the real calls never reach. It carries no cache key.
 *
 * Rule: DR-I9
 */
class DecodingProcessorProbeWireTest {

    private record Received(String method, String path, Headers headers, String body) {}

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<LlmConfig> used = new ArrayList<>();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private String baseUrl;

    @TempDir
    Path tempDir;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        used.forEach(DecodingProcessorSupport::forget);
    }

    @Test
    @Timeout(30)
    void theProbeIsATextCompletionCarryingTheProbeArgumentAndTheEntrysHeaders() throws Exception {
        LlmClient client = client(baseUrl, """
                {"credentials":{"vllm":{"type":"api_key","api_key":"sk-probe",
                  "headers":{"X-Tenant-Id":"tenant-1","x-session-id":"{cache_key}"},
                  "body":{"chat_template_kwargs":null}}}}""");

        assertThat(client.probeDecodingProcessor()).isEqualTo(Verdict.RUNS);

        assertThat(received).hasSize(1);
        Received probe = received.get(0);
        assertThat(probe.method()).isEqualTo("POST");
        assertThat(probe.path()).isEqualTo("/v1/completions");
        assertThat(probe.headers().getFirst("Authorization")).isEqualTo("Bearer sk-probe");
        assertThat(probe.headers().getFirst("X-Tenant-Id")).isEqualTo("tenant-1");
        assertThat(probe.headers().getFirst("Content-Type")).startsWith("application/json");
        assertThat(probe.headers().containsKey("x-session-id")).as("a probe carries no cache key").isFalse();

        JsonNode body = objectMapper.readTree(probe.body());
        assertThat(body.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("model", "prompt", "max_tokens", "temperature", "vllm_xargs");
        assertThat(body.path("model").asText()).isEqualTo("Qwen/Qwen3.8-27B");
        assertThat(body.path("prompt").asText()).isEqualTo("ping");
        assertThat(body.path("max_tokens").asInt()).isEqualTo(48);
        assertThat(body.path("temperature").asDouble()).isEqualTo(0.0);
        JsonNode xargs = body.path("vllm_xargs");
        assertThat(xargs.fieldNames()).toIterable().containsExactly("quvi_value_penalty");
        assertThat(xargs.path("quvi_value_penalty").isTextual()).as("vLLM refuses nested objects").isTrue();
        assertThat(objectMapper.readTree(xargs.path("quvi_value_penalty").asText()))
                .isEqualTo(objectMapper.readTree("{\"probe\":true}"));
    }

    @Test
    @Timeout(30)
    void theEndpointIsTheCompletionsSiblingWhateverFormTheUrlIsWrittenIn() throws Exception {
        for (String url : List.of(baseUrl, baseUrl + "/v1", baseUrl + "/v1/", baseUrl + "/v1/chat/completions")) {
            client(url, "{\"credentials\":{\"vllm\":{\"type\":\"none\"}}}").probeDecodingProcessor();
        }
        client(baseUrl + "/gateway/v1", "{\"credentials\":{\"vllm\":{\"type\":\"none\"}}}").probeDecodingProcessor();

        assertThat(received).extracting(Received::path).containsExactly(
                "/v1/completions", "/v1/completions", "/v1/completions", "/v1/completions",
                "/gateway/v1/completions");
    }

    @Test
    @Timeout(30)
    void anEntryThatDropsTheExtraArgumentDropsItFromTheProbeToo() throws Exception {
        LlmClient client = client(baseUrl, """
                {"credentials":{"vllm":{"type":"none","body":{"vllm_xargs":null}}}}""");

        client.probeDecodingProcessor();

        assertThat(objectMapper.readTree(received.get(0).body()).has("vllm_xargs")).isFalse();
    }

    private LlmClient client(String url, String keyJson) throws IOException {
        LlmConfig config = RegisteredCredentials.config(LlmSettings.builder()
                .llmModelType("vllm")
                .llmModelName("Qwen/Qwen3.8-27B")
                .llmUrl(url)
                .llmStreaming(false)
                .build(), keyJson);
        used.add(config);
        return new LlmClient(config, new LlmHttpTransport());
    }

    private void respond(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders(), body));
        // processor 처럼 — 확인 인자가 실렸을 때만 표식으로 답한다
        boolean probe = body.contains("quvi_value_penalty");
        String reply = objectMapper.writeValueAsString(Map.of("choices",
                List.of(Map.of("index", 0, "text", probe ? "quvllm/1" : "pong", "finish_reason", "length"))));
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
