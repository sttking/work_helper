package com.daquv.quviagent.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmConfigFactory;
import com.daquv.quviagent.llm.config.NodeLlmConfigFactory;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.config.LlmOverride;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: boundary — 등록한 공급자 자격의 {@code type} 이 {@code entra_id}·{@code aws_sigv4} 인 provider 는 고정
 * key 대신 요청마다 만든 인증(Entra ID Bearer 토큰·SigV4 서명)을 싣는다. Azure 의 키 접근 차단 정책과 Bedrock API key 의
 * 12시간 만료 때문에 고정 key 로는 운영할 수 없는 고객사가 붙는 길이다. 실제 HTTP 서버로 토큰 endpoint 와 LLM endpoint 를
 * 함께 받아 wire 그대로를 본다.
 *
 * Rule: LLM-I9, LLM-I19
 */
class RequestCredentialWireTest {

    private record Seen(String path, Headers headers) { }

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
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
    }

    @Test
    void entraId_토큰은_한_번_받아_호출마다_새로_만든_client_가_같이_쓰고_운영자_Authorization_보다_이긴다() throws Exception {
        LlmConfig config = config("gpt", baseUrl + "/openai/v1", """
                {"credentials":{"openai":{"type":"entra_id","tenant_id":"tenant-1","client_id":"client-1",
                  "client_secret":"secret-1","authority_host":"%s",
                  "headers":{"Authorization":"Bearer stale-api-key"}}}}""".formatted(baseUrl));
        LlmHttpTransport transport = new LlmHttpTransport();

        callIgnoringParse(config, transport);
        callIgnoringParse(config, transport);

        assertThat(to("/tenant-1/oauth2/v2.0/token")).hasSize(1);
        assertThat(to("/openai/v1/responses")).hasSizeGreaterThanOrEqualTo(2).allSatisfy(s ->
                assertThat(s.headers().get("Authorization")).containsExactly("Bearer entra-token"));
    }

    @Test
    void entraId_토큰을_못_받으면_LLM_endpoint_로_요청이_나가지_않는다() throws Exception {
        LlmConfig config = config("gpt", baseUrl + "/openai/v1", """
                {"credentials":{"openai":{"type":"entra_id","tenant_id":"bad-tenant","client_id":"client-1",
                  "client_secret":"secret-1","authority_host":"%s"}}}""".formatted(baseUrl));

        assertThatThrownBy(() -> new LlmClient(config, new LlmHttpTransport())
                .callLLM("test", request(), null, null).join())
                .hasRootCauseMessage("Entra ID 토큰 발급 실패 (HTTP 400): invalid_client AADSTS7000215: bad secret");
        assertThat(seen).noneMatch(s -> s.path().startsWith("/openai/"));
    }

    @Test
    void awsSigV4_는_claude_요청에_서명을_싣고_빈_x_api_key_를_보내지_않는다() throws Exception {
        LlmConfig config = config("claude", baseUrl + "/anthropic/v1/messages", """
                {"credentials":{"claude":{"type":"aws_sigv4","access_key_id":"AKIDEXAMPLE",
                  "secret_access_key":"secret","session_token":"sts-token","region":"us-east-1"}}}""");

        callIgnoringParse(config, new LlmHttpTransport());

        assertThat(to("/anthropic/v1/messages")).allSatisfy(s -> {
            assertThat(s.headers().getFirst("Authorization"))
                    .startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/")
                    .contains("/us-east-1/bedrock/aws4_request, SignedHeaders=host;x-amz-date;x-amz-security-token, ");
            assertThat(s.headers().getFirst("X-Amz-Date")).matches("\\d{8}T\\d{6}Z");
            assertThat(s.headers().getFirst("X-Amz-Security-Token")).isEqualTo("sts-token");
            assertThat(s.headers().containsKey("X-api-key")).isFalse();
        });
    }

    @Test
    void awsSigV4_는_vllm_Chat_Completions_요청에도_실린다() throws Exception {
        LlmConfig config = config("vllm", baseUrl + "/openai/v1", """
                {"credentials":{"vllm":{"type":"aws_sigv4","access_key_id":"AKIDEXAMPLE",
                  "secret_access_key":"secret","region":"us-west-2"}}}""");

        callIgnoringParse(config, new LlmHttpTransport());

        assertThat(to("/openai/v1/chat/completions")).allSatisfy(s -> assertThat(s.headers().getFirst("Authorization"))
                .contains("/us-west-2/bedrock/aws4_request, SignedHeaders=host;x-amz-date, "));
    }

    @Test
    void node_가_provider_를_바꾸면_앞_provider_의_토큰을_들고_가지_않는다() throws Exception {
        LlmConfig base = config("gpt", baseUrl + "/openai/v1", """
                {"credentials":{
                  "openai":{"type":"entra_id","tenant_id":"tenant-1","client_id":"client-1",
                    "client_secret":"secret-1","authority_host":"%s"}}}""".formatted(baseUrl));
        LlmOverride override = new LlmOverride();
        override.setModelType("vllm");
        override.setUrl(baseUrl + "/vllm/v1");

        callIgnoringParse(NodeLlmConfigFactory.mergeConfig(base, override), new LlmHttpTransport());

        assertThat(to("/vllm/v1/chat/completions")).allSatisfy(s ->
                assertThat(s.headers().containsKey("Authorization")).isFalse());
        assertThat(seen).noneMatch(s -> s.path().endsWith("/token"));
    }

    // 이 class 가 보는 것은 요청이다 — 응답 형식은 provider 별 test 소관이라 파싱 실패는 무시한다.
    private static void callIgnoringParse(LlmConfig config, LlmHttpTransport transport) {
        try {
            new LlmClient(config, transport).callLLM("test", request(), null, null).join();
        } catch (RuntimeException ignored) {
            // 요청은 이미 서버에 닿았다
        }
    }

    // 응답을 못 읽은 provider 는 재시도할 수 있어 같은 경로로 여러 번 갈 수 있다
    private List<Seen> to(String path) {
        List<Seen> matches = seen.stream().filter(s -> s.path().equals(path)).toList();
        assertThat(matches).as("%s 로 간 요청", path).isNotEmpty();
        return matches;
    }

    private static LlmRequest request() {
        return LlmRequest.builder().systemPrompt("system").messages(List.of(LlmMessage.user("hello"))).build();
    }

    private LlmConfig config(String modelType, String url, String keyJson) throws IOException {
        LlmConfig config = RegisteredCredentials.config(setting(modelType, url), keyJson);
        assertThat(config).as("등록한 자격의 요청 인증만으로 설정이 완성된다").isNotNull();
        return config;
    }

    private static LlmSettings setting(String modelType, String url) {
        return LlmSettings.builder()
                .llmModelType(modelType)
                .llmModelName("model-x")
                .llmUrl(url)
                .llmStreaming(false)
                .llmMaxTokens(128)
                .llmTemperature(0.0)
                .build();
    }

    private void respond(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        Headers headers = new Headers();
        headers.putAll(exchange.getRequestHeaders());
        seen.add(new Seen(path, headers));
        exchange.getRequestBody().readAllBytes();

        int status = 200;
        String reply;
        if (path.equals("/bad-tenant/oauth2/v2.0/token")) {
            status = 400;
            reply = "{\"error\":\"invalid_client\",\"error_description\":\"AADSTS7000215: bad secret\"}";
        } else if (path.endsWith("/oauth2/v2.0/token")) {
            reply = "{\"token_type\":\"Bearer\",\"expires_in\":3600,\"access_token\":\"entra-token\"}";
        } else {
            reply = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"},\"finish_reason\":\"stop\"}],"
                    + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
        }
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
