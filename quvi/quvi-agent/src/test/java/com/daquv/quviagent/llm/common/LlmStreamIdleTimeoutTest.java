package com.daquv.quviagent.llm.common;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Isolated;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — LLM 호출은 header 를 보낸 뒤 멈춘 provider 앞에서 끝없이 서지 않는다. 스트림은 줄 사이가 요청 시간 초과보다
 * 길게 비면 시간 초과로 끝나 호출 상한의 자리를 돌려준다. 줄이 계속 오는 스트림은 전체가 그보다 길어도 끝까지 읽힌다.
 * 2xx 가 아닌 스트림의 오류 본문이 멈춰도 같은 한도에서 끝나고, 실패는 상태 코드대로 분류된다.
 * 스트림이 아닌 호출도 본문이 멈추면 시간 초과로 끝난다.
 */
@Isolated
class LlmStreamIdleTimeoutTest {

    private final LlmHttpClient client = new LlmHttpClient(new LlmHttpTransport(), LlmHttpClient.Options.DEFAULT
            .withVersion(HttpClient.Version.HTTP_1_1).withConnectTimeout(Duration.ofSeconds(2))
            .withRequestTimeout(Duration.ofMillis(400)));

    @Test
    @Timeout(10)
    void aStreamThatStallsAfterTheHeadersEndsAsATimeout() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = server(exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write("data: {\"a\":1}\n".getBytes());
            exchange.getResponseBody().flush();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        try {
            List<String> lines = new ArrayList<>();
            assertThatThrownBy(() -> client.postStream(url(server), "{}", Map.of("Content-Type", "application/json"), lines::add))
                    .isInstanceOf(LlmTimeoutException.class);
            assertThat(lines).containsExactly("data: {\"a\":1}");
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    @Timeout(10)
    void aStreamThatKeepsSendingLinesIsReadToTheEnd() throws Exception {
        HttpServer server = server(exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try {
                // 줄 사이(50ms)는 시간 초과(400ms)보다 넉넉히 짧고, 전체(1초)는 그보다 길다
                for (int i = 0; i < 20; i++) {
                    exchange.getResponseBody().write(("data: " + i + "\n").getBytes());
                    exchange.getResponseBody().flush();
                    Thread.sleep(50);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        try {
            List<String> lines = new ArrayList<>();
            client.postStream(url(server), "{}", Map.of("Content-Type", "application/json"), lines::add);
            assertThat(lines).hasSize(20);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @Timeout(10)
    void aStreamWhoseErrorBodyStallsEndsAsItsStatus() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = server(exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(503, 0);
            exchange.getResponseBody().write("{\"error\":\"overloaded\"\n".getBytes());
            exchange.getResponseBody().flush();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        try {
            assertThatThrownBy(() -> client.postStream(url(server), "{}", Map.of("Content-Type", "application/json"), line -> { }))
                    .isInstanceOfSatisfying(LlmHttpException.class, e -> {
                        assertThat(e.getStatusCode()).isEqualTo(503);
                        assertThat(e.getResponseBody()).isEqualTo("{\"error\":\"overloaded\"");
                    });
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    @Timeout(10)
    void aNonStreamedCallThatStallsAfterTheHeadersEndsAsATimeout() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = server(exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write("{\"a\":".getBytes());
            exchange.getResponseBody().flush();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        try {
            assertThatThrownBy(() -> client.post(url(server), "{}", Map.of("Content-Type", "application/json")))
                    .isInstanceOf(LlmTimeoutException.class);
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    @Timeout(10)
    void aNonStreamedCallReturnsItsBody() throws Exception {
        HttpServer server = server(exchange -> {
            byte[] body = "{\"ok\":true}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        try {
            assertThat(client.post(url(server), "{}", Map.of("Content-Type", "application/json"))).isEqualTo("{\"ok\":true}");
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer server(HttpHandler handler) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", handler);
        server.start();
        return server;
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
    }
}
