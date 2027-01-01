package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — the screen check door enters an account only as far as an Access Admin allowed it. A read-only check
 * session is refused every write the server has, with only reading the token as the way in; a mode turned off ends the
 * session at its next request; a Full session is read-only the moment its account holds an administrator role. The door
 * lists only what it would open, names no one else, and the key and the cookie reach no audit line.
 *
 * Rule: PID-I26
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.ui-probe.token=probe-key-for-test-7f3a"})
@AutoConfigureMockMvc
class UiProbeDoorsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY = "probe-key-for-test-7f3a";
    private static final String PW = "pw-probe-test-d19c";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlers;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role",
                "quvi_custom_role_member", "quvi_user_second_factor",
                "quvi_user_recovery_code", "quvi_login_session", "quring_user_idp_identity",
                "quvi_role_idp_mapping", "quring_mcp_oauth_grant", "quring_audit_log",
                "quvi_signup_code")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        user("root", 0, null);
        role("root", "ACCESS_ADMIN");
        user("looker", 1, 7L);
        user("writer", 2, 3L);
        user("off", 0, 7L);
        user("fullroot", 2, 3L);
        role("fullroot", "SYSTEM_ADMIN");
        user("seeing", 1, null);
        role("seeing", "ACCESS_ADMIN");
        role("seeing", "AUDITOR");
        user("gone", 1, 3L);
        jdbc.update("UPDATE quvi_user SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = 'gone'");
    }

    @Test
    void theListNamesOnlyWhatTheEntryWouldOpenInTheDoorsOwnOrderAndNothingElseAboutAnyone() throws Exception {
        MockHttpServletResponse r = mvc.perform(get("/ui-probe-accounts").header("X-UI-Probe-Token", KEY))
                .andReturn().getResponse();

        assertThat(r.getStatus()).isEqualTo(200);
        assertThat(r.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        JsonNode list = body(r);
        assertThat(list.path("count").asInt()).isEqualTo(3);
        // Universe id 3 first, then 7, an account with no Universe last; Off, revoked and Full-with-admin are absent.
        assertThat(texts(list.path("accounts"), "user")).containsExactly("writer", "looker", "seeing");
        JsonNode writer = list.path("accounts").get(0);
        assertThat(writer.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("user", "mode", "universeId", "universeName", "roles");
        assertThat(writer.path("mode").asText()).isEqualTo("FULL");
        assertThat(writer.path("universeId").asLong()).isEqualTo(3);
        assertThat(writer.path("universeName").isNull()).isTrue();
        JsonNode seeing = list.path("accounts").get(2);
        assertThat(seeing.path("mode").asText()).as("a Read only account holding an administrator role is listed")
                .isEqualTo("READ_ONLY");
        assertThat(seeing.path("universeId").isNull()).isTrue();
        assertThat(texts(seeing.path("roles"), null)).containsExactly("ACCESS_ADMIN", "AUDITOR");
        assertThat(r.getContentAsString()).doesNotContain("root", "fullroot", "gone", "off", hasher.hash(PW));
    }

    @Test
    void aMissingOrWrongKeyIsAnEmptyNotFoundAndAKeyInTheAddressOpensNothing() throws Exception {
        for (var request : List.of(get("/ui-probe-accounts"),
                get("/ui-probe-accounts").header("X-UI-Probe-Token", "wrong"),
                get("/ui-probe-accounts").header("X-UI-Probe-Token", ""),
                get("/ui-probe-accounts?token=" + KEY), get("/ui-probe-accounts?key=" + KEY))) {
            MockHttpServletResponse r = mvc.perform(request).andReturn().getResponse();
            assertThat(r.getStatus()).isEqualTo(404);
            assertThat(r.getContentAsString()).isEmpty();
        }
    }

    @Test
    void theEntryOpensAReadOnlySessionWhoseTokenCanLookAndNotWrite() throws Exception {
        MockHttpServletResponse entered = enter("looker");

        assertThat(entered.getStatus()).isEqualTo(302);
        assertThat(entered.getHeader(HttpHeaders.LOCATION)).isEqualTo("/");
        Cookie session = entered.getCookie(AuthCookies.LOGIN);
        assertThat(session).isNotNull();
        assertThat(session.isHttpOnly()).isTrue();
        String token = tokenOf(session);
        assertThat(claims(token).path("sub").asText()).isEqualTo("looker");
        assertThat(claims(token).path("quvi_ui_probe").asText()).isEqualTo("READ_ONLY");

        assertThat(mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, token)).andReturn().getResponse()
                .getStatus()).isEqualTo(200);
        MockHttpServletResponse write = mvc.perform(post("/api/sessions").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();
        assertThat(write.getStatus()).isEqualTo(403);
        assertThat(body(write).path("code").asText()).isEqualTo("auth.uiProbeReadOnly");
        assertThat(count("verb = 'LOGIN' AND actor = 'looker' AND target = 'ui-probe'")).isEqualTo(1);
        assertThat(count("verb = 'PERMISSION_REFUSED' AND actor = 'looker' AND target = 'ui-probe'")).isEqualTo(1);
    }

    @Test
    void theEntryRefusesWithOneAnswerThatSaysNothingAboutTheAccountAndSetsNoCookie() throws Exception {
        List<MockHttpServletResponse> answers = new ArrayList<>();
        answers.add(mvc.perform(get("/ui-probe-entry?user=looker")).andReturn().getResponse());
        answers.add(mvc.perform(get("/ui-probe-entry?user=looker").header("X-UI-Probe-Token", "wrong")).andReturn()
                .getResponse());
        answers.add(mvc.perform(get("/ui-probe-entry?user=looker&token=" + KEY)).andReturn().getResponse());
        answers.add(enter("nobody"));
        answers.add(enter("off"));
        answers.add(enter("fullroot"));
        answers.add(enter("gone"));
        answers.add(enter("  "));
        for (MockHttpServletResponse r : answers) {
            assertThat(r.getStatus()).isEqualTo(302);
            assertThat(r.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login");
            assertThat(r.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        }
        assertThat(count("1 = 1 AND verb = 'LOGIN'")).isZero();
        assertThat(count("verb = 'LOGIN_REFUSED' AND reason = 'wrong-key'")).isEqualTo(3);
        assertThat(count("verb = 'LOGIN_REFUSED' AND reason = 'full-with-admin' AND actor = 'fullroot'")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_login_session", Integer.class)).isZero();
    }

    @Test
    void aCheckSessionCannotStartAnotherAndCannotOpenAnySignInDoor() throws Exception {
        Cookie session = enter("looker").getCookie(AuthCookies.LOGIN);

        MockHttpServletResponse again = mvc.perform(get("/ui-probe-entry?user=writer").header("X-UI-Probe-Token", KEY)
                .cookie(session)).andReturn().getResponse();
        assertThat(again.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login");
        assertThat(again.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();

        for (String door : List.of("/api/auth/login", "/api/auth/second-factor", "/api/auth/password",
                "/api/auth/signup", "/api/auth/second-factor/enroll")) {
            MockHttpServletResponse r = mvc.perform(post(door).cookie(session).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"loginId\":\"root\",\"password\":\"x\"}")).andReturn().getResponse();
            assertThat(r.getStatus()).as(door).isEqualTo(403);
        }
        for (String door : List.of("/api/auth/idp/start", "/api/auth/idp/callback")) {
            assertThat(mvc.perform(get(door).cookie(session)).andReturn().getResponse().getStatus()).as(door)
                    .isEqualTo(403);
        }
        assertThat(mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void aCheckSessionReadsItsOwnAccountAndChangesNothingOnIt() throws Exception {
        for (String who : List.of("looker", "writer")) {
            Cookie session = enter(who).getCookie(AuthCookies.LOGIN);
            MockHttpServletResponse read = mvc.perform(get("/api/auth/account").cookie(session)).andReturn().getResponse();
            assertThat(read.getStatus()).as(who).isEqualTo(200);
            assertThat(body(read).path("loginId").asText()).isEqualTo(who);
            assertThat(mvc.perform(post("/api/auth/account/name").cookie(session)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}")).andReturn().getResponse()
                    .getStatus()).as(who).isEqualTo(403);
        }
    }

    @Test
    void aReadOnlySessionIsRefusedEveryWriteTheServerHasAndOnlyTheListedPostsGetThrough() throws Exception {
        Cookie session = enter("looker").getCookie(AuthCookies.LOGIN);
        String token = tokenOf(session);
        int checked = 0;
        for (Map.Entry<RequestMappingInfo, HandlerMethod> mapping : handlers.getHandlerMethods().entrySet()) {
            Set<RequestMethod> methods = mapping.getKey().getMethodsCondition().getMethods();
            if (methods.isEmpty() || methods.stream().allMatch(m -> m == RequestMethod.GET || m == RequestMethod.HEAD)) {
                continue;
            }
            for (String pattern : mapping.getKey().getPathPatternsCondition().getPatternValues()) {
                if (!pattern.startsWith("/api/") || UiProbeGate.SAFE_POSTS.contains(pattern)) {
                    continue;
                }
                for (RequestMethod method : methods) {
                    var request = switch (method) {
                        case POST -> post(pattern.replaceAll("\\{[^}]*}", "x"));
                        default -> throw new IllegalStateException("a write that is not a POST: " + method + " " + pattern);
                    };
                    MockHttpServletResponse r = mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token)
                            .cookie(session).contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn()
                            .getResponse();
                    assertThat(r.getStatus()).as(method + " " + pattern).isEqualTo(403);
                    assertThat(r.getContentAsString()).as(method + " " + pattern).contains("auth.uiProbeReadOnly");
                    checked++;
                }
            }
        }
        assertThat(checked).as("the walk found the server's write endpoints").isGreaterThan(30);
    }

    @Test
    void aFullSessionWritesWithItsOwnRolesAndStillOpensNoSignInDoor() throws Exception {
        Cookie session = enter("writer").getCookie(AuthCookies.LOGIN);
        String token = tokenOf(session);

        assertThat(claims(token).path("quvi_ui_probe").asText()).isEqualTo("FULL");
        MockHttpServletResponse write = mvc.perform(post("/api/sessions/x/read").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();
        assertThat(write.getContentAsString()).doesNotContain("auth.uiProbeReadOnly");
        assertThat(mvc.perform(post("/api/auth/login").cookie(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"root\",\"password\":\"x\"}")).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        // 동의 승인은 다른 client 의 표시 없는 토큰을 만드는 길이다 — 전체여도 닫혀 있다.
        assertThat(mvc.perform(post("/api/oauth/authorize/decision").cookie(session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"approve\":true,\"params\":{}}")).andReturn()
                .getResponse().getStatus()).isEqualTo(403);
        // 데스크톱 앱의 code 는 표시 없는 로그인 세션으로 바뀐다 — 역시 전체여도 받지 못한다.
        MockHttpServletResponse handover = mvc.perform(post("/api/native/login-code")
                .cookie(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"challenge\":\"" + "A".repeat(43) + "\"}")).andReturn().getResponse();
        assertThat(handover.getStatus()).isEqualTo(403);
        assertThat(body(handover).path("code").asText()).isEqualTo("auth.uiProbeReadOnly");
    }

    @Test
    void turningTheModeOffEndsTheSessionAtItsNextRequestWhateverItHolds() throws Exception {
        Cookie session = enter("writer").getCookie(AuthCookies.LOGIN);
        String token = tokenOf(session);
        jdbc.update("UPDATE quvi_user SET ui_probe_allowed = 0 WHERE user_id = 'writer'");

        MockHttpServletResponse byToken = mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, token))
                .andReturn().getResponse();
        assertThat(byToken.getStatus()).isEqualTo(401);
        assertThat(body(byToken).path("code").asText()).isEqualTo("auth.uiProbeEnded");
        MockHttpServletResponse byCookie = mvc.perform(post("/api/auth/token").cookie(session)).andReturn()
                .getResponse();
        assertThat(byCookie.getStatus()).isEqualTo(401);
        assertThat(byCookie.getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_login_session WHERE user_id = 'writer'",
                Integer.class)).as("the session row is gone").isZero();
        assertThat(count("verb = 'LOGIN_REFUSED' AND actor = 'writer' AND reason = 'session-ended'"))
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void aFullSessionDropsToReadOnlyWhenItsAccountGainsAnAdministratorRoleAndNeverRises() throws Exception {
        Cookie session = enter("writer").getCookie(AuthCookies.LOGIN);
        String token = tokenOf(session);
        role("writer", "SYSTEM_ADMIN");

        MockHttpServletResponse write = mvc.perform(post("/api/sessions/x/read").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();
        assertThat(write.getStatus()).isEqualTo(403);
        assertThat(claims(tokenOf(session)).path("quvi_ui_probe").asText()).isEqualTo("READ_ONLY");

        // The allowance rising later does not lift a session that stood read-only.
        jdbc.update("DELETE FROM quvi_user_role WHERE user_id = 'writer'");
        String readOnly = tokenOf(enter("looker").getCookie(AuthCookies.LOGIN));
        jdbc.update("UPDATE quvi_user SET ui_probe_allowed = 2 WHERE user_id = 'looker'");
        assertThat(mvc.perform(post("/api/sessions/x/read").header(HttpHeaders.AUTHORIZATION, readOnly)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus())
                .isEqualTo(403);
    }

    @Test
    void neitherTheKeyNorACookieReachesAnyAuditLine() throws Exception {
        Cookie session = enter("looker").getCookie(AuthCookies.LOGIN);
        mvc.perform(get("/ui-probe-entry?user=off").header("X-UI-Probe-Token", "a-wrong-key-8c2d"));
        mvc.perform(post("/api/sessions").header(HttpHeaders.AUTHORIZATION, tokenOf(session))
                .contentType(MediaType.APPLICATION_JSON).content("{}"));

        String all = String.join("|", jdbc.queryForList(
                "SELECT COALESCE(actor,'') || COALESCE(verb,'') || COALESCE(target,'') || COALESCE(reason,'')"
                        + " FROM quring_audit_log", String.class));
        assertThat(all).doesNotContain(KEY, "a-wrong-key-8c2d", session.getValue());
    }

    // ===== 돕는 것 =====

    private MockHttpServletResponse enter(String user) throws Exception {
        return mvc.perform(get("/ui-probe-entry").param("user", user).header("X-UI-Probe-Token", KEY)).andReturn()
                .getResponse();
    }

    private String tokenOf(Cookie session) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
        return "Bearer " + body(r).path("accessToken").asText();
    }

    private void user(String id, int probe, Long universe) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, ?, 0, 0, ?)", id, hasher.hash(PW), id,
                universe, probe);
        if (universe != null) {
            GroupRows.reach(jdbc, id, universe);
        }
    }

    private void role(String user, String role) {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'test', CURRENT_TIMESTAMP)", Ids.newLong(), user, role);
    }

    private int count(String where) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE " + where, Integer.class);
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    private static JsonNode claims(String bearer) throws Exception {
        return JSON.readTree(Base64.getUrlDecoder().decode(bearer.substring(7).split("\\.")[1]));
    }

    private static List<String> texts(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(field == null ? n.asText() : n.path(field).asText()));
        return out;
    }
}
