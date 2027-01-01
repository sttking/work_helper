package com.daquv.quviagent.scim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * 시험의 SCIM client — IdP 가 보내는 그대로 {@code application/scim+json} 으로 부른다. 표를 비우고, Access Admin 으로 로그인해 SCIM 토큰을
 * 낸다. 이 패키지의 시험은 모두 같은 설정으로 서서 Spring context 하나를 나눠 쓴다(Group 시험과도 같다).
 */
final class ScimCalls {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String PASSWORD = "pw-scim-7c3e1b";
    static final MediaType SCIM = MediaType.parseMediaType("application/scim+json");

    private final MockMvc mvc;
    private final JdbcTemplate jdbc;
    private final PasswordHasher hasher;
    String bearer;

    ScimCalls(MockMvc mvc, JdbcTemplate jdbc, PasswordHasher hasher) {
        this.mvc = mvc;
        this.jdbc = jdbc;
        this.hasher = hasher;
    }

    /** 사람·Group·SCIM 의 표를 비우고 Access Admin {@code root} 를 둔다. */
    void reset() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quvi_user_second_factor", "quvi_user_recovery_code", "quvi_login_session",
                "quring_audit_log", "quvi_signup_code", "quring_scim_user",
                "quring_idp_attribute_mapping", "quring_deployment_setting",
                "quring_user_idp_identity")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_deployment_secret WHERE secret_name = ?", ScimTokens.SECRET);
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = ?", ScimUsers.TEXT_TYPE);
        GroupRows.clear(jdbc);
        user("root");
        role("root", "ACCESS_ADMIN");
        bearer = null;
    }

    void user(String id) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed,"
                + " ui_probe_allowed) VALUES (?, ?, ?, 0, 0, 0)", id, hasher.hash(PASSWORD), id);
    }

    void role(String user, String role) {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'test', CURRENT_TIMESTAMP)", Ids.newLong(), user, role);
    }

    /** 그 사람의 quring 토큰 — {@code Bearer …}. */
    String signIn(String who) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId", who, "password", PASSWORD)))).andReturn()
                .getResponse();
        assertThat(body(r).path("status").asText()).as(r.getContentAsString()).isEqualTo("signedIn");
        Cookie session = r.getCookie(AuthCookies.LOGIN);
        MockHttpServletResponse t = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        return "Bearer " + body(t).path("accessToken").asText();
    }

    /** Access Admin 이 SCIM 토큰을 내고 이 client 가 그것을 쓴다. */
    String issueToken() throws Exception {
        MockHttpServletResponse r = admin("POST", "/api/admin/scim/token", signIn("root"), null);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
        bearer = "Bearer " + body(r).path("token").asText();
        return bearer;
    }

    /** IdP 값의 매핑을 Access Admin 으로 둔다. */
    void mappings(Map<String, ?> body) throws Exception {
        MockHttpServletResponse r = admin("POST", "/api/admin/idp/mappings", signIn("root"), body);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
    }

    MockHttpServletResponse admin(String method, String path, String auth, Object body) throws Exception {
        MockHttpServletRequestBuilder request = "GET".equals(method) ? get(path) : post(path);
        if (auth != null) {
            request.header(HttpHeaders.AUTHORIZATION, auth);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    // ===== SCIM =====

    MockHttpServletResponse scim(String method, String path, String body) throws Exception {
        return scim(method, path, body, bearer);
    }

    MockHttpServletResponse scim(String method, String path, String body, String auth) throws Exception {
        // 템플릿으로 읽지 않게 URI 로 — 이미 인코딩한 filter 가 두 번 인코딩되지 않는다.
        URI url = URI.create("/scim/v2" + path);
        MockHttpServletRequestBuilder request = switch (method) {
            case "GET" -> get(url);
            case "POST" -> post(url);
            case "PUT" -> put(url);
            case "PATCH" -> patch(url);
            case "DELETE" -> delete(url);
            default -> throw new IllegalArgumentException(method);
        };
        if (auth != null) {
            request.header(HttpHeaders.AUTHORIZATION, auth);
        }
        if (body != null) {
            request.contentType(SCIM).content(body);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    /** 그 상태로 답했고 그 본문 — 204 면 null. */
    JsonNode ok(MockHttpServletResponse r, int status) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(status);
        if (status != 204) {
            assertThat(r.getContentType()).startsWith("application/scim+json");
        }
        return r.getContentAsString().isBlank() ? null : JSON.readTree(r.getContentAsString());
    }

    /** SCIM 의 Error 모양 — 그 상태와 scimType(없으면 null). */
    void error(MockHttpServletResponse r, int status, String scimType) throws Exception {
        JsonNode e = ok(r, status);
        assertThat(e.path("schemas").get(0).asText()).isEqualTo("urn:ietf:params:scim:api:messages:2.0:Error");
        assertThat(e.path("status").asText()).isEqualTo(String.valueOf(status));
        if (scimType == null) {
            assertThat(e.has("scimType")).isFalse();
        } else {
            assertThat(e.path("scimType").asText()).isEqualTo(scimType);
        }
    }

    List<String> auditLines(String verb) {
        return jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = ?"
                + " ORDER BY logged_at, audit_log_id", String.class, verb);
    }

    static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }
}
