package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — the browser's {@code /api/**} reaches the agent on the console's own origin: a stream arrives as it is
 * sent, the browser leaving cancels the agent's request, identity headers go through as they came while cookies and
 * hop-by-hop headers do not, and a limit or an unreachable agent answers in the contract's error envelope. The IdP's
 * SCIM client reaches the agent's SCIM door the same way, with every method it uses.
 *
 * Rule: DEP-D20, SBX-C5
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentProxyTest {

    private static final FakeAgent AGENT = start();

    private static FakeAgent start() {
        try {
            return new FakeAgent();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void agent(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
        registry.add("quvi.web.agent-max-request-size", () -> "1KB");
        registry.add("quvi.web.agent-response-timeout-ms", () -> "1000");
        registry.add("quvi.web.agent-stream-silence-timeout-ms", () -> "1000");
    }

    @AfterAll
    static void stopAgent() {
        AGENT.close();
    }

    @LocalServerPort
    private int port;

    private final HttpClient browser = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final ObjectMapper json = new ObjectMapper();

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    @Test
    void anEventIsSeenAsSoonAsTheAgentSendsItNotWhenTheStreamEnds() throws Exception {
        HttpResponse<InputStream> res = browser.send(request("/api/slow-stream").header("Accept", "text/event-stream").build(),
                HttpResponse.BodyHandlers.ofInputStream());
        BufferedReader lines = new BufferedReader(new InputStreamReader(res.body(), StandardCharsets.UTF_8));

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("Content-Type")).hasValue("text/event-stream");
        assertThat(res.headers().firstValue("X-Accel-Buffering")).hasValue("no");
        // the agent is still holding the second event back, so this line was written and flushed on its own
        assertThat(lines.readLine()).isEqualTo("id: 1");
        assertThat(lines.readLine()).isEqualTo("data: first");

        AGENT.releaseSecondEvent.countDown();
        lines.readLine();
        assertThat(lines.readLine()).isEqualTo("id: 2");
        assertThat(lines.readLine()).isEqualTo("data: second");
        res.body().close();
    }

    @Test
    void theBrowserLeavingCancelsTheAgentsRequest() throws Exception {
        HttpResponse<InputStream> res = browser.send(request("/api/ping-stream").header("Accept", "text/event-stream").build(),
                HttpResponse.BodyHandlers.ofInputStream());
        assertThat(res.body().read()).isNotNegative();

        res.body().close();

        assertThat(AGENT.streamCancelled.await(5, TimeUnit.SECONDS)).as("the agent saw its stream cancelled").isTrue();
    }

    @Test
    void aStreamThatStaysSilentIsClosedAfterTheLimit() throws Exception {
        HttpResponse<InputStream> res = browser.send(request("/api/silent-stream").header("Accept", "text/event-stream").build(),
                HttpResponse.BodyHandlers.ofInputStream());
        byte[] first = res.body().readNBytes("id: 1\ndata: only\n\n".length());
        assertThat(new String(first, StandardCharsets.UTF_8)).isEqualTo("id: 1\ndata: only\n\n");

        long start = System.nanoTime();
        int next = res.body().read();

        assertThat(next).as("the stream ended").isEqualTo(-1);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(500), Duration.ofSeconds(10));
    }

    @Test
    void identityHeadersGoThroughAsTheyCameAndCookiesAndHopByHopHeadersDoNot() throws Exception {
        String raw = "POST /api/echo?cursor=a%20b HTTP/1.1\r\n"
                + "Host: console.example\r\n"
                + "Authorization: Bearer abc.def.ghi\r\n"
                + "X-Forwarded-User: user1\r\n"
                + "X-Forwarded-Roles: ROLE_A,ROLE_B\r\n"
                + "X-Trace-Id: t1\r\n"
                + "Last-Event-ID: 7\r\n"
                + "Accept: text/event-stream\r\n"
                + "Cookie: SESSION=secret\r\n"
                + "Connection: close, X-Hop-Only\r\n"
                + "X-Hop-Only: 1\r\n"
                + "Keep-Alive: timeout=5\r\n"
                + "TE: trailers\r\n"
                + "Proxy-Authorization: Basic eA==\r\n"
                + "Content-Type: application/json\r\n"
                + "Content-Length: 10\r\n"
                + "\r\n"
                + "{\"text\":1}";
        String answer = rawExchange(raw);

        assertThat(answer).startsWith("HTTP/1.1 201");
        assertThat(headerNames(answer)).contains("x-agent").doesNotContain("proxy-authenticate", "keep-alive");
        assertThat(AGENT.receivedHeaders.get())
                .containsEntry("authorization", "Bearer abc.def.ghi")
                .containsEntry("x-forwarded-user", "user1")
                .containsEntry("x-forwarded-roles", "ROLE_A,ROLE_B")
                .containsEntry("x-trace-id", "t1")
                .containsEntry("last-event-id", "7")
                .containsEntry("accept", "text/event-stream")
                .doesNotContainKeys("cookie", "x-hop-only", "keep-alive", "te", "proxy-authorization");
        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("POST /api/echo?cursor=a%20b");
        assertThat(AGENT.receivedBody.get()).isEqualTo("{\"text\":1}");
    }

    @Test
    void onlyQuringsSignInCookiesGoAndOnlyOnTheSignInAndConsentPaths() throws Exception {
        String cookies = "Cookie: SESSION=secret; quvi_login=qls.abc.def; other=1; quvi_idp=qid.x.y\r\n";
        rawExchange("POST /api/auth/token HTTP/1.1\r\nHost: console.example\r\n" + cookies
                + "Connection: close\r\nContent-Length: 0\r\n\r\n");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("cookie", "quvi_login=qls.abc.def; quvi_idp=qid.x.y");

        // The agent makes the desktop app's one-time code for the sign-in session, not for an access token.
        rawExchange("POST /api/native/login-code HTTP/1.1\r\nHost: console.example\r\n" + cookies
                + "Connection: close\r\nContent-Length: 0\r\n\r\n");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("cookie", "quvi_login=qls.abc.def; quvi_idp=qid.x.y");

        rawExchange("POST /api/echo HTTP/1.1\r\nHost: console.example\r\n" + cookies
                + "Connection: close\r\nContent-Length: 0\r\n\r\n");
        assertThat(AGENT.receivedHeaders.get()).doesNotContainKey("cookie");
    }

    // An MCP server consent's return is accepted only from the browser that started it, by a cookie the agent set there;
    // the sign-in session never goes along on that path.
    @Test
    void anMcpConsentsBrowserBindingGoesOnlyOnItsOwnPath() throws Exception {
        String cookies = "Cookie: SESSION=secret; quvi_login=qls.abc.def; quvi_mcp_oauth_0a1b=b1\r\n";
        rawExchange("GET /api/mcp-oauth/callback?code=c&state=s HTTP/1.1\r\nHost: console.example\r\n" + cookies
                + "Connection: close\r\n\r\n");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("cookie", "quvi_mcp_oauth_0a1b=b1");

        rawExchange("POST /api/auth/token HTTP/1.1\r\nHost: console.example\r\n" + cookies
                + "Connection: close\r\nContent-Length: 0\r\n\r\n");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("cookie", "quvi_login=qls.abc.def");
    }

    @Test
    void theIssuersOutsideEndpointsReachTheAgentAtThisOrigin() throws Exception {
        for (String path : new String[] {"/oauth/token", "/oauth/register", "/oauth/jwks",
                "/.well-known/openid-configuration", "/.well-known/oauth-authorization-server",
                "/mcp/quring", "/.well-known/oauth-protected-resource/mcp/quring"}) {
            rawExchange("GET " + path + " HTTP/1.1\r\nHost: console.example\r\nConnection: close\r\n\r\n");
            assertThat(AGENT.receivedRequestLine.get()).as(path).isEqualTo("GET " + path);
        }
    }

    // The IdP's SCIM client writes with PUT, PATCH and DELETE as RFC 7644 defines them; those methods, its media type and its
    // bearer must reach the agent as sent, and its answer come back as the agent wrote it.
    @Test
    void theScimDoorReachesTheAgentWithItsMethodBodyBearerAndMediaType() throws Exception {
        String body = "{\"schemas\":[\"urn:ietf:params:scim:api:messages:2.0:PatchOp\"]}";
        for (String method : new String[] {"GET", "POST", "PUT", "PATCH", "DELETE"}) {
            boolean sends = !method.equals("GET") && !method.equals("DELETE");
            String answer = rawExchange(method + " /scim/v2/Users/user1?attributes=userName HTTP/1.1\r\n"
                    + "Host: console.example\r\nAuthorization: Bearer scim-token\r\n"
                    + "Content-Type: application/scim+json\r\nCookie: quvi_login=qls.abc.def\r\nConnection: close\r\n"
                    + (sends ? "Content-Length: " + body.length() + "\r\n\r\n" + body : "\r\n"));

            assertThat(AGENT.receivedRequestLine.get()).as(method).isEqualTo(method + " /scim/v2/Users/user1?attributes=userName");
            assertThat(AGENT.receivedHeaders.get()).as(method)
                    .containsEntry("authorization", "Bearer scim-token")
                    .containsEntry("content-type", "application/scim+json")
                    .doesNotContainKey("cookie");
            assertThat(AGENT.receivedBody.get()).as(method).isEqualTo(sends ? body : "");
            if (sends) {
                assertThat(answer).as(method).startsWith("HTTP/1.1 200").endsWith(body);
                assertThat(answer.toLowerCase(Locale.ROOT)).as(method).contains("content-type: application/scim+json");
            } else {
                assertThat(answer).as(method).startsWith("HTTP/1.1 204");
            }
        }

        rawExchange("GET /scim/v2 HTTP/1.1\r\nHost: console.example\r\nConnection: close\r\n\r\n");
        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("GET /scim/v2");
    }

    @Test
    void theDesktopAppsVersionListReachesTheAgentAtThisOrigin() throws Exception {
        rawExchange("GET /native/versions HTTP/1.1\r\nHost: console.example\r\nAuthorization: Bearer user-token\r\nConnection: close\r\n\r\n");

        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("GET /native/versions");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("authorization", "Bearer user-token");
    }

    @Test
    void theDesktopAppsUpdateFilesReachTheAgentWithOnlyTheSignInCookieAndTheRange() throws Exception {
        rawExchange("GET /native/update/win/App-Setup-1.0.0.exe HTTP/1.1\r\nHost: console.example\r\n"
                + "Cookie: SESSION=secret; quvi_login=qls.abc.def; other=1\r\nRange: bytes=0-9, 20-29\r\nConnection: close\r\n\r\n");

        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("GET /native/update/win/App-Setup-1.0.0.exe");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("cookie", "quvi_login=qls.abc.def").containsEntry("range", "bytes=0-9, 20-29");
    }

    @Test
    void theDesktopAppsInstallersReachTheAgentWithTheAccessTokenAndNoCookie() throws Exception {
        rawExchange("GET /native/download/windows HTTP/1.1\r\nHost: console.example\r\nAuthorization: Bearer user-token\r\n"
                + "Cookie: quvi_login=qls.abc.def\r\nConnection: close\r\n\r\n");

        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("GET /native/download/windows");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("authorization", "Bearer user-token").doesNotContainKey("cookie");
    }

    @Test
    void theDesktopAppsSessionRequestReachesTheAgentWithItsBodyAndOrigin() throws Exception {
        String body = "{\"code\":\"c\",\"verifier\":\"v\"}";
        rawExchange("POST /native/session HTTP/1.1\r\nHost: console.example\r\nOrigin: https://console.example\r\n"
                + "Content-Type: application/json\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body);

        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("POST /native/session");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("origin", "https://console.example");
        assertThat(AGENT.receivedBody.get()).isEqualTo(body);
    }

    @Test
    void anInstalledDesktopAppsSignInCheckReachesTheAgentWithOnlyTheSignInCookie() throws Exception {
        rawExchange("GET /native/browser HTTP/1.1\r\nHost: console.example\r\nCookie: SESSION=secret; quvi_login=qls.abc.def\r\n"
                + "Connection: close\r\n\r\n");

        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("GET /native/browser");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("cookie", "quvi_login=qls.abc.def");
    }

    @Test
    void theDesktopAppsCallsReachTheAgentWithOnlyTheSignInCookieTheCapsAndTheOrigin() throws Exception {
        String cookies = "Cookie: SESSION=secret; quvi_login=qls.abc.def; other=1\r\n";
        rawExchange("GET /relay/pending HTTP/1.1\r\nHost: console.example\r\n" + cookies
                + "x-quring-relay-caps: net,secret\r\nConnection: close\r\n\r\n");
        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("GET /relay/pending");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("cookie", "quvi_login=qls.abc.def").containsEntry("x-quring-relay-caps", "net,secret");

        String body = "{\"approve\":true,\"device\":\"pc\"}";
        rawExchange("POST /relay/abc/decision HTTP/1.1\r\nHost: console.example\r\nOrigin: https://console.example\r\n" + cookies
                + "Content-Type: application/json\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body);
        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("POST /relay/abc/decision");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("origin", "https://console.example").containsEntry("cookie", "quvi_login=qls.abc.def");
        assertThat(AGENT.receivedBody.get()).isEqualTo(body);

        rawExchange("POST /native/remote/stop-all HTTP/1.1\r\nHost: console.example\r\n" + cookies
                + "Content-Length: 0\r\nConnection: close\r\n\r\n");
        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("POST /native/remote/stop-all");
    }

    @Test
    void onlyTheDesktopAppsVersionListInstallersAndUpdateFilesAreForwardedUnderNative() throws Exception {
        AGENT.receivedRequestLine.set(null);
        rawExchange("GET /native/relay HTTP/1.1\r\nHost: console.example\r\nConnection: close\r\n\r\n");

        assertThat(AGENT.receivedRequestLine.get()).isNull();
    }

    @Test
    void onlyTheScimDoorIsForwardedUnderScim() throws Exception {
        AGENT.receivedRequestLine.set(null);
        String answer = rawExchange("PUT /scim/v1/Users/user1 HTTP/1.1\r\nHost: console.example\r\nConnection: close\r\n"
                + "Content-Length: 2\r\n\r\n{}");

        assertThat(answer).doesNotStartWith("HTTP/1.1 2");
        assertThat(AGENT.receivedRequestLine.get()).isNull();
    }

    @Test
    void theAgentsServiceToServiceDoorIsNeverCarriedToTheAgentFromTheConsolesOrigin() throws Exception {
        // the stand-in does record such a request when it gets one
        browser.send(HttpRequest.newBuilder(URI.create(AGENT.url() + "/internal/sessions/s1")).build(),
                HttpResponse.BodyHandlers.discarding());
        assertThat(AGENT.internalRequests).containsExactly("GET /internal/sessions/s1");
        AGENT.internalRequests.clear();

        for (String path : List.of("/internal/sessions/s1", "/internal/sandboxes?address=10.9.0.4", "//internal/sessions/s1", "/INTERNAL/sessions/s1",
                "/api/../internal/sessions/s1", "/api/%2e%2e/internal/sessions/s1", "/api/..%2finternal/sessions/s1",
                "/api/;/../internal/sessions/s1", "/.well-known/../internal/sessions/s1", "/scim/v2/../../internal/sessions/s1")) {
            String answer = rawExchange("GET " + path + " HTTP/1.1\r\nHost: console.example\r\n"
                    + "Authorization: Bearer lookup-key\r\nConnection: close\r\n\r\n");
            assertThat(answer).as(path).doesNotContain("\"active\"");
        }
        rawExchange("POST /internal/logs/ingest HTTP/1.1\r\nHost: console.example\r\nAuthorization: Bearer web-key\r\n"
                + "Content-Type: application/json\r\nConnection: close\r\nContent-Length: 15\r\n\r\n{\"lines\":[\"x\"]}");

        assertThat(AGENT.internalRequests).isEmpty();
        assertThat(AGENT.receivedRequestLine.get() == null || !AGENT.receivedRequestLine.get().contains("internal")).isTrue();
    }

    @Test
    void theScreenCheckDoorsReachTheAgentWithTheKeyAndTheEntrysRedirectAndCookieComeBackUntouched() throws Exception {
        String answer = rawExchange("GET /ui-probe-entry?user=user1 HTTP/1.1\r\nHost: console.example\r\n"
                + "X-UI-Probe-Token: k-123\r\nCookie: quvi_login=qls.old.sig; other=1\r\nConnection: close\r\n\r\n");

        assertThat(answer).startsWith("HTTP/1.1 302");
        assertThat(answer.toLowerCase(Locale.ROOT)).contains("location: /").contains("set-cookie: quvi_login=qls.abc.def");
        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("GET /ui-probe-entry?user=user1");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("x-ui-probe-token", "k-123")
                .containsEntry("cookie", "quvi_login=qls.old.sig");

        rawExchange("GET /ui-probe-accounts HTTP/1.1\r\nHost: console.example\r\nX-UI-Probe-Token: k-123\r\n"
                + "Cookie: quvi_login=qls.old.sig\r\nConnection: close\r\n\r\n");
        assertThat(AGENT.receivedRequestLine.get()).isEqualTo("GET /ui-probe-accounts");
        assertThat(AGENT.receivedHeaders.get()).containsEntry("x-ui-probe-token", "k-123").doesNotContainKey("cookie");
    }

    @Test
    void aBodyOverTheLimitIsRefusedInTheErrorEnvelopeWhetherItsLengthIsKnownOrNot() throws Exception {
        String big = "x".repeat(2048);

        HttpResponse<String> known = browser.send(
                request("/api/echo").POST(HttpRequest.BodyPublishers.ofString(big)).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> unknown = browser.send(
                request("/api/echo").POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(big.getBytes(StandardCharsets.UTF_8)))).build(),
                HttpResponse.BodyHandlers.ofString());

        for (HttpResponse<String> res : List.of(known, unknown)) {
            assertThat(res.statusCode()).isEqualTo(413);
            JsonNode envelope = json.readTree(res.body());
            assertThat(envelope.get("code").asText()).isEqualTo("agent.requestTooLarge");
            assertThat(envelope.get("message").asText()).isNotBlank();
        }
    }

    @Test
    void aFileForAConversationIsNotHeldToTheLimitOfOtherBodiesBecauseTheAgentHoldsIts() throws Exception {
        String big = "x".repeat(200_000);

        HttpResponse<String> file = browser.send(request("/api/sessions/c1/files?name=clip.mp4")
                .POST(HttpRequest.BodyPublishers.ofString(big)).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> beside = browser.send(request("/api/sessions/c1/files/app?name=a.json")
                .POST(HttpRequest.BodyPublishers.ofString(big)).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(file.statusCode()).isEqualTo(201);
        assertThat(AGENT.receivedBody.get()).hasSize(big.length());
        assertThat(beside.statusCode()).isEqualTo(413);
    }

    @Test
    void anAgentThatDoesNotAnswerInTimeIsA504InTheErrorEnvelope() throws Exception {
        HttpResponse<String> res = browser.send(request("/api/slow-headers").build(), HttpResponse.BodyHandlers.ofString());

        assertThat(res.statusCode()).isEqualTo(504);
        assertThat(json.readTree(res.body()).get("code").asText()).isEqualTo("agent.timeout");
    }

    private String rawExchange(String request) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.UTF_8));
            out.flush();
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<String> headerNames(String answer) {
        return answer.lines().takeWhile(line -> !line.isEmpty()).skip(1)
                .map(line -> line.substring(0, line.indexOf(':')).toLowerCase(Locale.ROOT)).toList();
    }
}
