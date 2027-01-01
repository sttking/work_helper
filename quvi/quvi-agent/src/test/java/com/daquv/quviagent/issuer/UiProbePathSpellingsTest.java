package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.group.GroupRows;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — a UI check session is judged by the address the server hands to a handler, not by the text the caller typed:
 * no other spelling of an address opens a sign-in door or writes. Runs on the real container, which resolves some spellings
 * before Spring does.
 *
 * Rule: PID-I26
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "quvi.agent.issuer.url=https://quring.example", "test.mcp-server.url=https://data.example/mcp/data",
        "quvi.ui-probe.token=probe-key-for-test-7f3a"})
class UiProbePathSpellingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-probe-test-d19c";
    private static final String CHALLENGE = "{\"challenge\":\"" + "A".repeat(43) + "\"}";

    /** Spellings the server hands to the handler of the plain address. */
    private static final List<String> SAME_DOOR = List.of("/api/native/login-code", "/%61pi/native/login-code",
            "/api/%6Eative/login-code", "/api/%6eative/login-code", "/api/native/login%2Dcode", "/api;x=1/native/login-code",
            "/api/native;x=1/login-code", "/api/native/login-code;x=1", "/%61pi;x=1/%6Eative/login-code");
    /** Spellings no handler of the door answers today; a check session must get nothing from them either. */
    private static final List<String> NO_DOOR = List.of("/%2561pi/native/login-code", "/api/%256Eative/login-code",
            "//api/native/login-code", "/api//native/login-code", "/api/native//login-code", "/api/./native/login-code",
            "/api/x/../native/login-code", "/x/../api/native/login-code", "/api/%2e/native/login-code",
            "/x/%2e%2e/api/native/login-code", "/x/..;/api/native/login-code", "/api/native/login-code/", "/api/native/login-code.",
            "/api/native/login-code%2E", "/api./native/login-code", "/api/native%2Flogin-code");

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_login_session", "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        user("looker", 1);
        user("writer", 2);
        user("person", 0);
    }

    @Test
    void anOrdinarySessionReachesTheDoorBySeveralSpellings() throws Exception {
        String cookie = cookieOf(send("POST", "/api/auth/login", null, null,
                "{\"loginId\":\"person\",\"password\":\"" + PW + "\"}"));
        for (String path : SAME_DOOR) {
            assertThat(send("POST", path, null, cookie, CHALLENGE).statusCode()).as(path).isEqualTo(200);
        }
    }

    @Test
    void noSpellingOfTheHandoverDoorGivesACheckSessionACode() throws Exception {
        for (String who : List.of("looker", "writer")) {
            String cookie = cookieOf(enter(who));
            for (String path : SAME_DOOR) {
                HttpResponse<String> r = send("POST", path, null, cookie, CHALLENGE);
                assertThat(r.statusCode()).as(who + " " + path).isEqualTo(403);
                assertThat(r.body()).as(who + " " + path).contains("auth.uiProbeReadOnly");
            }
            for (String path : NO_DOOR) {
                assertThat(send("POST", path, null, cookie, CHALLENGE).statusCode()).as(who + " " + path)
                        .isGreaterThanOrEqualTo(400);
            }
        }
    }

    @Test
    void noSpellingOpensAnotherSignInDoorOrConsent() throws Exception {
        String cookie = cookieOf(enter("writer"));
        for (String path : List.of("/%61pi/auth/login", "/api/%61uth/login", "/api/auth;x=1/login", "/%61pi/oauth/authorize/decision",
                "/api/o%61uth/authorize/decision", "/api/auth/token/../login", "/api/auth/token;/../login")) {
            assertThat(send("POST", path, null, cookie, "{\"loginId\":\"person\",\"password\":\"" + PW + "\"}").statusCode())
                    .as(path).isEqualTo(403);
        }
    }

    @Test
    void noSpellingLetsAReadOnlySessionWrite() throws Exception {
        String token = tokenOf(enter("looker"));
        for (String path : List.of("/%61pi/sessions", "/api;x=1/sessions", "/api/%73essions", "/api/sessions;x=1",
                "/api/auth/token/../../sessions")) {
            HttpResponse<String> r = send("POST", path, token, null, "{}");
            assertThat(r.statusCode()).as(path).isEqualTo(403);
            assertThat(r.body()).as(path).contains("auth.uiProbeReadOnly");
        }
    }

    @Test
    void anEncodedNameInAnAddressIsStillRead() throws Exception {
        String token = tokenOf(enter("looker"));
        for (String path : List.of("/api/me", "/api/sessions/a%3Ab", "/api/sessions/%EA%B0%80%20b")) {
            assertThat(send("GET", path, token, null, null).body()).as(path).doesNotContain("auth.uiProbeReadOnly");
        }
    }

    private HttpResponse<String> enter(String who) throws Exception {
        return http.send(HttpRequest.newBuilder(at("/ui-probe-entry?user=" + who))
                .header("X-UI-Probe-Token", "probe-key-for-test-7f3a").build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String cookieOf(HttpResponse<String> signedIn) {
        return signedIn.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith(AuthCookies.LOGIN + "="))
                .map(c -> c.split(";", 2)[0]).findFirst()
                .orElseThrow(() -> new AssertionError(signedIn.statusCode() + " " + signedIn.body()));
    }

    private String tokenOf(HttpResponse<String> signedIn) throws Exception {
        HttpResponse<String> r = send("POST", "/api/auth/token", null, cookieOf(signedIn), "");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return "Bearer " + JSON.readTree(r.body()).path("accessToken").asText();
    }

    private HttpResponse<String> send(String method, String path, String token, String cookie, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(at(path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            b.header("Authorization", token);
        }
        if (cookie != null) {
            b.header("Cookie", cookie);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI at(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private void user(String id, int probe) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, 3, 0, 0, ?)", id, hasher.hash(PW), id, probe);
        GroupRows.reach(jdbc, id, 3L);
    }
}
