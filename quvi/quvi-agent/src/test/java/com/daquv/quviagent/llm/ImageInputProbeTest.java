package com.daquv.quviagent.llm;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import com.daquv.quviagent.llm.config.LlmConfigFactory;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 모델이 이미지를 받는지는 provider 종류가 아니라 그 모델에 그림 1장을 실제로 보내 본 답으로 정한다.
 * 같은 vLLM 이라도 그림을 받는 모델이면 받는다고, 그림을 실은 요청을 거부하는 모델이면 받지 않는다고 판정하고, 그림과
 * 무관한 실패(5xx, Entra ID 토큰 발급 거부)로는 받지 않는다고 단정하지 않는다. 실제 HTTP 서버로 요청을 받아 wire 그대로를
 * 본다.
 *
 * Rule: LLM-I11
 */
class ImageInputProbeTest {

    private static final String OK = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"OK\"},"
            + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";

    private final List<String> imageRequests = new CopyOnWriteArrayList<>();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private String baseUrl;
    private volatile int imageStatus;
    private volatile String imageReply;
    private volatile int tokenStatus = 200;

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
    }

    @Test
    @Timeout(30)
    void vllm_에_올린_vision_모델은_그림을_받는다() throws Exception {
        imageStatus = 200;
        imageReply = OK;

        assertThat(client().supportsImageInput()).isTrue();

        assertThat(imageRequests).hasSize(1);
        JsonNode image = objectMapper.readTree(imageRequests.get(0))
                .path("messages").get(0).path("content").get(1);
        assertThat(image.path("type").asText()).isEqualTo("image_url");
        assertThat(image.path("image_url").path("url").asText()).startsWith("data:image/png;base64,");
    }

    @Test
    @Timeout(30)
    void 그림을_실은_요청을_거부하는_모델은_받지_않고_다시_묻지_않는다() throws Exception {
        imageStatus = 400;
        imageReply = "{\"object\":\"error\",\"message\":\"qwen3 is not a multimodal model\",\"code\":400}";

        LlmClient client = client();

        assertThat(client.supportsImageInput()).isFalse();
        assertThat(client.supportsImageInput()).isFalse();
        assertThat(imageRequests).hasSize(1);
    }

    @Test
    @Timeout(30)
    void 게이트웨이가_413_으로_거부해도_그림을_받지_않는_것으로_기록하고_다시_묻지_않는다() throws Exception {
        imageStatus = 413;
        imageReply = "<html><body>413 Request Entity Too Large</body></html>";

        LlmClient client = client();

        assertThat(client.supportsImageInput()).isFalse();
        assertThat(client.supportsImageInput()).isFalse();
        assertThat(imageRequests).hasSize(1);
    }

    @Test
    @Timeout(30)
    void 컨텍스트_초과로_읽히는_400_도_그림을_받지_않는_것으로_기록한다() throws Exception {
        imageStatus = 400;
        imageReply = "{\"object\":\"error\",\"message\":\"This model's maximum context length is 4096 tokens\","
                + "\"code\":400}";

        LlmClient client = client();

        assertThat(client.supportsImageInput()).isFalse();
        assertThat(client.supportsImageInput()).isFalse();
        assertThat(imageRequests).hasSize(1);
    }

    @Test
    @Timeout(30)
    void 그림과_무관한_실패로는_받지_않는다고_단정하지_않고_다음에_다시_묻는다() throws Exception {
        imageStatus = 503;
        imageReply = "{\"error\":\"overloaded\"}";

        LlmClient client = client();
        assertThat(client.supportsImageInput()).isTrue();
        int asked = imageRequests.size();

        imageStatus = 400;
        imageReply = "{\"object\":\"error\",\"message\":\"not a multimodal model\",\"code\":400}";

        assertThat(client.supportsImageInput()).isFalse();
        assertThat(imageRequests.size()).isGreaterThan(asked);
    }

    @Test
    @Timeout(30)
    void entraId_토큰_발급이_400_으로_거부돼도_받지_않는다고_단정하지_않고_다음에_다시_묻는다() throws Exception {
        tokenStatus = 400;
        imageStatus = 400;
        imageReply = "{\"object\":\"error\",\"message\":\"not a multimodal model\",\"code\":400}";

        LlmClient client = client("""
                {"credentials":{"vllm":{"type":"entra_id","tenant_id":"tenant-1","client_id":"client-1",
                  "client_secret":"secret-1","authority_host":"%s"}}}""".formatted(baseUrl));
        assertThat(client.supportsImageInput()).isTrue();
        assertThat(imageRequests).isEmpty();

        tokenStatus = 200;

        assertThat(client.supportsImageInput()).isFalse();
        assertThat(imageRequests).hasSize(1);
    }

    private LlmClient client() throws IOException {
        return client("{\"credentials\":{\"vllm\":{\"type\":\"none\"}}}");
    }

    private LlmClient client(String keyJson) throws IOException {
        LlmSettings setting = LlmSettings.builder()
                .llmModelType("vllm")
                .llmModelName("served-model")
                .llmUrl(baseUrl)
                .llmStreaming(false)
                .llmMaxTokens(128)
                .llmTemperature(0.0)
                .build();
        return new LlmClient(RegisteredCredentials.config(setting, keyJson), new LlmHttpTransport());
    }

    private void respond(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        int status = 200;
        String reply = OK;
        if (exchange.getRequestURI().getPath().endsWith("/oauth2/v2.0/token")) {
            status = tokenStatus;
            reply = status == 200
                    ? "{\"token_type\":\"Bearer\",\"expires_in\":3600,\"access_token\":\"entra-token\"}"
                    : "{\"error\":\"invalid_client\",\"error_description\":\"AADSTS7000215: bad secret\"}";
        } else if (body.contains("\"image_url\"")) {
            imageRequests.add(body);
            status = imageStatus;
            reply = imageReply;
        }
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
