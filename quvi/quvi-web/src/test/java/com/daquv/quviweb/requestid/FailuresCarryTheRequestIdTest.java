package com.daquv.quviweb.requestid;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — a request this server fails by itself says one ID everywhere: the {@code X-Request-Id} header, the error body's
 * {@code errorId} (or the link error page's address) and the log line it left; a call relayed to quvi-data carries the same ID,
 * and an ID the caller wrote is never taken.
 *
 * Rule: SS-I8, SS-I10
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class FailuresCarryTheRequestIdTest {

    private static final AtomicReference<String> RELAYED = new AtomicReference<>();
    /** Zero drops the connection without an answer. */
    private static volatile int dataStatus;
    private static HttpServer data;

    @DynamicPropertySource
    static void servers(DynamicPropertyRegistry registry) throws IOException {
        data = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        data.createContext("/", exchange -> {
            RELAYED.set(exchange.getRequestHeaders().getFirst("X-Request-Id"));
            if (dataStatus > 0) {
                exchange.sendResponseHeaders(dataStatus, -1);
            }
            exchange.close();
        });
        data.start();
        registry.add("quvi.web.data-url", () -> "http://127.0.0.1:" + data.getAddress().getPort());
        registry.add("quvi.web.agent-url", () -> "http://127.0.0.1:1");
    }

    @AfterAll
    static void stop() {
        data.stop(0);
    }

    @LocalServerPort
    private int port;

    private final HttpClient browser = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void reset() {
        dataStatus = 0;
        RELAYED.set(null);
    }

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("X-Request-Id", "callers-own");
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return browser.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static String idOf(HttpResponse<String> answer) {
        assertThat(answer.headers().allValues("X-Request-Id")).hasSize(1);
        String id = answer.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(id).matches("[A-Za-z0-9._-]{1,64}").isNotEqualTo("callers-own");
        return id;
    }

    @Test
    void anUnreachableAgent(CapturedOutput output) throws Exception {
        HttpResponse<String> answer = send(to("/api/sessions"));

        assertThat(answer.statusCode()).isEqualTo(502);
        JsonNode body = json.readTree(answer.body());
        assertThat(body.path("errorId").asText()).isEqualTo(idOf(answer));
        assertThat(body.path("message").asText()).endsWith("(error ID: " + idOf(answer) + ")");
        // Also the lines that do not write the ID in their own sentence.
        assertThat(output.toString().lines().filter(line -> line.contains("agent unreachable: ")))
                .anyMatch(line -> line.contains("[" + idOf(answer) + "]"));
    }

    @Test
    void anApprovalCallbackThatCannotBeRelayed(CapturedOutput output) throws Exception {
        HttpResponse<String> answer = send(to("/approval-callback/req-1").POST(HttpRequest.BodyPublishers.ofString("{}")));

        assertThat(answer.statusCode()).isEqualTo(502);
        assertThat(json.readTree(answer.body()).path("errorId").asText()).isEqualTo(idOf(answer));
        assertThat(RELAYED.get()).isEqualTo(idOf(answer));
        assertThat(output).contains(idOf(answer));
    }

    @Test
    void aResultFileLinkThatCannotBeOpened(CapturedOutput output) throws Exception {
        for (int status : new int[] {0, 500}) {
            dataStatus = status;
            HttpResponse<String> answer = send(to("/files/rows/abc?ticket=a.b.c"));

            assertThat(answer.statusCode()).isEqualTo(303);
            assertThat(answer.headers().firstValue("Location").orElseThrow()).endsWith("&errorId=" + idOf(answer));
            assertThat(RELAYED.get()).isEqualTo(idOf(answer));
            assertThat(output).contains(idOf(answer));
        }
    }

    @Test
    void aTicketThatCannotBeAskedFor(CapturedOutput output) throws Exception {
        HttpResponse<String> answer = send(to("/api/result-files/ticket").header("Authorization", "Bearer access")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"kind\":\"rows\",\"token\":\"t\"}")));

        assertThat(answer.statusCode()).isEqualTo(503);
        assertThat(output).contains(idOf(answer));
    }

    @Test
    void theFrameworksOwnErrorBodies(CapturedOutput output) throws Exception {
        HttpResponse<String> refused = send(to("/files/other/abc").header("Accept", "application/json"));
        assertThat(refused.statusCode()).isEqualTo(404);
        assertThat(json.readTree(refused.body()).path("errorId").asText()).isEqualTo(idOf(refused));

        HttpResponse<String> failed = send(to("/api/apps/no-such-app").header("Authorization", "Bearer access")
                .header("Accept", "application/json"));
        assertThat(failed.statusCode()).isEqualTo(503);
        JsonNode body = json.readTree(failed.body());
        assertThat(body.path("errorId").asText()).isEqualTo(idOf(failed));
        assertThat(body.path("message").asText()).endsWith("(error ID: " + idOf(failed) + ")");
        assertThat(output).contains(idOf(failed));
    }
}
