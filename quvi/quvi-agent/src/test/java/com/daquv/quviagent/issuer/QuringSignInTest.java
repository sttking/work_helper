package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.identity.PersonRuns;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.Cookie;

/**
 * boundary — quring 이 로그인하고 토큰을 찍는다. 비밀번호·2차 인증·IdP 로 들어온 사람은 quring 이 서명한 access token 을 받고 그
 * 클레임에 역할·Custom Role·Universe 가 있다. 쓸 수 없는 계정에는 어느 길(로그인 세션·사람 없이 도는 실행·OAuth)로도 토큰을 찍지
 * 않는다. 비밀번호·2차 인증 비밀·복구 코드·토큰·쿠키·서명 키는 로그와 응답에 나오지 않는다.
 */
@Isolated
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.issuer.resources=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true", "quvi.agent.idp.client-id=quring-rp",
        "quvi.agent.idp.client-secret=rp-secret-7f3a", "quvi.agent.idp.name=Acme SSO"})
@AutoConfigureMockMvc
class QuringSignInTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PASSWORD = "pw-ada-7d1c9e";
    private static final String BO_PASSWORD = "pw-bo-41aa0f";
    private static final String BO_TOTP = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";
    private static final FakeIdp IDP = FakeIdp.start();

    @DynamicPropertySource
    static void idp(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.idp.issuer-uri", IDP::issuer);
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AtRestCipher cipher;
    @Autowired
    private PersonRuns personRuns;
    @Autowired
    private SigningKeys keys;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final List<String> secrets = new ArrayList<>();
    private Logger root;
    private Level before;

    @BeforeEach
    void seed() {
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        before = root.getLevel();
        // 운영자가 진단에 켜는 DEBUG 까지 본다. TRACE 는 framework 가 handler 인자를 통째로 찍는 덤프라 이 약속 밖이다.
        root.setLevel(Level.DEBUG);
        logs.start();
        root.addAppender(logs);
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role",
                "quvi_custom_role_member", "quvi_user_second_factor",
                "quvi_user_recovery_code", "quvi_login_session", "quring_user_idp_identity",
                "quvi_role_idp_mapping", "quring_mcp_oauth_grant", "quring_oauth_code_use",
                "quring_audit_log", "quvi_signup_code")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        GroupRows.clearUniverses(jdbc);
        GroupRows.universe(jdbc, 9);
        user("ada", "Ada", PASSWORD, 7L, false);
        role(901, "ada", "SL_EDITOR", "DIRECT");
        role(902, "ada", "UNIVERSE_ADMIN", "DIRECT");
        jdbc.update("INSERT INTO quvi_custom_role (custom_role_id, role_nm, created_by, created_at)"
                + " VALUES (11, 'Finance reviewers', 'root', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO quvi_custom_role_member (custom_role_member_id, custom_role_id, user_id,"
                + " granted_by, granted_at) VALUES (21, 11, 'ada', 'root', CURRENT_TIMESTAMP)");
        user("bo", "Bo", BO_PASSWORD, null, false);
        jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step,"
                + " created_at) VALUES ('bo', 'TOTP', ?, 'ACTIVE', 0, CURRENT_TIMESTAMP)", cipher.seal(BO_TOTP));
        secrets.addAll(List.of(PASSWORD, BO_PASSWORD, BO_TOTP, "rp-secret-7f3a"));
    }

    @AfterEach
    void release() {
        GroupRows.clearUniverses(jdbc);
        root.detachAppender(logs);
        root.setLevel(before);
        // 루트 로거라 같은 JVM 의 다른 스레드가 떼는 순간에도 줄을 보탤 수 있다 — 붙이는 쪽과 같은 잠금으로 사본을 뜬다.
        List<ILoggingEvent> logged;
        synchronized (logs) {
            logged = List.copyOf(logs.list);
        }
        // 이 시험이 다룬 비밀은 어느 로그 줄에도 없다.
        for (ILoggingEvent e : logged) {
            // 시험 틀이 시험의 설정 값(가짜 IdP 비밀 포함)을 그대로 찍는 줄은 제품의 로그가 아니다.
            if (e.getLoggerName().startsWith("org.springframework.test")
                    || e.getLoggerName().startsWith("org.springframework.boot.test")) {
                continue;
            }
            String line = e.getFormattedMessage() + (e.getThrowableProxy() == null ? ""
                    : " " + e.getThrowableProxy().getMessage());
            for (String secret : secrets) {
                assertThat(line).as("log line").doesNotContain(secret);
            }
        }
    }

    // ===== 비밀번호 =====

    @Test
    void aPasswordSignInEndsInATokenCarryingRolesCustomRolesAndUniverse() throws Exception {
        Cookie session = signIn("ada", PASSWORD);

        String token = browserToken(session);
        JsonNode claims = claims(token);
        assertThat(claims.path("iss").asText()).isEqualTo("https://quring.example");
        assertThat(claims.path("sub").asText()).isEqualTo("ada");
        assertThat(claims.path("aud").asText()).isEqualTo("https://quring.example");
        assertThat(texts(claims.path("quvi_roles"))).containsExactly("SL_EDITOR", "UNIVERSE_ADMIN");
        assertThat(texts(claims.path("quvi_custom_roles"))).containsExactly("11");
        assertThat(claims.path("quvi_custom_roles").get(0).isIntegralNumber()).isTrue();
        assertThat(claims.path("quvi_universe_id").asLong()).isEqualTo(7L);
        assertThat(header(token).path("typ").asText()).isEqualTo("at+jwt");
        assertThat(claims.has("act")).as("the person's own browser").isFalse();

        // 그 토큰이 quring 의 API 를 연다 — 신원 검증기가 자기 발급자의 토큰을 받는다.
        assertThat(mvc.perform(get("/api/settings").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mvc.perform(get("/api/settings").header(HttpHeaders.AUTHORIZATION, "Bearer " + token + "x"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void aWrongPasswordAndAnUnknownIdAreRefusedAlike() throws Exception {
        MockHttpServletResponse wrong = postJson("/api/auth/login", Map.of("loginId", "ada", "password", "nope-0000"));
        MockHttpServletResponse unknown = postJson("/api/auth/login", Map.of("loginId", "zed", "password", "nope-0000"));

        assertThat(wrong.getStatus()).isEqualTo(401);
        assertThat(unknown.getStatus()).isEqualTo(401);
        assertThat(body(wrong).path("code").asText()).isEqualTo(body(unknown).path("code").asText())
                .isEqualTo("auth.invalidCredentials");
        assertThat(wrong.getCookie(AuthCookies.LOGIN)).isNull();
    }

    @Test
    void anAccountThatMustChangeItsPasswordChangesItBeforeTheSessionOpens() throws Exception {
        user("cy", "Cy", "pw-cy-initial", null, true);
        JsonNode step = body(postJson("/api/auth/login", Map.of("loginId", "cy", "password", "pw-cy-initial")));
        assertThat(step.path("status").asText()).isEqualTo("changePassword");

        MockHttpServletResponse changed = postJson("/api/auth/password",
                Map.of("ticket", step.path("ticket").asText(), "password", "pw-cy-chosen-1"));

        assertThat(body(changed).path("status").asText()).isEqualTo("signedIn");
        assertThat(browserToken(changed.getCookie(AuthCookies.LOGIN))).isNotBlank();
        assertThat(postJson("/api/auth/login", Map.of("loginId", "cy", "password", "pw-cy-initial")).getStatus())
                .isEqualTo(401);
        secrets.addAll(List.of("pw-cy-initial", "pw-cy-chosen-1"));
    }

    @Test
    void aSignupCodeDecidesTheRolesAndUniverseAndItsLastUseGoesToOnePerson() throws Exception {
        jdbc.update("INSERT INTO quvi_signup_code (signup_code_id, code_hash, roles, universe_id, max_uses,"
                + " used_count, expires_at, created_by, created_at) VALUES (41, ?, 'AUDITOR,SYSTEM_ADMIN', 9, 1, 0,"
                + " DATEADD('DAY', 1, CURRENT_TIMESTAMP), 'root', CURRENT_TIMESTAMP)", sha256Hex("ABCDEFGHJKLMNPQRSTUV"));
        // 코드가 실은 Group 이 그 Universe 에 닿는다 — 코드로 선 계정은 그 Group 의 직접 구성원이 된다.
        long nine = GroupRows.group(jdbc, "Nine", 9L);
        jdbc.update("INSERT INTO quring_signup_code_group (signup_code_id, group_id) VALUES (41, ?)", nine);

        MockHttpServletResponse made = postJson("/api/auth/signup", Map.of("signupCode", "abcde-fghjk-lmnpq-rstuv",
                "loginId", "eve", "name", "Eve", "password", "pw-eve-0001"));
        assertThat(made.getStatus()).isEqualTo(204);
        JsonNode claims = claims(browserToken(signIn("eve", "pw-eve-0001")));
        assertThat(texts(claims.path("quvi_roles"))).as("a deployment-wide role never comes with a code")
                .containsExactly("AUDITOR");
        assertThat(claims.path("quvi_universe_id").asLong()).isEqualTo(9L);

        MockHttpServletResponse spent = postJson("/api/auth/signup", Map.of("signupCode", "ABCDEFGHJKLMNPQRSTUV",
                "loginId", "fay", "name", "Fay", "password", "pw-fay-0001"));
        assertThat(body(spent).path("code").asText()).isEqualTo("auth.signupUnavailable");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE user_id = 'fay'", Integer.class))
                .isZero();
        secrets.addAll(List.of("pw-eve-0001", "pw-fay-0001", "ABCDEFGHJKLMNPQRSTUV"));
    }

    // ===== 2차 인증 =====

    @Test
    void anAccountWithASecondFactorIsAskedForItAndACodeIsAcceptedOnlyOnce() throws Exception {
        JsonNode step = body(postJson("/api/auth/login", Map.of("loginId", "bo", "password", BO_PASSWORD)));
        assertThat(step.path("status").asText()).isEqualTo("secondFactor");
        String ticket = step.path("ticket").asText();

        assertThat(postJson("/api/auth/second-factor", Map.of("ticket", ticket, "code", "000000")).getStatus())
                .isEqualTo(401);
        String code = totp(BO_TOTP, System.currentTimeMillis() / 30_000);
        MockHttpServletResponse passed = postJson("/api/auth/second-factor", Map.of("ticket", ticket, "code", code));
        assertThat(body(passed).path("status").asText()).isEqualTo("signedIn");
        JsonNode bo = claims(browserToken(passed.getCookie(AuthCookies.LOGIN)));
        assertThat(bo.path("sub").asText()).isEqualTo("bo");
        // quvi-data 는 세 클레임이 모두 있어야 받는다 — 배정이 없는 사람은 null 로 싣는다.
        assertThat(bo.has("quvi_universe_id") && bo.path("quvi_universe_id").isNull()).isTrue();
        assertThat(bo.path("quvi_roles").isArray() && bo.path("quvi_custom_roles").isArray()).isTrue();

        MockHttpServletResponse replay = postJson("/api/auth/second-factor", Map.of("ticket", ticket, "code", code));
        assertThat(replay.getStatus()).as("the same code again").isEqualTo(401);
    }

    @Test
    void enrolmentGivesRecoveryCodesThatEachWorkOnce() throws Exception {
        jdbc.update("DELETE FROM quvi_user_second_factor WHERE user_id = 'bo'");
        // 등록하지 않은 사람은 로그인한 세션으로 등록을 시작한다.
        Cookie session = signIn("bo", BO_PASSWORD);
        JsonNode started = body(mvc.perform(post("/api/auth/second-factor/enroll").cookie(session)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse());
        String ticket = started.path("ticket").asText();
        String secret = started.path("secret").asText();
        secrets.add(secret);
        assertThat(started.path("otpauthUri").asText()).startsWith("otpauth://totp/QUVI:").contains("&issuer=QUVI&");
        JsonNode done = body(postJson("/api/auth/second-factor/enroll/confirm",
                Map.of("ticket", ticket, "code", totp(secret, System.currentTimeMillis() / 30_000))));
        List<String> recovery = texts(done.path("recoveryCodes"));
        secrets.addAll(recovery);
        assertThat(recovery).hasSize(10);
        assertThat(jdbc.queryForObject("SELECT secret_enc FROM quvi_user_second_factor WHERE user_id = 'bo'",
                String.class)).startsWith(AtRestCipher.MARKER).doesNotContain(secret);

        JsonNode again = body(postJson("/api/auth/login", Map.of("loginId", "bo", "password", BO_PASSWORD)));
        assertThat(again.path("status").asText()).isEqualTo("secondFactor");
        String next = again.path("ticket").asText();
        assertThat(body(postJson("/api/auth/second-factor", Map.of("ticket", next, "code", recovery.get(0))))
                .path("status").asText()).isEqualTo("signedIn");
        assertThat(postJson("/api/auth/second-factor", Map.of("ticket", next, "code", recovery.get(0))).getStatus())
                .as("a recovery code works once").isEqualTo(401);
    }

    // ===== 비활성 계정 =====

    @Test
    void anAccountThatIsNoLongerActiveGetsNoTokenFromItsSessionNorForARunWithoutIt() throws Exception {
        Cookie session = signIn("ada", PASSWORD);
        assertThat(personRuns.startRun("ada")).isTrue();

        jdbc.update("UPDATE quvi_user SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = 'ada'");

        MockHttpServletResponse refused = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(refused.getStatus()).isEqualTo(403);
        assertThat(body(refused).path("code").asText()).isEqualTo("auth.accountUnavailable");
        assertThat(refused.getCookie(AuthCookies.LOGIN).getMaxAge()).isZero();
        // 사람 없이 도는 실행도 같다 — 시작할 때 계정을 다시 보고 시작하지 않는다.
        assertThat(personRuns.startRun("ada")).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE actor = 'ada'"
                + " AND verb = 'TOKEN_REFUSED' AND allowed = 0", Integer.class)).isGreaterThanOrEqualTo(2);
        assertThat(postJson("/api/auth/login", Map.of("loginId", "ada", "password", PASSWORD)).getStatus())
                .isEqualTo(403);
    }

    @Test
    void aBrowserTokenIsForTheQuringAndCarriesTheAccountAsItIsWhenItIsMinted() throws Exception {
        Cookie session = signIn("ada", PASSWORD);
        String first = browserToken(session);
        assertThat(claims(first).path("aud").asText()).isEqualTo("https://quring.example");
        assertThat(texts(claims(first).path("quvi_roles"))).contains("UNIVERSE_ADMIN");
        assertThat(claims(first).has("act")).as("who calls is the token's client").isFalse();

        jdbc.update("DELETE FROM quvi_user_role WHERE user_id = 'ada' AND role_cd = 'UNIVERSE_ADMIN'");
        String next = browserToken(session);

        assertThat(texts(claims(next).path("quvi_roles"))).containsExactly("SL_EDITOR");
    }

    // ===== IdP =====

    @Test
    void anIdentityProviderSignInBindsByVerifiedEmailOnceThenBySubjectAndMapsRoles() throws Exception {
        user("dana@example.com", "Dana", "pw-dana-unused", null, false);
        jdbc.update("INSERT INTO quvi_role_idp_mapping (role_idp_mapping_id, role_cd, attr_name, attr_value,"
                + " created_by, created_at) VALUES (31, 'AUDITOR', 'groups', 'auditors', 'root', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO quvi_role_idp_mapping (role_idp_mapping_id, role_cd, attr_name, attr_value,"
                + " created_by, created_at) VALUES (32, 'SYSTEM_ADMIN', 'groups', 'auditors', 'root', CURRENT_TIMESTAMP)");
        assertThat(body(mvc.perform(get("/api/auth/options")).andReturn().getResponse())
                .path("idpName").asText()).isEqualTo("Acme SSO");

        Cookie first = idpSignIn("sub-dana", "Dana@Example.com", List.of("auditors"));
        JsonNode claims = claims(browserToken(first));
        assertThat(claims.path("sub").asText()).isEqualTo("dana@example.com");
        assertThat(texts(claims.path("quvi_roles"))).as("a deployment-wide role never comes from a mapping")
                .containsExactly("AUDITOR");

        // 묶인 뒤로는 email 을 보지 않는다 — IdP 쪽 email 이 바뀌어도 같은 계정이다.
        Cookie second = idpSignIn("sub-dana", "renamed@example.com", List.of());
        JsonNode again = claims(browserToken(second));
        assertThat(again.path("sub").asText()).isEqualTo("dana@example.com");
        assertThat(texts(again.path("quvi_roles"))).as("a value that disappears takes its role away").isEmpty();

        // 같은 IdP 의 다른 사람이 그 email 을 내밀어도 이미 묶인 계정을 가져가지 못한다.
        MockHttpServletResponse taken = idpCallback("sub-mallory", "dana@example.com", List.of());
        assertThat(taken.getRedirectedUrl()).startsWith("/login?error=auth.idpFailed");
        assertThat(taken.getCookie(AuthCookies.LOGIN)).isNull();
    }

    @Test
    void aCallbackWhoseStateIsNotTheBrowsersIsRefused() throws Exception {
        MockHttpServletResponse start = mvc.perform(get("/api/auth/idp/start")).andReturn().getResponse();
        Cookie state = start.getCookie(AuthCookies.IDP_STATE);
        IDP.next("sub-x", "x@example.com", List.of(), query(start.getRedirectedUrl()).get("nonce"));

        MockHttpServletResponse forged = mvc.perform(get("/api/auth/idp/callback").cookie(state)
                .param("code", "idp-code").param("state", "someone-elses")).andReturn().getResponse();

        assertThat(forged.getRedirectedUrl()).startsWith("/login?error=");
        assertThat(forged.getCookie(AuthCookies.LOGIN)).isNull();
    }

    // ===== OAuth 클라이언트 =====

    @Test
    void anMcpClientGetsATokenOnlyThroughConsentAndARefreshWorksOnce() throws Exception {
        JsonNode registered = body(mvc.perform(post("/oauth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"client_name\":\"Desk client\",\"redirect_uris\":[\"http://127.0.0.1:7777/cb\"]}"))
                .andReturn().getResponse());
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

        assertThat(mvc.perform(post("/api/oauth/authorize/decision").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("approve", true, "params", params))))
                .andReturn().getResponse().getStatus()).as("not signed in").isEqualTo(401);

        Cookie session = signIn("ada", PASSWORD);
        String location = body(mvc.perform(post("/api/oauth/authorize/decision").cookie(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("approve", true, "params", params))))
                .andReturn().getResponse()).path("location").asText();
        Map<String, String> back = query(location);
        assertThat(back.get("state")).isEqualTo("st-1");
        assertThat(back.get("iss")).isEqualTo("https://quring.example");

        Map<String, String> exchange = Map.of("grant_type", "authorization_code", "code", back.get("code"),
                "client_id", clientId, "redirect_uri", "http://127.0.0.1:7777/cb", "code_verifier", verifier);
        JsonNode tokens = body(form("/oauth/token", exchange));
        String access = tokens.path("access_token").asText();
        String refresh = tokens.path("refresh_token").asText();
        secrets.addAll(List.of(back.get("code"), access, refresh));
        assertThat(claims(access).path("aud").asText()).isEqualTo("https://data.example/mcp/data");
        assertThat(claims(access).path("client_id").asText()).isEqualTo(clientId);
        assertThat(claims(access).has("act")).as("the token's client_id names who calls").isFalse();
        assertThat(form("/oauth/token", exchange).getStatus()).as("a code works once").isEqualTo(400);

        Map<String, String> refreshForm = Map.of("grant_type", "refresh_token", "refresh_token", refresh,
                "client_id", clientId);
        JsonNode rotated = body(form("/oauth/token", refreshForm));
        assertThat(rotated.path("refresh_token").asText()).isNotEqualTo(refresh);
        secrets.add(rotated.path("refresh_token").asText());
        assertThat(form("/oauth/token", refreshForm).getStatus()).as("an old refresh again").isEqualTo(400);
        assertThat(form("/oauth/token", Map.of("grant_type", "refresh_token", "refresh_token",
                rotated.path("refresh_token").asText(), "client_id", clientId)).getStatus())
                .as("its grant was revoked when the old one came back").isEqualTo(400);
    }

    @Test
    void codesOfASignInThatHasEndedOpenNeitherAGrantNorAnAppSession() throws Exception {
        String clientId = body(mvc.perform(post("/oauth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"client_name\":\"Desk client\",\"redirect_uris\":[\"http://127.0.0.1:7777/cb\"]}"))
                .andReturn().getResponse()).path("client_id").asText();
        String verifier = "verifier-0123456789-0123456789-0123456789-abc";
        String challenge = OAuthServer.challengeS256(verifier);
        Cookie session = signIn("ada", PASSWORD);
        String token = "Bearer " + browserToken(session);
        String location = body(mvc.perform(post("/api/oauth/authorize/decision").cookie(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("approve", true, "params", Map.of("response_type", "code",
                        "client_id", clientId, "redirect_uri", "http://127.0.0.1:7777/cb", "code_challenge", challenge,
                        "code_challenge_method", "S256")))))
                .andReturn().getResponse()).path("location").asText();
        String oauthCode = query(location).get("code");
        String appCode = body(loginCode(session, token, challenge)).path("code").asText();
        assertThat(oauthCode).isNotBlank();
        assertThat(appCode).isNotBlank();
        secrets.addAll(List.of(oauthCode, appCode));

        sessions.endAll("ada", LoginSessions.ALLOWED_EMAIL_REMOVED);

        assertThat(mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, token)).andReturn().getResponse()
                .getStatus()).as("the access token ends with its sign-in").isEqualTo(401);
        assertThat(loginCode(session, token, challenge).getStatus()).as("and gets no new code").isEqualTo(401);
        assertThat(postJson("/native/session", Map.of("code", appCode, "verifier", verifier)).getStatus()).isEqualTo(400);
        assertThat(form("/oauth/token", Map.of("grant_type", "authorization_code", "code", oauthCode, "client_id", clientId,
                "redirect_uri", "http://127.0.0.1:7777/cb", "code_verifier", verifier)).getStatus()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_login_session", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_mcp_oauth_grant", Integer.class)).isZero();
    }

    private MockHttpServletResponse loginCode(Cookie session, String token, String challenge) throws Exception {
        return mvc.perform(post("/api/native/login-code").cookie(session).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(Map.of("challenge", challenge))))
                .andReturn().getResponse();
    }

    // ===== 비밀 =====

    @Test
    void signingKeysAndDeploymentSecretsAreStoredSealedAndTheJwksHoldsOnlyPublicParts() throws Exception {
        signIn("ada", PASSWORD);
        String kid = keys.rotate();

        JsonNode jwks = JSON.readTree(mvc.perform(get("/oauth/jwks")).andReturn().getResponse().getContentAsString());
        assertThat(jwks.path("keys").size()).as("the retired key stays until its tokens expire").isGreaterThan(1);
        for (JsonNode k : jwks.path("keys")) {
            assertThat(k.has("d") || k.has("p") || k.has("q") || k.has("dp") || k.has("dq") || k.has("qi")).isFalse();
        }
        for (String sealed : jdbc.queryForList("SELECT private_key_enc FROM quring_signing_key", String.class)) {
            assertThat(sealed).startsWith(AtRestCipher.MARKER);
            secrets.add(cipher.open(sealed));
        }
        for (String sealed : jdbc.queryForList("SELECT secret_value FROM quring_deployment_secret",
                String.class)) {
            assertThat(sealed).startsWith(AtRestCipher.MARKER);
            secrets.add(cipher.open(sealed));
        }
        assertThat(header(browserToken(signIn("ada", PASSWORD))).path("kid").asText()).isEqualTo(kid);
        JsonNode metadata = body(mvc.perform(get("/.well-known/openid-configuration")).andReturn().getResponse());
        assertThat(metadata.path("jwks_uri").asText()).isEqualTo("https://quring.example/oauth/jwks");
        assertThat(metadata.toString()).doesNotContain("private");
    }

    @Test
    void responsesOfTheSignInStepsCarryNoSessionCookieValueNorPassword() throws Exception {
        MockHttpServletResponse signed = postJson("/api/auth/login", Map.of("loginId", "ada", "password", PASSWORD));
        String cookie = signed.getCookie(AuthCookies.LOGIN).getValue();
        secrets.add(cookie);
        assertThat(signed.getContentAsString()).doesNotContain(cookie).doesNotContain(PASSWORD);
        assertThat(signed.getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly").contains("SameSite=Lax");
        MockHttpServletResponse token = mvc.perform(post("/api/auth/token").cookie(signed.getCookie(AuthCookies.LOGIN)))
                .andReturn().getResponse();
        secrets.add(body(token).path("accessToken").asText());
        assertThat(token.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
    }

    // ===== 돕는 것 =====

    private void user(String id, String name, String password, Long universe, boolean mustChange) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, ?, ?, 0, 0)", id, hasher.hash(password),
                name, universe, mustChange ? 1 : 0);
        // 사람은 Group 을 거쳐 Universe 에 닿는다.
        if (universe != null) {
            GroupRows.reach(jdbc, id, universe);
        }
    }

    private void role(long id, String user, String role, String source) {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, ?, 'root', CURRENT_TIMESTAMP)", id, user, role, source);
    }

    private Cookie signIn(String id, String password) throws Exception {
        MockHttpServletResponse r = postJson("/api/auth/login", Map.of("loginId", id, "password", password));
        assertThat(body(r).path("status").asText()).isEqualTo("signedIn");
        Cookie c = r.getCookie(AuthCookies.LOGIN);
        secrets.add(c.getValue());
        return c;
    }

    private String browserToken(Cookie session) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        String token = body(r).path("accessToken").asText();
        secrets.add(token);
        return token;
    }

    private Cookie idpSignIn(String sub, String email, List<String> groups) throws Exception {
        MockHttpServletResponse done = idpCallback(sub, email, groups);
        assertThat(done.getRedirectedUrl()).isEqualTo("/c");
        Cookie c = done.getCookie(AuthCookies.LOGIN);
        secrets.add(c.getValue());
        return c;
    }

    private MockHttpServletResponse idpCallback(String sub, String email, List<String> groups) throws Exception {
        MockHttpServletResponse start = mvc.perform(get("/api/auth/idp/start").param("returnTo", "/c"))
                .andReturn().getResponse();
        Map<String, String> q = query(start.getRedirectedUrl());
        assertThat(q.get("client_id")).isEqualTo("quring-rp");
        assertThat(q.get("code_challenge_method")).isEqualTo("S256");
        IDP.next(sub, email, groups, q.get("nonce"));
        return mvc.perform(get("/api/auth/idp/callback").cookie(start.getCookie(AuthCookies.IDP_STATE))
                .param("code", "idp-code").param("state", q.get("state"))).andReturn().getResponse();
    }

    private MockHttpServletResponse postJson(String path, Map<String, ?> body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse form(String path, Map<String, String> fields) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_FORM_URLENCODED);
        fields.forEach(request::param);
        return mvc.perform(request).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    private static JsonNode claims(String jwt) throws IOException {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static JsonNode header(String jwt) throws IOException {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[0]));
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    private static Map<String, String> query(String url) {
        Map<String, String> out = new LinkedHashMap<>();
        String q = URI.create(url).getRawQuery();
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            out.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static String sha256Hex(String s) throws Exception {
        return java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    static String totp(String base32, long step) throws Exception {
        String s = base32.toUpperCase();
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (char c : s.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                raw.write((buffer >> (bits - 8)) & 0xFF);
                bits -= 8;
            }
        }
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(raw.toByteArray(), "HmacSHA1"));
        byte[] counter = new byte[8];
        for (int i = 7; i >= 0; i--) {
            counter[i] = (byte) (step & 0xFF);
            step >>= 8;
        }
        byte[] hash = mac.doFinal(counter);
        int o = hash[hash.length - 1] & 0x0F;
        int bin = ((hash[o] & 0x7F) << 24) | ((hash[o + 1] & 0xFF) << 16) | ((hash[o + 2] & 0xFF) << 8)
                | (hash[o + 3] & 0xFF);
        return String.format("%06d", bin % 1_000_000);
    }

    /** OIDC IdP 의 흉내 — discovery·JWKS·토큰 엔드포인트. 다음 로그인의 사람을 {@link #next} 로 정한다. */
    static final class FakeIdp {
        private final HttpServer server;
        private final KeyPair key;
        private volatile Map<String, Object> nextClaims = Map.of();

        private FakeIdp(HttpServer server, KeyPair key) {
            this.server = server;
            this.key = key;
        }

        static FakeIdp start() {
            try {
                KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
                g.initialize(2048);
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                FakeIdp idp = new FakeIdp(server, g.generateKeyPair());
                server.createContext("/realm/.well-known/openid-configuration", ex -> idp.json(ex,
                        Map.of("issuer", idp.issuer(), "authorization_endpoint", idp.issuer() + "/auth",
                                "token_endpoint", idp.issuer() + "/token", "jwks_uri", idp.issuer() + "/jwks")));
                server.createContext("/realm/jwks", ex -> {
                    RSAPublicKey pub = (RSAPublicKey) idp.key.getPublic();
                    idp.json(ex, Map.of("keys", List.of(Map.of("kty", "RSA", "kid", "idp-1", "use", "sig",
                            "n", b64(unsigned(pub.getModulus().toByteArray())),
                            "e", b64(pub.getPublicExponent().toByteArray())))));
                });
                server.createContext("/realm/token", ex -> {
                    String form = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String auth = ex.getRequestHeaders().getFirst("Authorization");
                    String expected = "Basic " + Base64.getEncoder().encodeToString(
                            "quring-rp:rp-secret-7f3a".getBytes(StandardCharsets.UTF_8));
                    if (!form.contains("code=idp-code") || !form.contains("code_verifier=") || !expected.equals(auth)) {
                        ex.sendResponseHeaders(400, -1);
                        ex.close();
                        return;
                    }
                    idp.json(ex, Map.of("id_token", idp.idToken(), "access_token", "idp-access", "token_type", "Bearer"));
                });
                server.start();
                return idp;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        String issuer() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/realm";
        }

        void next(String sub, String email, List<String> groups, String nonce) {
            long now = System.currentTimeMillis() / 1000;
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("iss", issuer());
            c.put("sub", sub);
            c.put("aud", "quring-rp");
            c.put("iat", now);
            c.put("exp", now + 300);
            c.put("nonce", nonce);
            c.put("email", email);
            c.put("email_verified", true);
            c.put("name", sub);
            c.put("groups", groups);
            nextClaims = c;
        }

        /** 다음 ID token 의 claim 하나를 바꾼다 — {@link #next} 뒤에 부른다. */
        void claim(String name, Object value) {
            Map<String, Object> c = new LinkedHashMap<>(nextClaims);
            c.put(name, value);
            nextClaims = c;
        }

        private String idToken() {
            try {
                String head = b64("{\"alg\":\"RS256\",\"kid\":\"idp-1\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
                String payload = b64(JSON.writeValueAsBytes(nextClaims));
                Signature s = Signature.getInstance("SHA256withRSA");
                s.initSign(key.getPrivate());
                s.update((head + "." + payload).getBytes(StandardCharsets.US_ASCII));
                return head + "." + payload + "." + b64(s.sign());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        private void json(com.sun.net.httpserver.HttpExchange ex, Object body) throws IOException {
            byte[] bytes = JSON.writeValueAsBytes(body);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        }

        private static byte[] unsigned(byte[] raw) {
            return raw.length > 1 && raw[0] == 0 ? java.util.Arrays.copyOfRange(raw, 1, raw.length) : raw;
        }

        private static String b64(byte[] b) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        }
    }
}
