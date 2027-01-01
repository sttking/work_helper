package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.Base64;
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

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.account.PasswordHasher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * boundary — quring ↔ 같은 DB 의 quvi 사람 표. quvi 가 써 둔 사람(quvi 의 비밀번호 해시, sequence 가 준 역할 줄, 출처를 적지 않은
 * Custom Role 소유)이 같은 id·비밀번호로 들어와 같은 역할·Custom Role·Universe 의 토큰을 받고, quring 이 주는 역할은 quvi 가 읽는
 * 그 표에 quvi 의 sequence 로 들어간다.
 *
 * Rule: PID-A1
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class QuviPeopleSignInTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PASSWORD = "pw-quvi-3e9a51";
    // quvi 의 비밀번호 저장(PBKDF2, 600,000 회)이 PASSWORD 를 고정 salt 로 해시한 값 — quvi 가 남긴 줄 그대로다.
    private static final String QUVI_HASH =
            "p2$600000$AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyCIVB7veyNwURcjXLudDGMdLL+iOtGyDazTf7iira1PLw";
    private static final String ROOT_PASSWORD = "pw-root-61d0b4";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;

    @BeforeEach
    void seedAsQuviWouldHave() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quvi_user_second_factor", "quvi_user_recovery_code",
                "quvi_login_session", "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        // quvi 가 넣는 모양 — 역할 줄의 id 는 칸의 기본값(sequence)이, Custom Role 소유의 출처는 칸의 기본값이 채운다.
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id) VALUES ('qv_tester', ?, 'Tester', 42)",
                QUVI_HASH);
        // quvi 가 배정한 Universe 는 첫 기동이 만든 그 Universe 의 Group 을 거쳐 닿는다.
        GroupRows.clear(jdbc);
        GroupRows.reach(jdbc, "qv_tester", 42);
        jdbc.update("INSERT INTO quvi_user_role (user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES ('qv_tester', 'UNIVERSE_ADMIN', 'DIRECT', 'admin', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO quvi_user_role (user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES ('qv_tester', 'SL_MAINTAINER', 'DIRECT', 'admin', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO quvi_custom_role (custom_role_id, role_nm, created_by, created_at)"
                + " VALUES (3, 'Branch staff', 'admin', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO quvi_custom_role_member (custom_role_member_id, custom_role_id, user_id, granted_by,"
                + " granted_at) VALUES (5, 3, 'qv_tester', 'admin', CURRENT_TIMESTAMP)");
    }

    @Test
    void aPersonQuviKeepsSignsInWithTheSameIdAndPasswordAndCarriesTheSameRolesAndUniverse() throws Exception {
        JsonNode claims = claims(browserToken(signIn("qv_tester", PASSWORD)));

        assertThat(claims.path("sub").asText()).isEqualTo("qv_tester");
        assertThat(claims.path("name").asText()).isEqualTo("Tester");
        assertThat(texts(claims.path("quvi_roles"))).containsExactlyInAnyOrder("UNIVERSE_ADMIN", "SL_MAINTAINER");
        assertThat(texts(claims.path("quvi_custom_roles"))).containsExactly("3");
        assertThat(claims.path("quvi_universe_id").asLong()).isEqualTo(42L);
        // 비밀번호를 확인하는 것은 quvi 의 줄을 바꾸지 않는다 — web_quvi 는 같은 해시로 계속 들어간다.
        assertThat(jdbc.queryForObject("SELECT user_pwd FROM quvi_user WHERE user_id = 'qv_tester'", String.class))
                .isEqualTo(QUVI_HASH);
    }

    @Test
    void aRoleTheQuringGivesIsARowOfQuvisTableNumberedByQuvisSequence() throws Exception {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm) VALUES ('root', ?, 'Root')",
                hasher.hash(ROOT_PASSWORD));
        jdbc.update("INSERT INTO quvi_user_role (user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES ('root', 'ACCESS_ADMIN', 'DIRECT', 'admin', CURRENT_TIMESTAMP)");
        long before = jdbc.queryForObject("SELECT MAX(user_role_id) FROM quvi_user_role", Long.class);
        String root = "Bearer " + browserToken(signIn("root", ROOT_PASSWORD));

        MockHttpServletResponse r = mvc.perform(post("/api/admin/users/qv_tester/roles")
                .header(HttpHeaders.AUTHORIZATION, root).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("roles", List.of("UNIVERSE_ADMIN", "SL_MAINTAINER", "AUDITOR")))))
                .andReturn().getResponse();

        assertThat(r.getStatus()).isEqualTo(200);
        Long given = jdbc.queryForObject("SELECT user_role_id FROM quvi_user_role WHERE user_id = 'qv_tester'"
                + " AND role_cd = 'AUDITOR' AND source_cd = 'DIRECT'", Long.class);
        assertThat(given).as("quvi 의 sequence 가 이어서 준 번호").isGreaterThan(before).isLessThan(before + 10);
        assertThat(texts(claims(browserToken(signIn("qv_tester", PASSWORD))).path("quvi_roles")))
                .containsExactlyInAnyOrder("UNIVERSE_ADMIN", "SL_MAINTAINER", "AUDITOR");
    }

    private Cookie signIn(String id, String password) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId", id, "password", password)))).andReturn().getResponse();
        assertThat(JSON.readTree(r.getContentAsString()).path("status").asText()).isEqualTo("signedIn");
        return r.getCookie(AuthCookies.LOGIN);
    }

    private String browserToken(Cookie session) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return JSON.readTree(r.getContentAsString()).path("accessToken").asText();
    }

    private static JsonNode claims(String jwt) throws Exception {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }
}
