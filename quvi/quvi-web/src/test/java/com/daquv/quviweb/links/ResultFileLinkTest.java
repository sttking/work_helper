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
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpServer;

/**
 * boundary — a result file link that went out under web_quvi's address opens here with no key of this server's: the person
 * asks for a ticket with their access token, quring-agent mints it, and quvi-data gets the link's token with that ticket as
 * the person's own bearer; what quvi-data refuses becomes the link screen with its reason, and nobody without a ticket gets
 * a file.
 *
 * Rule: AR-C15
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ResultFileLinkTest {

    private static final String TICKET = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyMSJ9.c2ln";
    private static HttpServer data;
    private static HttpServer agent;
    private static final Map<String, String> SEEN = new ConcurrentHashMap<>();
    private static final AtomicInteger MINT_STATUS = new AtomicInteger(200);
    private static final AtomicInteger DATA_STATUS = new AtomicInteger(200);
    private static final AtomicInteger DATA_CALLS = new AtomicInteger();

    @DynamicPropertySource
    static void servers(DynamicPropertyRegistry registry) throws IOException {
        data = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        data.createContext("/files/", exchange -> {
            DATA_CALLS.incrementAndGet();
            SEEN.put("path", exchange.getRequestURI().getPath());
            SEEN.put("auth", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            SEEN.put("user", String.valueOf(exchange.getRequestHeaders().getFirst("X-Quvi-User-Id")));
            SEEN.put("screen", String.valueOf(exchange.getRequestHeaders().getFirst("X-Quvi-Chat-Screen")));
            int status = DATA_STATUS.get();
            byte[] body = (status == 200 ? "a,b\n1,2\n" : "{\"success\":false}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", status == 200 ? "text/csv" : "application/json");
            if (status == 200) {
                exchange.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"rows.csv\"");
            }
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        data.start();
        agent = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        agent.createContext("/api/result-file-ticket", exchange -> {
            SEEN.put("mintMethod", exchange.getRequestMethod());
            SEEN.put("mintAuth", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            int status = MINT_STATUS.get();
            byte[] body = (status == 200 ? "{\"ticket\":\"" + TICKET + "\",\"expiresIn\":60}" : "{\"code\":\"x\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        agent.start();
        registry.add("quvi.web.data-url", () -> "http://127.0.0.1:" + data.getAddress().getPort());
        registry.add("quvi.web.agent-url", () -> "http://127.0.0.1:" + agent.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        data.stop(0);
        agent.stop(0);
    }

    @LocalServerPort
    private int port;

    private final HttpClient browser = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @BeforeEach
    void reset() {
        MINT_STATUS.set(200);
        DATA_STATUS.set(200);
        DATA_CALLS.set(0);
        SEEN.clear();
    }

    private HttpResponse<String> get(String path) throws Exception {
        return browser.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> askTicket(String bearer, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/result-files/ticket"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aSignedInPersonTradesTheirTokenForATicketAndTheFileComesFromQuviDataAsThatPerson() throws Exception {
        HttpResponse<String> asked = askTicket("access", "{\"kind\":\"rows\",\"token\":\"abc.def\"}");
        assertThat(asked.statusCode()).isEqualTo(200);
        assertThat(SEEN).containsEntry("mintMethod", "POST").containsEntry("mintAuth", "Bearer access");
        String ticket = asked.body().replaceAll(".*\"ticket\":\"([^\"]+)\".*", "$1");
        assertThat(ticket).isEqualTo(TICKET);

        HttpResponse<String> file = get("/files/rows/abc.def?ticket=" + ticket);

        assertThat(file.statusCode()).isEqualTo(200);
        assertThat(file.body()).isEqualTo("a,b\n1,2\n");
        assertThat(file.headers().firstValue("Content-Disposition")).contains("attachment; filename=\"rows.csv\"");
        // The ticket is the only credential quvi-data is called with: the person is named by it, never by a header of ours.
        assertThat(SEEN).containsEntry("path", "/files/rows/abc.def").containsEntry("auth", "Bearer " + TICKET)
                .containsEntry("user", "null").containsEntry("screen", "true");
    }

    @Test
    void withoutATicketTheAddressAnswersTheScreenAndQuviDataIsNotAsked() throws Exception {
        HttpResponse<String> page = get("/files/rows/abc.def");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("<div id=\"root\">");
        assertThat(DATA_CALLS.get()).isZero();
    }

    @Test
    void aPersonNotSignedInGetsNoTicket() throws Exception {
        assertThat(askTicket(null, "{\"kind\":\"rows\",\"token\":\"t\"}").statusCode()).isEqualTo(401);
        assertThat(SEEN).as("with no token the agent is not even asked").doesNotContainKey("mintMethod");
        MINT_STATUS.set(401);
        assertThat(askTicket("expired", "{\"kind\":\"rows\",\"token\":\"t\"}").statusCode()).isEqualTo(401);
        MINT_STATUS.set(403);
        assertThat(askTicket("unusable", "{\"kind\":\"rows\",\"token\":\"t\"}").statusCode()).isEqualTo(401);
    }

    @Test
    void whenNoTicketCanBeMintedTheScreenIsToldTheServerCannotBeReached() throws Exception {
        MINT_STATUS.set(503);
        assertThat(askTicket("access", "{\"kind\":\"rows\",\"token\":\"t\"}").statusCode()).isEqualTo(503);
        MINT_STATUS.set(500);
        assertThat(askTicket("access", "{\"kind\":\"rows\",\"token\":\"t\"}").statusCode()).isEqualTo(502);
    }

    @Test
    void aTicketQuviDataDoesNotAcceptOpensNothing() throws Exception {
        DATA_STATUS.set(401);

        HttpResponse<String> forged = get("/files/rows/abc.def?ticket=forged.value.x");

        assertThat(forged.statusCode()).isEqualTo(303);
        assertThat(forged.headers().firstValue("Location"))
                .hasValueSatisfying(to -> assertThat(to).startsWith("/link-unavailable?reason=refused&errorId="));
        assertThat(SEEN).containsEntry("auth", "Bearer forged.value.x");
    }

    @Test
    void aTicketThatCouldNotBeAJwtNeverReachesQuviData() throws Exception {
        for (String ticket : new String[] {"a%20b", "a%0D%0Ab", "a%2Fb"}) {
            HttpResponse<String> answer = get("/files/rows/abc.def?ticket=" + ticket);
            assertThat(answer.statusCode()).isEqualTo(303);
            assertThat(answer.headers().firstValue("Location"))
                    .hasValueSatisfying(to -> assertThat(to).startsWith("/link-unavailable?reason=failed&errorId="));
        }
        assertThat(DATA_CALLS.get()).isZero();
    }

    @Test
    void whatQuviDataRefusesBecomesTheLinkScreenWithItsReason() throws Exception {
        Map<Integer, String> reasons = Map.of(403, "refused", 404, "gone", 503, "unreachable", 500, "failed");
        for (Map.Entry<Integer, String> reason : reasons.entrySet()) {
            DATA_STATUS.set(reason.getKey());
            HttpResponse<String> answer = get("/files/notified/t1?ticket=" + TICKET);
            assertThat(answer.statusCode()).as(reason.getValue()).isEqualTo(303);
            assertThat(answer.headers().firstValue("Location"))
                    .hasValueSatisfying(to -> assertThat(to).startsWith("/link-unavailable?reason=" + reason.getValue() + "&errorId="));
        }
    }

    @Test
    void anUnknownKindOrAMalformedTokenIsNotFoundAndNeverReachesQuviData() throws Exception {
        assertThat(get("/files/other/abc").statusCode()).isEqualTo(404);
        assertThat(get("/files/rows/a%20b?ticket=x").statusCode()).isEqualTo(404);
        assertThat(askTicket("access", "{\"kind\":\"other\",\"token\":\"t\"}").statusCode()).isEqualTo(400);
        assertThat(DATA_CALLS.get()).isZero();
    }
}
