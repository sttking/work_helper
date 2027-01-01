package com.daquv.quviagent.llm;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import com.daquv.quviagent.llm.config.LlmConfigFactory;
import com.daquv.quviagent.llm.config.NodeLlmConfigFactory;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.vllm.VllmClient;
import com.daquv.quviagent.llm.config.LlmOverride;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 공급자 자격 항목에 적은 {@code headers} 는 그 provider 의 모든 요청에
 * 실리고, {@code body} 는 Chat Completions 요청에서 필드를 빼거나 바꾼다. 사내 gateway 가 quvi-data 가 싣는 필드를
 * 모른다며 요청 전체를 거부하거나, 자기 인증 header 를 요구할 때 코드 수정 없이 붙게 하는 길이다.
 * 실제 HTTP 서버로 요청을 받아 wire 그대로를 본다.
 *
 * 값을 {@code {cache_key}} 로 적은 header 는 요청마다 그 요청의 cache 라우팅 키를 싣고, 키가 없는 요청에는 실리지 않는다.
 * gpt 는 같은 키를 {@code prompt_cache_key} 로 싣는다.
 *
 * Rule: LLM-I1, LLM-I7, LLM-I9, LLM-I10, LLM-I21
 */
class OperatorRequestAdjustmentTest {

    private record Seen(String path, Headers headers, String body) { }

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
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
    }

    @Test
    void vllm_body_조정은_gateway_가_거부하는_필드를_빼고_header_를_싣는다() throws Exception {
        // thinking budget 기본값(0)은 chat_template_kwargs 를 싣는다 — 그 칸을 거부하는 gateway 가 실제로 있었다
        LlmConfig config = config("vllm", baseUrl, """
                {"credentials":{"vllm":{"type":"none",
                  "headers":{"X-Gateway-Key":"gw-1"},
                  "body":{"chat_template_kwargs":null,"top_k":20,"chat_template":"{{ messages }}"}}}}""");

        new LlmClient(config, new LlmHttpTransport()).callLLM("test", request(), null, null).join();
        new VllmClient(config, new LlmHttpTransport()).countInputTokens(request());

        Seen chat = only("/v1/chat/completions");
        assertThat(chat.headers().getFirst("X-Gateway-Key")).isEqualTo("gw-1");
        JsonNode chatBody = objectMapper.readTree(chat.body());
        assertThat(chatBody.has("chat_template_kwargs")).isFalse();
        assertThat(chatBody.path("top_k").asInt()).isEqualTo(20);

        Seen tokenize = only("/tokenize");
        assertThat(tokenize.headers().getFirst("X-Gateway-Key")).isEqualTo("gw-1");
        JsonNode tokenizeBody = objectMapper.readTree(tokenize.body());
        assertThat(tokenizeBody.has("chat_template_kwargs")).isFalse();
        // 조정이 더한 칸도 /tokenize 에 실려야 template 이 본 호출과 같은 입력을 센다
        assertThat(tokenizeBody.path("chat_template").asText()).isEqualTo("{{ messages }}");
        assertThat(chatBody.path("chat_template").asText()).isEqualTo("{{ messages }}");
    }

    @Test
    void openrouter_body_조정도_요청에_얹힌다() throws Exception {
        LlmConfig config = config("openrouter", baseUrl + "/api/v1", """
                {"credentials":{"openrouter":{"api_key":"or-1",
                  "body":{"temperature":null,"top_k":20}}}}""");

        callIgnoringParse(config);

        assertThat(to("/api/v1/chat/completions")).allSatisfy(s -> {
            JsonNode body = objectMapper.readTree(s.body());
            assertThat(body.has("temperature")).isFalse();
            assertThat(body.path("top_k").asInt()).isEqualTo(20);
        });
    }

    @Test
    void 운영자_header_는_대소문자가_달라도_같은_이름의_인증_header_를_대신한다() throws Exception {
        LlmConfig config = config("vllm", baseUrl, """
                {"credentials":{"vllm":{"type":"api_key","api_key":"k-1",
                  "headers":{"authorization":"Gateway gw-1"}}}}""");

        new LlmClient(config, new LlmHttpTransport()).callLLM("test", request(), null, null).join();

        assertThat(only("/v1/chat/completions").headers().get("Authorization")).containsExactly("Gateway gw-1");
    }

    @Test
    void claude_gpt_gemini_도_운영자_header_를_싣는다() throws Exception {
        String keys = """
                {"credentials":{
                  "claude":{"api_key":"c-1","headers":{"X-Gateway-Key":"gw-claude"}},
                  "openai":{"api_key":"o-1","headers":{"X-Gateway-Key":"gw-gpt"}},
                  "gemini":{"api_key":"g-1","headers":{"X-Gateway-Key":"gw-gemini"}}}}""";

        callIgnoringParse(config("claude", baseUrl + "/v1/messages", keys));
        callIgnoringParse(config("gpt", baseUrl + "/v1", keys));
        callIgnoringParse(config("gemini", baseUrl + "/v1beta/models/gemini-x:generateContent", keys));

        assertThat(to("/v1/messages")).allSatisfy(s ->
                assertThat(s.headers().getFirst("X-Gateway-Key")).isEqualTo("gw-claude"));
        assertThat(to("/v1/responses")).allSatisfy(s ->
                assertThat(s.headers().getFirst("X-Gateway-Key")).isEqualTo("gw-gpt"));
        assertThat(to("/v1beta/models/model-x:generateContent")).allSatisfy(s ->
                assertThat(s.headers().getFirst("X-Gateway-Key")).isEqualTo("gw-gemini"));
    }

    @Test
    void claude_gpt_gemini_stream_요청도_운영자_Accept_가_client_의_Accept_를_대신한다() throws Exception {
        String keys = """
                {"credentials":{
                  "claude":{"api_key":"c-1","headers":{"accept":"application/x-gateway"}},
                  "openai":{"api_key":"o-1","headers":{"accept":"application/x-gateway"}},
                  "gemini":{"api_key":"g-1","headers":{"accept":"application/x-gateway"}}}}""";

        streamIgnoringParse(config("claude", baseUrl + "/v1/messages", keys));
        streamIgnoringParse(config("gpt", baseUrl + "/v1", keys));
        streamIgnoringParse(config("gemini", baseUrl + "/v1beta/models/gemini-x:generateContent", keys));

        assertThat(to("/v1/messages")).allSatisfy(s ->
                assertThat(s.headers().get("Accept")).containsExactly("application/x-gateway"));
        assertThat(to("/v1/responses")).allSatisfy(s ->
                assertThat(s.headers().get("Accept")).containsExactly("application/x-gateway"));
        assertThat(to("/v1beta/models/model-x:streamGenerateContent")).allSatisfy(s ->
                assertThat(s.headers().get("Accept")).containsExactly("application/x-gateway"));
    }

    @Test
    void node_가_provider_를_바꾸면_앞_provider_의_header_를_들고_가지_않는다() throws Exception {
        LlmConfig base = config("vllm", baseUrl, """
                {"credentials":{"vllm":{"type":"none","headers":{"X-Gateway-Key":"gw-vllm"}}}}""");
        LlmOverride override = new LlmOverride();
        override.setModelType("claude");
        override.setUrl(baseUrl + "/v1/messages");

        callIgnoringParse(NodeLlmConfigFactory.mergeConfig(base, override));

        assertThat(to("/v1/messages")).allSatisfy(s ->
                assertThat(s.headers().containsKey("X-Gateway-Key")).isFalse());
    }

    @Test
    void cache_key_자리표시자_header_는_요청의_키를_싣고_키가_없으면_빠진다() throws Exception {
        LlmConfig config = config("vllm", baseUrl, """
                {"credentials":{"vllm":{"type":"none",
                  "headers":{"x-session-id":"{cache_key}","X-Gateway-Key":"gw-1"}}}}""");
        LlmRequest keyed = request();
        keyed.setCacheKey("quvi-abc");

        new LlmClient(config, new LlmHttpTransport()).callLLM("test", keyed, null, null).join();
        new LlmClient(config, new LlmHttpTransport()).callLLM("test", request(), null, null).join();

        List<Seen> chats = to("/v1/chat/completions");
        assertThat(chats).hasSize(2);
        assertThat(chats.get(0).headers().getFirst("x-session-id")).isEqualTo("quvi-abc");
        assertThat(chats.get(1).headers().containsKey("x-session-id")).isFalse();
        assertThat(chats).allSatisfy(s -> assertThat(s.headers().getFirst("X-Gateway-Key")).isEqualTo("gw-1"));
    }

    @Test
    void gpt_는_키를_prompt_cache_key_로_싣고_claude_gemini_는_header_로_싣는다() throws Exception {
        String keys = """
                {"credentials":{
                  "claude":{"api_key":"c-1","headers":{"x-session-id":"{cache_key}"}},
                  "openai":{"api_key":"o-1"},
                  "gemini":{"api_key":"g-1","headers":{"x-session-id":"{cache_key}"}}}}""";
        LlmRequest keyed = request();
        keyed.setCacheKey("quvi-abc");

        callIgnoringParse(config("claude", baseUrl + "/v1/messages", keys), keyed);
        callIgnoringParse(config("gpt", baseUrl + "/v1", keys), keyed);
        callIgnoringParse(config("gpt", baseUrl + "/v1", keys), request());
        callIgnoringParse(config("gemini", baseUrl + "/v1beta/models/gemini-x:generateContent", keys), keyed);

        assertThat(to("/v1/messages")).allSatisfy(s ->
                assertThat(s.headers().getFirst("x-session-id")).isEqualTo("quvi-abc"));
        assertThat(to("/v1beta/models/model-x:generateContent")).allSatisfy(s ->
                assertThat(s.headers().getFirst("x-session-id")).isEqualTo("quvi-abc"));
        assertThat(to("/v1/responses")).extracting(s -> objectMapper.readTree(s.body()).path("prompt_cache_key").asText(null))
                .contains("quvi-abc", (String) null);
    }

    // 이 class 가 보는 것은 요청이다 — 응답 형식은 provider 별 test 소관이라 파싱 실패는 무시한다.
    private void callIgnoringParse(LlmConfig config) {
        callIgnoringParse(config, request());
    }

    private void callIgnoringParse(LlmConfig config, LlmRequest request) {
        try {
            new LlmClient(config, new LlmHttpTransport()).callLLM("test", request, null, null).join();
        } catch (RuntimeException ignored) {
            // 요청은 이미 서버에 닿았다
        }
    }

    private void streamIgnoringParse(LlmConfig config) {
        LlmRequest request = request();
        request.setStreaming(true);
        try {
            new LlmClient(config, new LlmHttpTransport()).callLLMStream("test", request, null, null, null).join();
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

    private Seen only(String path) {
        List<Seen> matches = to(path);
        assertThat(matches).as("%s 로 간 요청", path).hasSize(1);
        return matches.get(0);
    }

    private static LlmRequest request() {
        return LlmRequest.builder().systemPrompt("system").messages(List.of(LlmMessage.user("hello"))).build();
    }

    private LlmConfig config(String modelType, String url, String keyJson) {
        return RegisteredCredentials.config(setting(modelType, url), keyJson);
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
        seen.add(new Seen(path, headers,
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));

        String reply = path.endsWith("/tokenize")
                ? "{\"count\":7}"
                : "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"},\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
