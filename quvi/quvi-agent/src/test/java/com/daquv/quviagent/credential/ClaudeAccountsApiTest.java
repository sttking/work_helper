package com.daquv.quviagent.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.daquv.quviagent.account.PasswordHasher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — only a System Admin reads or changes the orchestrator accounts and a refused try is recorded; an account's
 * long-lived token is kept sealed and is in no response, audit line or listing; a change is recorded as who did what to
 * which account; and where the deployment has no container the screen is told why the pool does not stand.
 *
 * Rule: AGH-C12, AGH-I32, AGH-I33
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@AutoConfigureMockMvc
class ClaudeAccountsApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-accounts-9e13a7";
    private static final String PATH = "/api/admin/claude-accounts";
    private static final String LOGIN_COOKIE = "quvi_login";
    private static final String SECRET = "sk-ant-oat01-secret-token-value";
    private static final Path ROOT = tempRoot();

    @DynamicPropertySource
    static void root(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.credentials.pool.root", ROOT::toString);
    }

    private static Path tempRoot() {
        try {
            return Files.createTempDirectory("claude-pool-root");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quvi_user_second_factor", "quvi_user_recovery_code", "quvi_login_session", "quring_mcp_oauth_grant",
                "quring_audit_log", "quring_claude_account")) {
            jdbc.update("DELETE FROM " + t);
        }
        user("root", "SYSTEM_ADMIN", 1);
        user("acc", "ACCESS_ADMIN", 2);
    }

    @Test
    void onlyASystemAdminReadsOrChangesTheAccountsAndARefusedTryIsRecorded() throws Exception {
        String acc = token("acc");

        assertThat(call("GET", PATH, null, null).getStatus()).isEqualTo(401);
        assertThat(call("GET", PATH, acc, null).getStatus()).isEqualTo(403);
        assertThat(call("POST", PATH, acc, Map.of("name", "a")).getStatus()).isEqualTo(403);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_claude_account", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'acc' AND allowed = 0", String.class)).hasSize(2);
    }

    @Test
    void aTokenIsKeptSealedAndIsInNoResponseOrAuditLine() throws Exception {
        String root = token("root");

        MockHttpServletResponse added = call("POST", PATH, root, Map.of("name", "team-a", "token", SECRET));
        assertThat(added.getStatus()).isEqualTo(200);
        JsonNode account = body(added).path("accounts").get(0);
        assertThat(account.path("name").asText()).isEqualTo("team-a");
        assertThat(account.path("signIn").asText()).isEqualTo("TOKEN");

        assertThat(call("GET", PATH, root, null).getContentAsString()).doesNotContain(SECRET);
        assertThat(added.getContentAsString()).doesNotContain(SECRET);
        String stored = jdbc.queryForObject("SELECT token_sealed FROM quring_claude_account WHERE name = 'team-a'",
                String.class);
        assertThat(stored).startsWith("QVS2:").doesNotContain(SECRET);
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'SETTING_CHANGED' AND actor = 'root' AND allowed = 1", String.class))
                .containsExactly("claude-account:team-a add");
        assertThat(jdbc.queryForList("SELECT target || reason FROM quring_audit_log", String.class))
                .noneMatch(line -> line.contains(SECRET));
        assertThat(Files.isDirectory(ROOT.resolve(".claude-team-a"))).as("the account's directory is made").isTrue();
    }

    @Test
    void anAccountWithoutATokenOrALoginIsSignedOutAndAFileLoginMakesItSignedIn() throws Exception {
        String root = token("root");
        call("POST", PATH, root, Map.of("name", "plain"));
        assertThat(account(root, "plain").path("signIn").asText()).isEqualTo("SIGNED_OUT");

        Files.writeString(ROOT.resolve(".claude-plain").resolve(".credentials.json"), "{}");
        assertThat(account(root, "plain").path("signIn").asText()).isEqualTo("LOGIN");
    }

    @Test
    void aNameThatCouldBeAPathOrIsTakenIsRefused() throws Exception {
        String root = token("root");
        assertThat(call("POST", PATH, root, Map.of("name", "../escape")).getStatus()).isEqualTo(400);
        assertThat(call("POST", PATH, root, Map.of("name", "Upper")).getStatus()).isEqualTo(400);
        assertThat(call("POST", PATH, root, Map.of("name", "dup")).getStatus()).isEqualTo(200);
        MockHttpServletResponse again = call("POST", PATH, root, Map.of("name", "dup"));
        assertThat(again.getStatus()).isEqualTo(409);
        assertThat(body(again).path("code").asText()).isEqualTo("claudeAccount.exists");
        assertThat(call("POST", PATH + "/nope/pause", root, Map.of()).getStatus()).isEqualTo(404);
    }

    @Test
    void pausingAndResumingAndRemovingAreReadBackFromTheList() throws Exception {
        String root = token("root");
        call("POST", PATH, root, Map.of("name", "a", "token", SECRET));
        call("POST", PATH, root, Map.of("name", "b", "token", SECRET));

        assertThat(account(call("POST", PATH + "/a/pause", root, Map.of()), "a").path("paused").asBoolean()).isTrue();
        assertThat(account(call("POST", PATH + "/a/resume", root, Map.of()), "a").path("paused").asBoolean()).isFalse();
        JsonNode left = body(call("POST", PATH + "/a/delete", root, Map.of()));
        assertThat(left.path("accounts")).hasSize(1);
        assertThat(left.path("accounts").get(0).path("name").asText()).isEqualTo("b");
        assertThat(Files.isDirectory(ROOT.resolve(".claude-a"))).as("a removed account's directory stays").isTrue();
    }

    @Test
    void whereTheDeploymentHasNoContainerTheScreenIsToldWhyThePoolDoesNotStand() throws Exception {
        JsonNode pool = body(call("GET", PATH, token("root"), null)).path("pool");
        assertThat(pool.path("active").asBoolean()).isFalse();
        assertThat(pool.path("why").asText()).isEqualTo("SANDBOX_NONE");
        assertThat(pool.path("sandboxTier").asText()).isEqualTo("none");
        assertThat(pool.path("rootSet").asBoolean()).isTrue();
    }

    @Test
    void aCodexPoolIsManagedOnItsOwnPathAndRefusesATokenAndAnUnknownOrchestrator() throws Exception {
        String root = token("root");
        String codex = "/api/admin/codex-accounts";

        assertThat(call("POST", codex, root, Map.of("name", "cx", "token", SECRET)).getStatus()).isEqualTo(400);
        assertThat(call("POST", codex, root, Map.of("name", "cx")).getStatus()).isEqualTo(200);
        assertThat(body(call("GET", codex, root, null)).path("accounts")).hasSize(1);
        assertThat(body(call("GET", PATH, root, null)).path("accounts")).as("the other pool does not list it").isEmpty();
        assertThat(Files.isDirectory(ROOT.resolve(".codex-cx"))).isTrue();
        assertThat(call("POST", PATH + "/cx/pause", root, Map.of()).getStatus()).as("not through the other pool").isEqualTo(404);
        assertThat(call("GET", "/api/admin/gemini-accounts", root, null).getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'SETTING_CHANGED' AND actor = 'root'", String.class)).containsExactly("codex-account:cx add");
    }

    // ===== 돕는 것 =====

    private JsonNode account(String root, String name) throws Exception {
        return account(call("GET", PATH, root, null), name);
    }

    private static JsonNode account(MockHttpServletResponse response, String name) throws Exception {
        for (JsonNode a : body(response).path("accounts")) {
            if (a.path("name").asText().equals(name)) {
                return a;
            }
        }
        throw new AssertionError("no account " + name);
    }

    private void user(String id, String role, long roleId) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, NULL, 0, 0, 0)", id, hasher.hash(PW), id);
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'root', CURRENT_TIMESTAMP)", roleId, id, role);
    }

    private String token(String id) throws Exception {
        MockHttpServletResponse login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId", id, "password", PW)))).andReturn().getResponse();
        assertThat(body(login).path("status").asText()).isEqualTo("signedIn");
        Cookie session = login.getCookie(LOGIN_COOKIE);
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return body(r).path("accessToken").asText();
    }

    private MockHttpServletResponse call(String method, String path, String token, Map<String, ?> body)
            throws Exception {
        MockHttpServletRequestBuilder request = method.equals("GET") ? get(path) : post(path)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }
}
