package com.daquv.quviagent.llm.gemini;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — Gemini API key 는 {@code x-goog-api-key} header 로만 나가고 URL·로그에 남지 않는다.
 * URL 에 실은 key 는 INFO 로그·proxy access log·예외 문구에 URL 과 함께 평문으로 남는다.
 * 실제 HTTP 서버에 생성·stream·countTokens·모델 목록을 한 번씩 보내 요청 그대로를 본다.
 */
@Isolated
class GeminiApiKeyTransportTest {

    private static final String API_KEY = "test-gemini-key-7f3a";
    private static final String SYSTEM_PROMPT = "너는 SQL 을 쓰는 agent 다";

    private record Seen(String method, String uri, String keyHeader, String body) { }

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private Logger llmLogger;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();

        llmLogger = (Logger) LoggerFactory.getLogger("com.daquv.quviagent.llm");
        previousLevel = llmLogger.getLevel();
        llmLogger.setLevel(Level.DEBUG);
        logs = new ListAppender<>();
        logs.start();
        llmLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        llmLogger.detachAppender(logs);
        llmLogger.setLevel(previousLevel);
        server.stop(0);
    }

    @Test
    void everyCallCarriesKeyInHeaderAndNeverInUrlOrLog() throws Exception {
        GeminiClient client = client();
        LlmRequest request = LlmRequest.builder().systemPrompt(SYSTEM_PROMPT)
                .messages(List.of(LlmMessage.user("hello"))).build();

        client.callModelStructured(request, null, null).join();
        client.callModelStructuredStream(request, chunk -> { }, null, null).join();
        client.countInputTokens(request);
        client.fetchModels(Duration.ofSeconds(5));

        assertThat(seen).hasSize(4);
        assertThat(seen).allSatisfy(s -> {
            assertThat(s.keyHeader()).isEqualTo(API_KEY);
            assertThat(s.uri()).doesNotContain(API_KEY).doesNotContain("key=");
        });
        assertThat(capturedMessages()).noneMatch(message -> message.contains(API_KEY));
    }

    // appender 가 걸린 패키지 로거는 JVM 에 하나뿐이라 병렬로 도는 옆 클래스(vLLM·LlmClient 테스트)도
    // 같은 리스트에 append 한다. AppenderBase.doAppend 가 appender 를 잠그므로 같은 잠금 안에서
    // 떠야 순회 중 ConcurrentModificationException 이 안 난다. 옆 줄이 섞여도 주장("key 가 어느
    // 로그에도 없다")은 그대로다.
    private List<String> capturedMessages() {
        List<ILoggingEvent> events;
        synchronized (logs) {
            events = new ArrayList<>(logs.list);
        }
        return events.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void countTokensIncludesSystemInstruction() throws Exception {
        LlmRequest request = LlmRequest.builder().systemPrompt(SYSTEM_PROMPT)
                .messages(List.of(LlmMessage.user("hello"))).build();

        assertThat(client().countInputTokens(request)).isEqualTo(42);

        JsonNode inner = objectMapper.readTree(seen.get(0).body()).path("generateContentRequest");
        assertThat(inner.toString()).contains(SYSTEM_PROMPT);
        assertThat(inner.path("model").asText()).isEqualTo("models/gemini-x");
    }

    private GeminiClient client() {
        return new GeminiClient(LlmConfig.builder()
                .url("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/models/gemini-x:generateContent")
                .modelName("gemini-x").modelType("gemini").temperature(0.1).maxTokens(256)
                .thinkingBudget(0).verbosity("").effortLevel("").apiKey(API_KEY).jsonKeyFile("").build(),
                new LlmHttpTransport());
    }

    private void respond(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String uri = exchange.getRequestURI().toString();
        seen.add(new Seen(exchange.getRequestMethod(), uri,
                exchange.getRequestHeaders().getFirst("x-goog-api-key"), body));

        String answer = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"ok\"}]},"
                + "\"finishReason\":\"STOP\"}]}";
        String contentType = "application/json";
        String reply;
        if (uri.contains(":countTokens")) {
            reply = "{\"totalTokens\":42}";
        } else if (uri.contains(":streamGenerateContent")) {
            reply = "data: " + answer + "\n\n";
            contentType = "text/event-stream";
        } else if (uri.contains(":generateContent")) {
            reply = answer;
        } else {
            reply = "{\"models\":[{\"name\":\"models/gemini-x\",\"inputTokenLimit\":1000}]}";
        }
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
