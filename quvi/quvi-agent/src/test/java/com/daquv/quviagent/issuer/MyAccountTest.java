package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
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

import com.daquv.quviagent.mcpregistry.McpServerPermissions;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.settings.SettingPermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — 사람은 자기 계정만, 자기 브라우저의 로그인 세션으로만 고친다. 2차 인증을 끄거나 복구 코드를 다시 받으려면 지금 코드를
 * 맞혀야 하고 둘 다 감사에 남는다. 2차 인증이 필수인 Semantic Layer 단계보다 높은 단계만 가진 사람에게도 필수다. 거둔 MCP 동의의 refresh 는 거절된다. System Admin 이 아닌 사람은 서명 키를 갈지 못한다.
 *
 * <p>Rule: AR-I23, PID-I19, UX-A11
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.issuer.resources=https://data.example/mcp/data",
        "quvi.agent.login.second-factor.required-roles=AUDITOR,SL_APPROVER"})
@AutoConfigureMockMvc
class MyAccountTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ADA_PW = "pw-ada-3c81f0";
    private static final String CY_PW = "pw-cy-90b2de";
    private static final String CY_TOTP = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";
    private static final String ROOT_PW = "pw-root-5e7a11";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AtRestCipher cipher;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quring_custom_role_permission",
                "quvi_custom_role_member", "quvi_custom_role",
                "quvi_user_second_factor", "quvi_user_recovery_code", "quvi_login_session",
                "quring_mcp_oauth_grant", "quring_oauth_code_use", "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        user("ada", "Ada", ADA_PW);
        user("cy", "Cy", CY_PW);
        role(901, "cy", "AUDITOR");
        jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step,"
                + " created_at) VALUES ('cy', 'TOTP', ?, 'ACTIVE', 0, CURRENT_TIMESTAMP)", cipher.seal(CY_TOTP));
        user("root", "Root", ROOT_PW);
        role(902, "root", "SYSTEM_ADMIN");
    }

    // ===== 2차 인증 =====

    @Test
    void recoveryCodesAreReplacedOnlyWithACurrentCodeAndTheOldOnesStopWorking() throws Exception {
        Cookie ada = signIn("ada", ADA_PW);
        List<String> first = enrol(ada);

        assertThat(call(ada, "/api/auth/account/second-factor/recovery-codes", Map.of("code", "000000")).getStatus())
                .as("a wrong code").isEqualTo(401);
        MockHttpServletResponse replaced = call(ada, "/api/auth/account/second-factor/recovery-codes",
                Map.of("code", first.get(0)));
        assertThat(replaced.getStatus()).isEqualTo(200);
        assertThat(replaced.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        List<String> second = texts(body(replaced).path("recoveryCodes"));
        assertThat(second).hasSize(10).doesNotContainAnyElementsOf(first);

        assertThat(call(ada, "/api/auth/account/second-factor/recovery-codes", Map.of("code", first.get(1)))
                .getStatus()).as("a code from before the replacement").isEqualTo(401);
        assertThat(view(ada).path("authenticator").path("recoveryCodesLeft").asInt()).isEqualTo(10);
        assertThat(audit("RECOVERY_CODES_REPLACED", "ada")).isEqualTo(1);
        assertThat(audit("ACCOUNT_CHANGE_REFUSED", "ada")).isEqualTo(2);
    }

    @Test
    void aSecondFactorIsTurnedOffOnlyWithACurrentCodeAndIsRecorded() throws Exception {
        Cookie ada = signIn("ada", ADA_PW);
        List<String> codes = enrol(ada);

        assertThat(call(ada, "/api/auth/account/second-factor/disable", Map.of("code", "ZZZZZ-ZZZZZ")).getStatus())
                .isEqualTo(401);
        assertThat(view(ada).path("authenticator").path("enabled").asBoolean()).isTrue();
        assertThat(call(ada, "/api/auth/account/second-factor/disable", Map.of("code", codes.get(3))).getStatus())
                .isEqualTo(204);

        JsonNode after = view(ada);
        assertThat(after.path("authenticator").path("enabled").asBoolean()).isFalse();
        assertThat(after.path("authenticator").path("recoveryCodesLeft").asInt()).isZero();
        assertThat(audit("SECOND_FACTOR_DISABLED", "ada")).isEqualTo(1);
        // 다음 로그인은 두 번째 단계 없이 열린다.
        assertThat(body(json(null, "/api/auth/login", Map.of("loginId", "ada", "password", ADA_PW)))
                .path("status").asText()).isEqualTo("signedIn");
    }

    @Test
    void anAccountWhoseRoleRequiresASecondFactorCannotTurnItOff() throws Exception {
        JsonNode step = body(json(null, "/api/auth/login", Map.of("loginId", "cy", "password", CY_PW)));
        MockHttpServletResponse passed = json(null, "/api/auth/second-factor", Map.of("ticket",
                step.path("ticket").asText(), "code", QuringSignInTest.totp(CY_TOTP, System.currentTimeMillis() / 30_000)));
        Cookie cy = passed.getCookie(AuthCookies.LOGIN);

        assertThat(view(cy).path("authenticator").path("requiredByPolicy").asBoolean()).isTrue();
        MockHttpServletResponse refused = call(cy, "/api/auth/account/second-factor/disable", Map.of("code", "123456"));
        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(body(refused).path("code").asText()).isEqualTo("auth.secondFactorRequired");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user_second_factor WHERE user_id = 'cy'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void aSemanticLayerLevelAboveTheRequiredOneAlsoRequiresASecondFactorAndOneBelowDoesNot() throws Exception {
        role(903, "ada", "SL_MAINTAINER");
        JsonNode step = body(json(null, "/api/auth/login", Map.of("loginId", "ada", "password", ADA_PW)));
        assertThat(step.path("status").asText()).isEqualTo("enrollSecondFactor");

        String ticket = step.path("ticket").asText();
        String secret = body(json(null, "/api/auth/second-factor/enroll", Map.of("ticket", ticket)))
                .path("secret").asText();
        MockHttpServletResponse enrolled = json(null, "/api/auth/second-factor/enroll/confirm", Map.of("ticket", ticket,
                "code", QuringSignInTest.totp(secret, System.currentTimeMillis() / 30_000)));
        Cookie ada = enrolled.getCookie(AuthCookies.LOGIN);
        assertThat(view(ada).path("authenticator").path("requiredByPolicy").asBoolean()).isTrue();
        String recovery = body(enrolled).path("recoveryCodes").get(0).asText();
        assertThat(call(ada, "/api/auth/account/second-factor/disable", Map.of("code", recovery)).getStatus())
                .isEqualTo(409);

        role(904, "root", "SL_EDITOR");
        assertThat(view(signIn("root", ROOT_PW)).path("authenticator").path("requiredByPolicy").asBoolean()).isFalse();
    }

    @Test
    void theAccountSurfaceKnowsThePersonOnlyFromTheBrowsersSignInSession() throws Exception {
        Cookie ada = signIn("ada", ADA_PW);
        String bearer = token(ada);

        // 바깥 클라이언트도 access token 을 받는다 — 그 토큰만으로는 계정에 닿지 못한다.
        for (String path : List.of("/api/auth/account/second-factor/disable", "/api/auth/account/second-factor/recovery-codes",
                "/api/auth/account/password", "/api/auth/account/name")) {
            MockHttpServletResponse r = mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();
            assertThat(r.getStatus()).as(path).isEqualTo(401);
        }
        assertThat(mvc.perform(get("/api/auth/account").header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
        // 쿠키가 있어도 JSON 이 아닌 쓰기는 받지 않는다 — 다른 사이트의 form 이 실어 오는 길.
        assertThat(mvc.perform(post("/api/auth/account/name").cookie(ada)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("name", "Mallory"))
                .andReturn().getResponse().getStatus()).isEqualTo(415);
    }

    // ===== 이름·비밀번호 =====

    @Test
    void aPersonRenamesThemselvesAndTheNextTokenCarriesIt() throws Exception {
        Cookie ada = signIn("ada", ADA_PW);

        assertThat(call(ada, "/api/auth/account/name", Map.of("name", "  ")).getStatus()).isEqualTo(400);
        assertThat(call(ada, "/api/auth/account/name", Map.of("name", " Ada L. ")).getStatus()).isEqualTo(204);

        assertThat(view(ada).path("name").asText()).isEqualTo("Ada L.");
        assertThat(claims(token(ada)).path("name").asText()).isEqualTo("Ada L.");
        assertThat(audit("NAME_CHANGED", "ada")).isEqualTo(1);
    }

    @Test
    void aPasswordChangeNeedsTheCurrentOneEndsEverySessionAndKeepsThisBrowserSignedIn() throws Exception {
        Cookie here = signIn("ada", ADA_PW);
        Cookie elsewhere = signIn("ada", ADA_PW);

        MockHttpServletResponse wrong = call(here, "/api/auth/account/password",
                Map.of("currentPassword", "not-it-123", "password", "pw-ada-new-77"));
        assertThat(wrong.getStatus()).isEqualTo(401);
        assertThat(audit("ACCOUNT_CHANGE_REFUSED", "ada")).isEqualTo(1);

        MockHttpServletResponse changed = call(here, "/api/auth/account/password",
                Map.of("currentPassword", ADA_PW, "password", "pw-ada-new-77"));
        assertThat(changed.getStatus()).isEqualTo(204);
        Cookie next = changed.getCookie(AuthCookies.LOGIN);
        assertThat(next).isNotNull();
        assertThat(changed.getContentAsString()).doesNotContain(next.getValue());

        assertThat(mvc.perform(post("/api/auth/token").cookie(elsewhere)).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        assertThat(mvc.perform(post("/api/auth/token").cookie(here)).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        assertThat(token(next)).isNotBlank();
        assertThat(body(json(null, "/api/auth/login", Map.of("loginId", "ada", "password", "pw-ada-new-77")))
                .path("status").asText()).isEqualTo("signedIn");
    }

    // ===== MCP 연결 안내 =====

    @Test
    void theConnectionGuideNamesTheAddedAddressesThenQuringsOwnMcpServer() throws Exception {
        Cookie ada = signIn("ada", ADA_PW);

        JsonNode asAda = body(mvc.perform(get("/api/auth/account/mcp-connection").cookie(ada)).andReturn().getResponse());
        assertThat(asAda.path("surfaces")).extracting(s -> s.path("url").asText())
                .containsExactly("https://data.example/mcp/data", "https://quring.example/mcp/quring");
        JsonNode added = asAda.path("surfaces").get(0);
        assertThat(added.path("url").asText()).isEqualTo("https://data.example/mcp/data");
        assertThat(added.path("reachableFromInternet").asBoolean()).isTrue();
        assertThat(added.has("quring")).isFalse();
        assertThat(added.has("tools")).as("quring cannot list another server's tools").isFalse();

        assertThat(mvc.perform(get("/api/auth/account/mcp-connection")).andReturn().getResponse().getStatus())
                .as("no sign-in session").isEqualTo(401);
    }

    // ===== 연결된 MCP 클라이언트 =====

    @Test
    void aRevokedConsentsRefreshIsRefusedAndOnlyItsOwnerCanRevokeIt() throws Exception {
        Cookie ada = signIn("ada", ADA_PW);
        String refresh = consent(ada, "Desk client");
        Cookie root = signIn("root", ROOT_PW);

        JsonNode listed = body(mvc.perform(get("/api/auth/account/clients").cookie(ada)).andReturn().getResponse());
        assertThat(listed.path("clients")).hasSize(1);
        JsonNode client = listed.path("clients").get(0);
        assertThat(client.path("clientName").asText()).isEqualTo("Desk client");
        assertThat(client.path("connectedAt").asLong()).isPositive();
        assertThat(body(mvc.perform(get("/api/auth/account/clients").cookie(root)).andReturn().getResponse())
                .path("clients")).as("another person's list").isEmpty();

        String revokePath = "/api/auth/account/clients/" + client.path("id").asText() + "/delete";
        assertThat(call(root, revokePath, Map.of()).getStatus()).as("someone else's consent").isEqualTo(404);
        assertThat(call(ada, revokePath, Map.of()).getStatus()).isEqualTo(204);

        MockHttpServletResponse refreshed = form("/oauth/token", Map.of("grant_type", "refresh_token",
                "refresh_token", refresh));
        assertThat(refreshed.getStatus()).isEqualTo(400);
        assertThat(body(refreshed).path("error").asText()).isEqualTo("invalid_grant");
        assertThat(audit("GRANT_REVOKED", "ada")).isEqualTo(1);
    }

    @Test
    void aRefreshMarksWhenTheClientWasLastUsed() throws Exception {
        Cookie ada = signIn("ada", ADA_PW);
        String refresh = consent(ada, "Desk client");
        JsonNode before = body(mvc.perform(get("/api/auth/account/clients").cookie(ada)).andReturn().getResponse());
        assertThat(before.path("clients").get(0).has("lastUsedAt")).isFalse();

        assertThat(form("/oauth/token", Map.of("grant_type", "refresh_token", "refresh_token", refresh)).getStatus())
                .isEqualTo(200);

        JsonNode after = body(mvc.perform(get("/api/auth/account/clients").cookie(ada)).andReturn().getResponse());
        assertThat(after.path("clients").get(0).path("lastUsedAt").asLong()).isPositive();
    }

    // ===== 관리자 =====

    @Test
    void onlyASystemAdminRotatesTheSigningKeyAndTheScreenIsToldWhoMay() throws Exception {
        Cookie ada = signIn("ada", ADA_PW);
        Cookie root = signIn("root", ROOT_PW);
        assertThat(texts(view(ada).path("adminActions"))).isEmpty();
        assertThat(texts(view(root).path("adminActions"))).containsExactly("signingKey.rotate", "webSearch.configure",
                "chatSurfaces.configure", "conversationRetention.configure", "rooms.configure", "llm.configure", "idp.configure", "claudeAccounts.manage", "orchestratorAdapters.configure", "branding.configure", "sandboxProfiles.configure");

        MockHttpServletResponse refused = mvc.perform(post("/api/admin/signing-keys/rotate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ada))).andReturn().getResponse();
        assertThat(refused.getStatus()).isEqualTo(403);
        assertThat(audit("PERMISSION_REFUSED", "ada")).isEqualTo(1);

        String beforeKid = header(token(root)).path("kid").asText();
        MockHttpServletResponse rotated = mvc.perform(post("/api/admin/signing-keys/rotate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(root))).andReturn().getResponse();
        assertThat(rotated.getStatus()).isEqualTo(200);
        String kid = body(rotated).path("keyId").asText();
        assertThat(kid).isNotEqualTo(beforeKid);
        assertThat(header(token(root)).path("kid").asText()).isEqualTo(kid);
        assertThat(audit("SIGNING_KEY_ROTATED", "root")).isEqualTo(1);
    }

    @Test
    void theScreenOffersASystemAdminSettingToWhoeverHoldsItsPermissionThroughACustomRole() throws Exception {
        TestPermissions.grant(jdbc, "ada", SettingPermissions.LLM_CONFIGURE);
        assertThat(texts(view(signIn("ada", ADA_PW)).path("adminActions"))).containsExactly("llm.configure");
    }

    @Test
    void theScreenOffersMcpServersToWhoeverHoldsTheirPermissionThroughACustomRole() throws Exception {
        TestPermissions.grant(jdbc, "ada", McpServerPermissions.MCP_SERVER_REGISTER);
        assertThat(texts(view(signIn("ada", ADA_PW)).path("adminActions"))).containsExactly("mcpServers.manage");
    }

    // ===== 도움 =====

    private List<String> enrol(Cookie session) throws Exception {
        JsonNode started = body(mvc.perform(post("/api/auth/second-factor/enroll").cookie(session)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse());
        JsonNode done = body(json(null, "/api/auth/second-factor/enroll/confirm", Map.of("ticket",
                started.path("ticket").asText(), "code",
                QuringSignInTest.totp(started.path("secret").asText(), System.currentTimeMillis() / 30_000))));
        return texts(done.path("recoveryCodes"));
    }

    /** 동의를 거쳐 받은 refresh token. */
    private String consent(Cookie session, String clientName) throws Exception {
        JsonNode registered = body(mvc.perform(post("/oauth/register").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("client_name", clientName,
                        "redirect_uris", List.of("http://127.0.0.1:7777/cb"))))).andReturn().getResponse());
        String clientId = registered.path("client_id").asText();
        String verifier = "verifier-0123456789-0123456789-0123456789-abc";
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", "http://127.0.0.1:7777/cb");
        params.put("code_challenge", OAuthServer.challengeS256(verifier));
        params.put("code_challenge_method", "S256");
        params.put("state", "st-1");
        params.put("resource", "https://data.example/mcp/data");
        String location = body(call(session, "/api/oauth/authorize/decision",
                Map.of("approve", true, "params", params))).path("location").asText();
        JsonNode tokens = body(form("/oauth/token", Map.of("grant_type", "authorization_code",
                "code", query(location).get("code"), "client_id", clientId,
                "redirect_uri", "http://127.0.0.1:7777/cb", "code_verifier", verifier)));
        return tokens.path("refresh_token").asText();
    }

    private void user(String id, String name, String password) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, 0, 0, 0)", id, hasher.hash(password), name);
    }

    private void role(long id, String user, String role) {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'root', CURRENT_TIMESTAMP)", id, user, role);
    }

    private int audit(String verb, String actor) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = ? AND actor = ?",
                Integer.class, verb, actor);
    }

    private Cookie signIn(String id, String password) throws Exception {
        MockHttpServletResponse r = json(null, "/api/auth/login", Map.of("loginId", id, "password", password));
        assertThat(body(r).path("status").asText()).isEqualTo("signedIn");
        return r.getCookie(AuthCookies.LOGIN);
    }

    private String token(Cookie session) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return body(r).path("accessToken").asText();
    }

    private JsonNode view(Cookie session) throws Exception {
        MockHttpServletResponse r = mvc.perform(get("/api/auth/account").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return body(r);
    }

    private MockHttpServletResponse call(Cookie session, String path, Map<String, ?> body) throws Exception {
        return json(session, path, body);
    }

    private MockHttpServletResponse json(Cookie session, String path, Map<String, ?> body) throws Exception {
        var request = post(path)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        if (session != null) {
            request.cookie(session);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse form(String path, Map<String, String> fields) throws Exception {
        var request = post(path)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED);
        fields.forEach(request::param);
        return mvc.perform(request).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    private static JsonNode claims(String jwt) throws Exception {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static JsonNode header(String jwt) throws Exception {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[0]));
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    private static Map<String, String> query(String url) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            int eq = pair.indexOf('=');
            out.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }
}
