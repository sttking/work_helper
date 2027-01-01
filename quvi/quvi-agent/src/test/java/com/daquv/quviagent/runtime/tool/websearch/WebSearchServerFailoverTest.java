package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.llm.auth.RequestSigner;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: invariant — 언어모델 연결로 부르는 웹 검색도 다른 LLM 호출처럼, 서버에 닿지 못한 호출은 같은 호출 안에서 그 주소에 적힌
 * 다음 서버로 간다. 서버마다 bare host·…/v1 처럼 적은 형태가 달라도 다음 서버의 그 백엔드 endpoint 로 간다.
 *
 * Rule: ET-I7
 */
class WebSearchServerFailoverTest {

    private final LlmHttpTransport transport = new LlmHttpTransport();
    private HttpServer server;
    private String down;
    private String live;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        answer("/v1/messages", "{\"content\":[{\"type\":\"text\",\"text\":\"claude\"}]}");
        answer("/v1/responses",
                "{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"openai\"}]}]}");
        answer("/v1beta/models/m:generateContent", "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"gemini\"}]}}]}");
        server.start();
        down = "http://127.0.0.1:" + RefusingPort.take() + "/v1";
        live = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void aSearchThatCannotReachItsServer_goesToTheNextListedServerWithinTheSameCall() throws Exception {
        WebSearchBackend.Connection connection =
                new WebSearchBackend.Connection(down, down + ", " + live, "k", Map.of(), RequestSigner.NONE, false, 0);

        assertThat(new ClaudeWebSearchBackend(connection, transport, "m").search("q").answer())
                .isEqualTo("claude");
        assertThat(new OpenAiWebSearchBackend(connection, transport, "m").search("q").answer())
                .isEqualTo("openai");
        assertThat(new GeminiGoogleSearchBackend(connection, transport, "m").search("q").answer())
                .isEqualTo("gemini");
    }

    private void answer(String path, String body) {
        server.createContext(path, exchange -> {
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }
}
