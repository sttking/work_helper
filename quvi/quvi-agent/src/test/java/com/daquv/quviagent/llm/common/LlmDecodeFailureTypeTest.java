package com.daquv.quviagent.llm.common;

import java.net.InetSocketAddress;
import java.util.concurrent.ExecutionException;

import com.daquv.quviagent.llm.claude.ClaudeClient;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.gpt.GptClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 응답 본문이 JSON 이 아니라 읽을 수 없을 때(2xx 인데 HTML·빈 본문) GPT·Claude 클라이언트는 {@code LlmResponseParseException}
 * 으로 실패한다. 파서가 같은 응답을 거절할 때와 같은 종류라야 호출하는 쪽이 종류로 복구를 가를 수 있다 — 맨 {@code RuntimeException} 이면 같은 실패가
 * 읽은 쪽에 따라 두 종류로 보인다.
 */
class LlmDecodeFailureTypeTest {

    private static HttpServer serverAnswering(String path, String body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    @Test
    void aNonJsonBodyFromGptIsAParseFailure() throws Exception {
        HttpServer server = serverAnswering("/", "<html>gateway page</html>");
        try {
            GptClient client = new GptClient(LlmConfig.builder()
                    .url("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/responses")
                    .modelName("m").modelType("gpt").apiKey("k").maxTokens(16).temperature(0.1).build(),
                    new LlmHttpTransport());

            assertThatThrownBy(() -> client.callModelStructured(LlmRequest.ofUser("q"), "g", "w").get())
                    .isInstanceOf(ExecutionException.class)
                    .satisfies(e -> assertThat(rootLlmType(e)).isEqualTo(LlmResponseParseException.class));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aNonJsonBodyFromClaudeIsAParseFailure() throws Exception {
        HttpServer server = serverAnswering("/", "<html>gateway page</html>");
        try {
            ClaudeClient client = new ClaudeClient(LlmConfig.builder()
                    .url("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/messages")
                    .modelName("claude-sonnet-4-6").modelType("claude").apiKey("k").maxTokens(16).temperature(0.1).build(),
                    new LlmHttpTransport());

            assertThatThrownBy(() -> client.callModelStructured(LlmRequest.ofUser("q"), "g", "w").get())
                    .satisfies(e -> assertThat(rootLlmType(e)).isEqualTo(LlmResponseParseException.class));
        } finally {
            server.stop(0);
        }
    }

    private static Class<?> rootLlmType(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            if (c instanceof LlmException) {
                return c.getClass();
            }
        }
        return t.getClass();
    }
}
