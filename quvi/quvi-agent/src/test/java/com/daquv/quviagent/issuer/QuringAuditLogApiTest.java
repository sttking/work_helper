package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.contract.AuditApi;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — quring's Audit Log opens to System Admin, Access Admin and Auditor whole, to a Universe Admin for the
 * people it shares a Universe with through Groups, and to no one else; reading it leaves no line. A line names who did
 * what and how it ended and never carries a password. A login is recorded whether it passes or fails (a paused id once per pause), and a session's
 * end once, as how it ended: the person's logout, idleness or a newer login pushing it out — a same-person login in the
 * same browser replaces it with no logout. Refused role gates and the writes everyone stands on are recorded.
 *
 * Rule: AU-I8, AU-C11, AU-C12
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example", "quvi.agent.audit-log.screen-enabled=true",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.concurrent-limit=2",
        "quvi.agent.login.pause.max-failures=2", "quvi.agent.login.timeout-sweep-ms=3600000"})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class QuringAuditLogApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-audit-5e2b81";
    private static final String TOTP = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AtRestCipher cipher;
    @Autowired
    private LoginSessions sessions;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role",
                "quvi_custom_role_member", "quvi_user_second_factor",
                "quvi_user_recovery_code", "quvi_login_session", "quring_mcp_oauth_grant",
                "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        user("root", null, false);
        role(901, "root", "SYSTEM_ADMIN");
        user("aud", null, false);
        role(902, "aud", "AUDITOR");
        user("ua", 7L, false);
        role(903, "ua", "UNIVERSE_ADMIN");
        user("ed", 7L, false);
        role(904, "ed", "SL_EDITOR");
        user("ada", 7L, false);
        user("bo", 8L, false);
    }

    // ===== 읽기 =====

    @Test
    void onlyTheReadingRolesReadAndAUniverseAdminReadsItsOwnPeople() throws Exception {
        signIn("ada", null);
        signIn("bo", null);
        String aud = token(signIn("aud", null));
        String ua = token(signIn("ua", null));
        String ed = token(signIn("ed", null));

        assertThat(read("/api/admin/audit-log", null).getStatus()).isEqualTo(401);
        assertThat(read("/api/admin/audit-log", ed).getStatus()).isEqualTo(403);
        assertThat(read("/api/admin/audit-log/counts", ed).getStatus()).isEqualTo(403);
        assertThat(read("/api/admin/audit-log?kind=NOPE", aud).getStatus()).isEqualTo(400);
        assertThat(read("/api/admin/audit-log?sort=reason,asc", ed).getStatus()).as("the person before the value")
                .isEqualTo(403);
        assertThat(read("/api/admin/audit-log?sort=reason,asc", aud).getStatus()).isEqualTo(400);
        assertThat(read("/api/admin/audit-log?sort=time,up", aud).getStatus()).isEqualTo(400);
        assertThat(page(aud, "view=all&kind=LOGIN&sort=actor,desc").items()).extracting(AuditApi.AuditLine::by)
                .isSortedAccordingTo(Comparator.reverseOrder());

        int before = lines();
        AuditApi.AuditPage all = page(aud, "view=all&kind=LOGIN");
        assertThat(all.items()).extracting(AuditApi.AuditLine::by).contains("ada", "bo", "aud", "ua", "ed");
        AuditApi.AuditPage seven = page(ua, "view=all&kind=LOGIN");
        assertThat(seven.items()).extracting(AuditApi.AuditLine::by).containsOnly("ada", "ua", "ed");
        assertThat(JSON.readValue(read("/api/admin/audit-log/counts?kind=LOGIN", ua).getContentAsString(),
                AuditApi.AuditCounts.class).all()).isEqualTo(seven.items().size());
        assertThat(lines()).as("reading the Audit Log is not recorded").isEqualTo(before);
    }

    @Test
    void aUniverseAdminReadsThePeopleItSharesAUniverseWithThroughGroups() throws Exception {
        // ua 는 Group 둘로 7 과 9 에 닿는다. cy 는 9 에만, lo 는 quvi-data 에서 7 을 골랐지만 어느 Group 에도 없다.
        user("cy", 9L, false);
        GroupRows.reach(jdbc, "ua", 9L);
        user("lo", null, false);
        jdbc.update("UPDATE quvi_user SET universe_id = 7 WHERE user_id = 'lo'");
        signIn("cy", null);
        signIn("lo", null);
        signIn("bo", null);
        String ua = token(signIn("ua", null));

        assertThat(page(ua, "view=all&kind=LOGIN").items()).extracting(AuditApi.AuditLine::by)
                .contains("cy", "ua").doesNotContain("lo", "bo");
    }

    @Test
    void aPasswordChangeLineHoldsNoPassword() throws Exception {
        user("cy", 7L, true);
        JsonNode step = body(postJson("/api/auth/login", Map.of("loginId", "cy", "password", PW), null));
        assertThat(step.path("status").asText()).isEqualTo("changePassword");
        String chosen = "pw-cy-chosen-90d1";
        assertThat(body(postJson("/api/auth/password", Map.of("ticket", step.path("ticket").asText(),
                "password", chosen), null)).path("status").asText()).isEqualTo("signedIn");

        MockHttpServletResponse read = read("/api/admin/audit-log?view=all&actor=cy", token(signIn("aud", null)));
        assertThat(JSON.readValue(read.getContentAsString(), AuditApi.AuditPage.class).items())
                .extracting(AuditApi.AuditLine::action).contains("PASSWORD_CHANGED");
        assertThat(read.getContentAsString()).doesNotContain(PW).doesNotContain(chosen);
        for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM quring_audit_log")) {
            assertThat(row.values().toString()).doesNotContain(PW).doesNotContain(chosen);
        }
    }

    // ===== 세션의 끝 =====

    @Test
    void aSessionEndsOnceAsTheWayItEnded() throws Exception {
        Cookie first = signIn("ada", null);
        assertThat(mvc.perform(post("/api/auth/logout").cookie(first)).andReturn().getResponse().getStatus())
                .isEqualTo(204);
        assertThat(logouts("ada")).containsExactly("user");

        Cookie browser = signIn("ada", null);
        Cookie again = signIn("ada", browser);
        assertThat(logouts("ada")).as("the same person in the same browser is not leaving").containsExactly("user");
        assertThat(tokenStatus(browser)).isEqualTo(401);
        assertThat(tokenStatus(again)).isEqualTo(200);

        signIn("bo", again);
        assertThat(logouts("ada")).as("another person took the browser").containsExactly("user", "user");

        jdbc.update("DELETE FROM quring_audit_log");
        signIn("bo", null);
        signIn("bo", null);
        assertThat(logouts("bo")).as("the oldest of three is pushed out").containsExactly("pushed_out");

        jdbc.update("DELETE FROM quring_audit_log");
        Cookie idle = signIn("ada", null);
        jdbc.update("UPDATE quvi_login_session SET touched_at = ? WHERE user_id = 'ada' AND ended_at IS NULL",
                Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).minusHours(3)));
        sessions.endTimedOut();
        sessions.endTimedOut();
        assertThat(tokenStatus(idle)).isEqualTo(401);
        assertThat(logouts("ada")).as("idleness ends it once, whoever notices first").containsExactly("timeout");
    }

    @Test
    void aLoginAgainInTheSameBrowserIsNotCountedAgainstTheLimit() throws Exception {
        Cookie older = signIn("ada", null);
        Cookie newer = signIn("ada", null);

        Cookie newerAgain = signIn("ada", newer);
        assertThat(logouts("ada")).as("both held, the newer browser signs in again").isEmpty();
        assertThat(tokenStatus(older)).as("the other browser stays signed in").isEqualTo(200);
        assertThat(tokenStatus(newer)).isEqualTo(401);

        Cookie olderAgain = signIn("ada", older);
        assertThat(logouts("ada")).as("both held, the older browser signs in again").isEmpty();
        assertThat(tokenStatus(newerAgain)).isEqualTo(200);
        assertThat(tokenStatus(olderAgain)).isEqualTo(200);

        signIn("ada", null);
        assertThat(logouts("ada")).as("a third browser pushes the oldest out").containsExactly("pushed_out");
    }

    // ===== 로그인 거절 =====

    @Test
    void aWrongSecondFactorCodeIsRecordedAndAPausedIdOnlyAtItsFirstRefusal() throws Exception {
        jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step,"
                + " created_at) VALUES ('bo', 'TOTP', ?, 'ACTIVE', 0, CURRENT_TIMESTAMP)", cipher.seal(TOTP));
        String ticket = body(postJson("/api/auth/login", Map.of("loginId", "bo", "password", PW), null))
                .path("ticket").asText();
        assertThat(postJson("/api/auth/second-factor", Map.of("ticket", ticket, "code", "000000"), null).getStatus())
                .isEqualTo(401);
        assertThat(refusals("bo")).containsExactly("second-factor auth.invalidSecondFactor");

        for (int i = 0; i < 5; i++) {
            postJson("/api/auth/login", Map.of("loginId", "ada", "password", "wrong-" + i), null);
        }
        assertThat(refusals("ada")).containsExactlyInAnyOrder("password auth.invalidCredentials",
                "password auth.invalidCredentials", "password auth.paused");
    }

    // 마지막에 돈다 — 키를 갈면 검증기가 새 kid 를 30초 안에 다시 읽지 않아 뒤 시험의 토큰이 401 이 된다.
    @Test
    @Order(Integer.MAX_VALUE)
    void refusedRoleGatesAndASigningKeyRotationAreRecorded() throws Exception {
        String aud = token(signIn("aud", null));
        String root = token(signIn("root", null));

        assertThat(mvc.perform(post("/api/admin/signing-keys/rotate").header(HttpHeaders.AUTHORIZATION, "Bearer " + aud))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(read("/api/admin/custom-roles", aud).getStatus()).isEqualTo(403);
        assertThat(mvc.perform(post("/api/admin/signing-keys/rotate").header(HttpHeaders.AUTHORIZATION, "Bearer " + root))
                .andReturn().getResponse().getStatus()).isEqualTo(200);

        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'aud' AND allowed = 0", String.class))
                .containsExactlyInAnyOrder("role:SYSTEM_ADMIN", "role:ACCESS_ADMIN");
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE verb = 'SIGNING_KEY_ROTATED'",
                String.class)).containsExactly("root");
    }

    // ===== 돕는 것 =====

    private void user(String id, Long universe, boolean mustChange) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, ?, ?, 0, 0)", id, hasher.hash(PW), id,
                universe, mustChange ? 1 : 0);
        if (universe != null) {
            GroupRows.reach(jdbc, id, universe);
        }
    }

    private void role(long id, String user, String role) {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'root', CURRENT_TIMESTAMP)", id, user, role);
    }

    private Cookie signIn(String id, Cookie browser) throws Exception {
        MockHttpServletResponse r = postJson("/api/auth/login", Map.of("loginId", id, "password", PW), browser);
        assertThat(body(r).path("status").asText()).isEqualTo("signedIn");
        return r.getCookie(AuthCookies.LOGIN);
    }

    private String token(Cookie session) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return body(r).path("accessToken").asText();
    }

    private int tokenStatus(Cookie session) throws Exception {
        return mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse().getStatus();
    }

    private MockHttpServletResponse read(String path, String token) throws Exception {
        MockHttpServletRequestBuilder request = get(path);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private AuditApi.AuditPage page(String token, String query) throws Exception {
        MockHttpServletResponse r = read("/api/admin/audit-log?" + query, token);
        assertThat(r.getStatus()).isEqualTo(200);
        return JSON.readValue(r.getContentAsString(), AuditApi.AuditPage.class);
    }

    private MockHttpServletResponse postJson(String path, Map<String, ?> body, Cookie browser) throws Exception {
        MockHttpServletRequestBuilder request = post(path).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body));
        if (browser != null) {
            request.cookie(browser);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private int lines() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log", Integer.class);
    }

    private List<String> logouts(String actor) {
        return jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'LOGOUT' AND actor = ?"
                + " ORDER BY logged_at", String.class, actor);
    }

    private List<String> refusals(String actor) {
        return jdbc.queryForList("SELECT target, reason FROM quring_audit_log WHERE verb = 'LOGIN_REFUSED'"
                + " AND actor = ? AND allowed = 0", actor).stream()
                .map(r -> r.get("TARGET") + " " + r.get("REASON")).toList();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }
}
