package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.auth.RequestSigner;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: invariant — 공급자 검색도 다른 LLM 호출처럼, 운영자가 공급자 자격 항목에 적은 헤더가 검색이 스스로 만드는 같은 이름의
 * 헤더(대소문자 무시) 자리를 차지한다. 키가 항목의 {@code headers} 에만 있는 gateway 에 빈 키가 나가지 않고, 두 값이 함께 나가지도 않는다.
 *
 * Rule: LLM-I9
 */
class WebSearchOperatorHeaderTest {

    private final LlmHttpTransport transport = new LlmHttpTransport();
    private final Map<String, Headers> received = new ConcurrentHashMap<>();
    private HttpServer server;
    private String url;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        answer("/v1/messages", "{\"content\":[{\"type\":\"text\",\"text\":\"claude\"}]}");
        answer("/v1/responses",
                "{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"openai\"}]}]}");
        answer("/v1beta/models/m:generateContent", "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"gemini\"}]}}]}");
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void theOperatorHeaderTakesThePlaceOfTheSearchsOwnHeaderOfTheSameNameInAnyCase() throws Exception {
        Map<String, String> operator = Map.of(
                "authorization", "Bearer gw-key",
                "X-API-KEY", "gw-key",
                "X-Goog-Api-Key", "gw-key",
                "Anthropic-Version", "2099-01-01");
        WebSearchBackend.Connection connection = new WebSearchBackend.Connection(url, url, "", operator,
                RequestSigner.NONE, false, 0);

        new OpenAiWebSearchBackend(connection, transport, "m").search("q");
        new ClaudeWebSearchBackend(connection, transport, "m").search("q");
        new GeminiGoogleSearchBackend(connection, transport, "m").search("q");

        assertThat(received.get("/v1/responses").get("Authorization")).isEqualTo(List.of("Bearer gw-key"));
        assertThat(received.get("/v1/messages").get("X-api-key")).isEqualTo(List.of("gw-key"));
        assertThat(received.get("/v1/messages").get("Anthropic-version")).isEqualTo(List.of("2099-01-01"));
        assertThat(received.get("/v1beta/models/m:generateContent").get("X-goog-api-key"))
                .isEqualTo(List.of("gw-key"));
    }

    private void answer(String path, String body) {
        server.createContext(path, exchange -> {
            received.put(path, exchange.getRequestHeaders());
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }
}
