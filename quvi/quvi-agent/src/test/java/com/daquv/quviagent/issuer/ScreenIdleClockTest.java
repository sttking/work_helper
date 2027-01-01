package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.support.QuviDataWallClock;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — the screen's own idle clock drives the login session: the person's input extends it and is answered with
 * the idle limit the clock counts down from; a session a newer sign-in of the same account pushed out says so instead of
 * only "sign in"; the clock running out ends the session as idleness, recorded once, and the browser's cookie with it.
 * However it ended, the access token the session took is refused from the next request on, and what it opened no longer stands.
 *
 * Rule: PID-C4
 * Rule: PID-I9
 */
// 설정을 QuringAuditLogApiTest 와 같게 둔다 — 하나라도 다르면 context 가 하나 더 뜬다.
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.concurrent-limit=2",
        "quvi.agent.login.pause.max-failures=2", "quvi.agent.login.timeout-sweep-ms=3600000"})
@AutoConfigureMockMvc
class ScreenIdleClockTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-clock-3a9d71";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private IdentityVerifier identity;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_user_second_factor",
                "quvi_user_recovery_code", "quvi_login_session", "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        // 로그인 실패 멈춤은 인스턴스 메모리라 context 를 함께 쓰는 다른 시험의 사람과 겹치지 않는 id 를 쓴다.
        for (String id : List.of("kai", "lia")) {
            jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password,"
                    + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, 0, 0, 0)", id, hasher.hash(PW), id);
        }
    }

    @Test
    void theInputExtendsTheSessionAndIsAnsweredWithTheIdleLimit() throws Exception {
        Cookie browser = signIn("kai");
        // quvi-data 의 표라 시각은 quvi-data 의 벽시계로 적힌다.
        LocalDateTime tenMinutesAgo = LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE).minusMinutes(10);
        jdbc.update("UPDATE quvi_login_session SET touched_at = ? WHERE user_id = 'kai'",
                Timestamp.valueOf(tenMinutesAgo));

        MockHttpServletResponse extended = send("/api/auth/session/extend", browser);

        assertThat(extended.getStatus()).isEqualTo(200);
        assertThat(extended.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(body(extended).path("idleSeconds").asInt()).as("the deployment's default two hours").isEqualTo(7200);
        assertThat(jdbc.queryForObject("SELECT touched_at FROM quvi_login_session WHERE user_id = 'kai'",
                Timestamp.class).toLocalDateTime()).isAfter(tenMinutesAgo.plusMinutes(5));
    }

    @Test
    void aSessionPushedOutByANewerSignInSaysSoAndAnyOtherEndedSessionAsksToSignIn() throws Exception {
        Cookie oldest = signIn("lia");
        signIn("lia");
        signIn("lia");
        Cookie loggedOut = signIn("kai");
        send("/api/auth/logout", loggedOut);

        MockHttpServletResponse pushed = send("/api/auth/session/extend", oldest);
        assertThat(pushed.getStatus()).isEqualTo(401);
        assertThat(body(pushed).path("code").asText()).isEqualTo("auth.signedInElsewhere");

        for (Cookie ended : new Cookie[] {loggedOut, null}) {
            MockHttpServletResponse r = send("/api/auth/session/extend", ended);
            assertThat(r.getStatus()).isEqualTo(401);
            assertThat(body(r).path("code").asText()).isEqualTo("auth.required");
        }
    }

    @Test
    void theClockRunningOutEndsTheSessionAsIdlenessOnceAndClearsTheCookie() throws Exception {
        Cookie browser = signIn("kai");

        MockHttpServletResponse expired = send("/api/auth/session/expire", browser);

        assertThat(expired.getStatus()).isEqualTo(204);
        Cookie cleared = expired.getCookie(AuthCookies.LOGIN);
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();
        assertThat(send("/api/auth/token", browser).getStatus()).isEqualTo(401);
        assertThat(body(send("/api/auth/session/extend", browser)).path("code").asText())
                .as("ended by idleness, not pushed out").isEqualTo("auth.required");

        assertThat(send("/api/auth/session/expire", browser).getStatus()).as("nothing left to end").isEqualTo(204);
        assertThat(send("/api/auth/session/expire", null).getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'LOGOUT' AND actor = 'kai'",
                String.class)).containsExactly("timeout");
    }

    @Test
    void theTokenOfAnEndedSessionIsRefusedAtOnceWhileTheOtherSessionsOfTheAccountGoOn() throws Exception {
        Cookie oldest = signIn("lia");
        Cookie second = signIn("lia");
        String pushedOut = bearer(oldest);
        String loggedOut = bearer(second);
        BooleanSupplier openedByTheOldest = identity.standing(pushedOut);
        assertThat(identity.verify(pushedOut)).contains(new PersonKey("lia"));
        assertThat(openedByTheOldest.getAsBoolean()).isTrue();

        String newest = bearer(signIn("lia"));

        assertThat(identity.verify(pushedOut)).isEmpty();
        assertThat(openedByTheOldest.getAsBoolean()).isFalse();
        assertThat(identity.verify(loggedOut)).contains(new PersonKey("lia"));

        send("/api/auth/logout", second);
        assertThat(identity.verify(loggedOut)).isEmpty();
        assertThat(identity.verify(newest)).contains(new PersonKey("lia"));
    }

    private String bearer(Cookie browser) throws Exception {
        return "Bearer " + body(send("/api/auth/token", browser)).path("accessToken").asText();
    }

    private Cookie signIn(String id) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId", id, "password", PW)))).andReturn().getResponse();
        assertThat(body(r).path("status").asText()).isEqualTo("signedIn");
        return r.getCookie(AuthCookies.LOGIN);
    }

    private MockHttpServletResponse send(String path, Cookie browser) throws Exception {
        MockHttpServletRequestBuilder request = post(path);
        if (browser != null) {
            request.cookie(browser);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }
}
