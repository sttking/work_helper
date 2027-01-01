package com.daquv.quviagent.mcp.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import jakarta.servlet.http.Cookie;

/**
 * boundary — quring as a standard MCP OAuth client against an in-process MCP server and its authorization server,
 * over real HTTP: Protected Resource Metadata, authorization server metadata, client registration (Dynamic Client
 * Registration, or quring's Client ID Metadata Document where the server takes one), the consent link, the
 * authorize redirect with PKCE S256 and the resource, the return to the browser that started, the code exchange, the MCP
 * call with the person's token, and the refresh. quring puts nothing of its own in the token; another person has
 * no token until they consent.
 *
 * Rule: PID-I5, PID-I37
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@AutoConfigureMockMvc
class McpOAuthFlowTest {

    private static final String CALLBACK = "https://quring.example/api/mcp-oauth/callback";
    private static final String CLIENT_DOCUMENT = "https://quring.example/api/mcp-oauth/client";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private McpOAuthService oauth;
    @Autowired
    private JdbcTemplate jdbc;

    private FakeAuthorizedMcp server;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_mcp_client_grant");
        jdbc.update("DELETE FROM quring_mcp_client_auth");
        jdbc.update("DELETE FROM quring_mcp_server");
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "user1");
        TestPermissions.account(jdbc, "user2");
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.close();
        }
        jdbc.update("DELETE FROM quring_mcp_server");
    }

    // 등록부에 없는 주소는 사람이 자기 것으로 등록한 서버로 다뤄진다(McpOAuthPersonalServerTest).
    private FakeAuthorizedMcp registered(FakeAuthorizedMcp fake) {
        jdbc.update("INSERT INTO quring_mcp_server (server_nm, address, asks_before_writes, quring_issued,"
                + " registered_by, registered_at) VALUES ('fake', ?, ?, ?, 'root', ?)",
                fake.mcp().toString(), false, false, Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC)));
        return fake;
    }

    @Test
    void aPersonConsentsThroughDynamicClientRegistrationAndTheServerTakesTheirToken() throws Exception {
        server = registered(new FakeAuthorizedMcp(false));

        String token = consentAndCall("user1");

        assertThat(server.registrations).singleElement().satisfies(r -> {
            assertThat(r.path("redirect_uris").get(0).asText()).isEqualTo(CALLBACK);
            assertThat(r.path("token_endpoint_auth_method").asText()).isEqualTo("none");
        });
        assertThat(server.clientIds).allMatch(c -> c.startsWith("dcr-"));
        assertThat(token).as("the authorization server's token, as it issued it").startsWith("at-");

        consentAndCall("user2");
        assertThat(server.registrations).as("the registration is kept for that authorization server").hasSize(1);
    }

    @Test
    void whereTheServerTakesMetadataDocumentsTheDocumentsAddressIsTheClient() throws Exception {
        server = registered(new FakeAuthorizedMcp(true));

        consentAndCall("user1");

        assertThat(server.registrations).isEmpty();
        assertThat(server.clientIds).containsOnly(CLIENT_DOCUMENT);
        JsonNode document = JsonMappers.DEFAULT.readTree(mvc.perform(get("/api/mcp-oauth/client")).andReturn()
                .getResponse().getContentAsString());
        assertThat(document.path("client_id").asText()).isEqualTo(CLIENT_DOCUMENT);
        assertThat(document.path("redirect_uris").get(0).asText()).isEqualTo(CALLBACK);
        assertThat(document.path("token_endpoint_auth_method").asText()).isEqualTo("none");
        assertThat(document.has("client_secret")).isFalse();
    }

    @Test
    void anExpiringTokenIsRefreshedWithTheRotatedRefreshAndAnotherPersonHasNoneUntilTheyConsent() throws Exception {
        server = registered(new FakeAuthorizedMcp(false));
        String first = consentAndCall("user1");

        jdbc.update("UPDATE quring_mcp_client_grant SET access_expires_at = ? WHERE user_id = ?",
                Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)), "user1");
        String refreshed = oauth.token("user1", server.mcp());

        assertThat(refreshed).isNotEqualTo(first).isIn(server.accessTokens.keySet());
        assertThat(server.grantTypes).containsExactly("authorization_code", "refresh_token");
        assertThat(new HttpMcpClient(server.mcp(), () -> oauth.token("user1", server.mcp())).listTools())
                .extracting(McpToolSpec::name).containsExactly("lookup");
        assertThatThrownBy(() -> oauth.token("user2", server.mcp())).isInstanceOf(McpConsentRequired.class);
    }

    @Test
    void consentingAgainMovesWhenThePersonConnectedAndARefreshDoesNot() throws Exception {
        server = registered(new FakeAuthorizedMcp(false));
        consentAndCall("user1");
        LocalDateTime dayAgo = LocalDateTime.now(ZoneOffset.UTC).minusDays(1).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update("UPDATE quring_mcp_client_grant SET created_at = ?, access_expires_at = ?",
                Timestamp.valueOf(dayAgo), Timestamp.valueOf(dayAgo));

        oauth.token("user1", server.mcp());
        assertThat(oauth.connectedAt("user1", server.mcp())).as("refreshed").contains(dayAgo);

        consentThrough(oauth.reconnect("user1", server.mcp()), "user1");
        assertThat(oauth.connectedAt("user1", server.mcp())).hasValueSatisfying(at -> assertThat(at).isAfter(dayAgo));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_mcp_client_grant", Integer.class)).isEqualTo(1);
    }

    // 동의 주소 → authorize(302·cookie) → 인가 서버에서 사람이 동의 → callback(그 cookie) → 그 사람의 토큰으로 MCP 호출.
    private String consentAndCall(String person) throws Exception {
        String link;
        try {
            oauth.token(person, server.mcp());
            throw new AssertionError("a person without a grant has no token");
        } catch (McpConsentRequired e) {
            link = e.authorizeUrl();
        }
        return consentThrough(link, person);
    }

    private String consentThrough(String link, String person) throws Exception {
        assertThat(link).startsWith("https://quring.example/api/mcp-oauth/authorize?ticket=");

        MockHttpServletResponse redirect = mvc.perform(get(URI.create(link).getRawPath() + "?"
                + URI.create(link).getRawQuery())).andReturn().getResponse();
        assertThat(redirect.getStatus()).isEqualTo(302);
        String setCookie = redirect.getHeader(HttpHeaders.SET_COOKIE);
        Cookie binding = new Cookie(setCookie.substring(0, setCookie.indexOf('=')),
                setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';')));
        String code = server.consent(redirect.getHeader(HttpHeaders.LOCATION), person);

        MockHttpServletResponse back = mvc.perform(get("/api/mcp-oauth/callback").param("code", code)
                .param("state", query(redirect.getHeader(HttpHeaders.LOCATION)).get("state")).cookie(binding)).andReturn().getResponse();
        assertThat(back.getContentType()).contains("charset=UTF-8");
        assertThat(back.getContentAsString(StandardCharsets.UTF_8)).contains("계정 연결이 완료되었습니다");

        String token = oauth.token(person, server.mcp());
        assertThat(server.accessTokens).containsEntry(token, person);
        assertThat(new HttpMcpClient(server.mcp(), () -> oauth.token(person, server.mcp())).listTools())
                .extracting(McpToolSpec::name).containsExactly("lookup");
        return token;
    }

    private static Map<String, String> query(String url) {
        Map<String, String> out = new HashMap<>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            int eq = pair.indexOf('=');
            out.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    /** 한 origin 에 MCP 서버(/mcp)와 그 인가 서버(/as) — 사람의 동의는 {@link #consent} 가 대신 누른다. */
    static final class FakeAuthorizedMcp implements AutoCloseable {

        private record Code(String person, String clientId, String redirectUri, String challenge, String resource) {
        }

        private final HttpServer http;
        private final boolean metadataDocuments;
        final List<JsonNode> registrations = new CopyOnWriteArrayList<>();
        final List<String> clientIds = new CopyOnWriteArrayList<>();
        final List<String> grantTypes = new CopyOnWriteArrayList<>();
        final Map<String, String> accessTokens = new ConcurrentHashMap<>();
        private final Map<String, Code> codes = new ConcurrentHashMap<>();
        private final Map<String, String> refreshTokens = new ConcurrentHashMap<>();

        FakeAuthorizedMcp(boolean metadataDocuments) throws IOException {
            this.metadataDocuments = metadataDocuments;
            http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            http.createContext("/", this::handle);
            http.start();
        }

        String origin() {
            return "http://127.0.0.1:" + http.getAddress().getPort();
        }

        URI mcp() {
            return URI.create(origin() + "/mcp");
        }

        /** 사람이 인가 서버의 동의 화면에서 승인한다 — 받은 authorize 요청을 검사하고 code 를 낸다. */
        String consent(String authorizeUrl, String person) {
            Map<String, String> q = query(authorizeUrl);
            assertThat(authorizeUrl).startsWith(origin() + "/as/authorize?");
            assertThat(q).containsEntry("response_type", "code").containsEntry("code_challenge_method", "S256")
                    .containsEntry("redirect_uri", CALLBACK).containsEntry("resource", mcp().toString());
            clientIds.add(q.get("client_id"));
            String code = "code-" + UUID.randomUUID();
            codes.put(code, new Code(person, q.get("client_id"), q.get("redirect_uri"), q.get("code_challenge"),
                    q.get("resource")));
            return code;
        }

        private void handle(HttpExchange ex) throws IOException {
            String path = ex.getRequestURI().getPath();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            switch (path) {
                case "/.well-known/oauth-protected-resource/mcp" -> json(ex, 200, Map.of("resource", mcp().toString(),
                        "authorization_servers", List.of(origin() + "/as")));
                case "/.well-known/oauth-authorization-server/as" -> {
                    Map<String, Object> meta = new HashMap<>(Map.of("issuer", origin() + "/as",
                            "authorization_endpoint", origin() + "/as/authorize",
                            "token_endpoint", origin() + "/as/token",
                            "code_challenge_methods_supported", List.of("S256")));
                    if (metadataDocuments) {
                        meta.put("client_id_metadata_document_supported", true);
                    } else {
                        meta.put("registration_endpoint", origin() + "/as/register");
                    }
                    json(ex, 200, meta);
                }
                case "/as/register" -> {
                    registrations.add(JsonMappers.DEFAULT.readTree(body));
                    json(ex, 201, Map.of("client_id", "dcr-" + registrations.size(), "token_endpoint_auth_method",
                            "none"));
                }
                case "/as/token" -> token(ex, form(body));
                case "/mcp" -> mcpCall(ex, body);
                default -> json(ex, 404, Map.of("error", "not_found"));
            }
        }

        private void token(HttpExchange ex, Map<String, String> form) throws IOException {
            grantTypes.add(form.get("grant_type"));
            String person;
            if ("authorization_code".equals(form.get("grant_type"))) {
                Code code = codes.remove(form.get("code"));
                if (code == null || !code.clientId().equals(form.get("client_id"))
                        || !code.redirectUri().equals(form.get("redirect_uri"))
                        || !code.resource().equals(form.get("resource"))
                        || !PkceUtil.challengeS256(form.get("code_verifier")).equals(code.challenge())) {
                    json(ex, 400, Map.of("error", "invalid_grant"));
                    return;
                }
                person = code.person();
            } else {
                person = refreshTokens.remove(form.getOrDefault("refresh_token", ""));
                if (person == null || !mcp().toString().equals(form.get("resource"))) {
                    json(ex, 400, Map.of("error", "invalid_grant"));
                    return;
                }
            }
            String access = "at-" + UUID.randomUUID();
            String refresh = "rt-" + UUID.randomUUID();
            accessTokens.put(access, person);
            refreshTokens.put(refresh, person);
            json(ex, 200, Map.of("access_token", access, "token_type", "Bearer", "expires_in", 3600,
                    "refresh_token", refresh));
        }

        private void mcpCall(HttpExchange ex, String body) throws IOException {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (auth == null || !accessTokens.containsKey(auth.substring("Bearer ".length()))) {
                ex.getResponseHeaders().add("WWW-Authenticate", "Bearer resource_metadata=\"" + origin()
                        + "/.well-known/oauth-protected-resource/mcp\"");
                json(ex, 401, Map.of("error", "invalid_token"));
                return;
            }
            JsonNode request = JsonMappers.DEFAULT.readTree(body);
            Object result = switch (request.path("method").asText()) {
                case "initialize" -> Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of("tools", Map.of()),
                        "serverInfo", Map.of("name", "fake", "version", "0"));
                case "tools/list" -> Map.of("tools", List.of(Map.of("name", "lookup", "description", "d",
                        "inputSchema", Map.of("type", "object"))));
                default -> Map.of();
            };
            if (request.get("id") == null) {
                ex.sendResponseHeaders(202, -1);
                ex.close();
                return;
            }
            json(ex, 200, Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
        }

        private static Map<String, String> form(String body) {
            Map<String, String> out = new HashMap<>();
            for (String pair : body.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    out.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                            URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
            return out;
        }

        private static void json(HttpExchange ex, int status, Object body) throws IOException {
            byte[] bytes = JsonMappers.DEFAULT.writeValueAsBytes(body);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        }

        @Override
        public void close() {
            http.stop(0);
        }
    }
}
