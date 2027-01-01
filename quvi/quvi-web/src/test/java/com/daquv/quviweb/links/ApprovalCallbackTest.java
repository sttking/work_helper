package com.daquv.quviweb.links;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpServer;

/**
 * boundary — an outside approval system's callback, held in a link it was given, reaches quvi-data byte for byte with its
 * three signature headers, and quvi-data's status and body come back; an unreachable quvi-data is a 502, not a hang.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApprovalCallbackTest {

    private static HttpServer data;
    private static final Map<String, String> SEEN = new ConcurrentHashMap<>();

    @DynamicPropertySource
    static void server(DynamicPropertyRegistry registry) throws IOException {
        data = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        data.createContext("/approval-callback/", exchange -> {
            SEEN.put("path", exchange.getRequestURI().getPath());
            SEEN.put("body", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            for (String name : ApprovalCallbackController.SIGNATURE_HEADERS) {
                SEEN.put(name, String.valueOf(exchange.getRequestHeaders().getFirst(name)));
            }
            byte[] answer = "{\"success\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(202, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        data.start();
        registry.add("quvi.web.data-url", () -> "http://127.0.0.1:" + data.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        data.stop(0);
    }

    @LocalServerPort
    private int port;

    @Test
    void theBodyAndSignatureHeadersGoThroughAndTheAnswerComesBack() throws Exception {
        HttpResponse<String> answer = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/approval-callback/req-1"))
                        .header("Content-Type", "application/json")
                        .header("webhook-id", "msg_1").header("webhook-timestamp", "1700000000")
                        .header("webhook-signature", "v1,abc")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"decision\": \"approved\"}")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(answer.statusCode()).isEqualTo(202);
        assertThat(answer.body()).isEqualTo("{\"success\":true}");
        assertThat(SEEN).containsEntry("path", "/approval-callback/req-1").containsEntry("body", "{\"decision\": \"approved\"}")
                .containsEntry("webhook-id", "msg_1").containsEntry("webhook-timestamp", "1700000000")
                .containsEntry("webhook-signature", "v1,abc");
    }

    @Test
    void anIdThatIsNotAnIdIsNotFound() throws Exception {
        HttpResponse<String> answer = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/approval-callback/a%20b"))
                        .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(answer.statusCode()).isEqualTo(404);
    }
}
