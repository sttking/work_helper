package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Map;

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
import com.daquv.quviagent.group.GroupRows;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — a deployment that does not turn the Audit Log screen on has no read for it: an Auditor's token, any
 * token and no token all get 404, so the menu probe fails for everyone and nothing tells a refused role from an absent
 * screen. The lines are still recorded.
 *
 * Rule: AU-C13
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@AutoConfigureMockMvc
class AuditLogScreenOffTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-audit-off-71c4e2";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_login_session",
                "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed,"
                + " ui_probe_allowed) VALUES ('aud', ?, 'aud', 0, 0, 0)", hasher.hash(PW));
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES (911, 'aud', 'AUDITOR', 'DIRECT', 'root', CURRENT_TIMESTAMP)");
    }

    @Test
    void theReadIsAbsentByDefaultYetTheLinesAreStillRecorded() throws Exception {
        String auditor = token(signIn());

        for (String path : List.of("/api/admin/audit-log?size=1", "/api/admin/audit-log/counts")) {
            assertThat(read(path, auditor).getStatus()).as(path + " for an Auditor").isEqualTo(404);
            assertThat(read(path, "not-a-token").getStatus()).as(path + " with any token").isEqualTo(404);
            assertThat(read(path, null).getStatus()).as(path + " with no token").isEqualTo(404);
        }
        assertThat(jdbc.queryForList("SELECT verb FROM quring_audit_log WHERE actor = 'aud'", String.class))
                .as("the screen being off does not stop recording").contains("LOGIN");
    }

    private Cookie signIn() throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId", "aud", "password", PW)))).andReturn().getResponse();
        assertThat(JSON.readTree(r.getContentAsString()).path("status").asText()).isEqualTo("signedIn");
        return r.getCookie(AuthCookies.LOGIN);
    }

    private String token(Cookie session) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return JSON.readTree(r.getContentAsString()).path("accessToken").asText();
    }

    private MockHttpServletResponse read(String path, String token) throws Exception {
        MockHttpServletRequestBuilder request = get(path);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request).andReturn().getResponse();
    }
}
