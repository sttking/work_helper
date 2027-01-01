package com.daquv.quviagent.settings;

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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — only a System Admin (or a holder of the setting's Permission) reads or changes what the deployment searches the web with, a refused try is recorded,
 * and a change is recorded as who set which backend and is the choice the next turn reads (off included). The floors of the chat-screen spots are held the same way, one
 * Universe at a time: System Admin only, a refused try recorded, a change recorded as who set which floor of which spot in
 * which Universe, and a floor, spot or Universe this build does not know refused.
 *
 * The conversation retention period is held the same way, and a deployment value is the period until an operator saves one.
 *
 * Rule: WS-I2, WS-I4, CW-I20, TR-C5
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data"})
@AutoConfigureMockMvc
class DeploymentSettingsApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-settings-7c41d2";
    private static final String PATH = "/api/admin/settings/web-search";
    private static final String SURFACES_PATH = "/api/admin/settings/chat-surfaces";
    private static final String RETENTION_PATH = "/api/admin/settings/conversation-retention";
    private static final String LOGIN_COOKIE = "quvi_login";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private WebSearchSettings webSearchSettings;
    @Autowired
    private ChatSurfaceFloors chatSurfaceFloors;
    @Autowired
    private ConversationRetentionSettings conversationRetention;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role",
                "quvi_custom_role_member", "quvi_user_second_factor",
                "quvi_user_recovery_code", "quvi_login_session", "quring_mcp_oauth_grant",
                "quring_audit_log", "quring_deployment_setting")) {
            jdbc.update("DELETE FROM " + t);
        }
        user("root", "SYSTEM_ADMIN", 1);
        user("acc", "ACCESS_ADMIN", 2);
    }

    @Test
    void onlyASystemAdminReadsOrChangesItAndARefusedTryIsRecorded() throws Exception {
        String acc = token("acc");
        webSearchSettings.change("seed", new WebSearchSettings.Patch("claude", null, null));

        assertThat(call("GET", PATH, null, null).getStatus()).isEqualTo(401);
        assertThat(call("GET", PATH, acc, null).getStatus()).isEqualTo(403);
        assertThat(call("POST", PATH, acc, Map.of("backend", "openai")).getStatus()).isEqualTo(403);

        assertThat(webSearchSettings.get().backend()).as("a refused try changes nothing").isEqualTo("claude");
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'acc' AND allowed = 0", String.class)).containsExactly(
                SettingPermissions.WEB_SEARCH_CONFIGURE, SettingPermissions.WEB_SEARCH_CONFIGURE);
    }

    @Test
    void untilSomeoneChoosesWebSearchIsOffAndAChoiceStands() throws Exception {
        String root = token("root");

        JsonNode start = body(call("GET", PATH, root, null));
        assertThat(start.has("backend")).as("nothing chosen is off, whatever the environment says").isFalse();
        assertThat(webSearchSettings.get().backend()).isNull();

        JsonNode mcp = body(call("POST", PATH, root,
                Map.of("backend", "mcp", "mcpTool", "search", "model", "")));
        assertThat(mcp.path("backend").asText()).isEqualTo("mcp");
        assertThat(mcp.path("mcpTool").asText()).isEqualTo("search");
        assertThat(mcp.has("model")).as("a blank clears the model").isFalse();
        assertThat(webSearchSettings.get()).extracting("backend", "model", "mcpTool")
                .containsExactly("mcp", null, "search");

        assertThat(call("POST", PATH, root, Map.of("backend", "")).getStatus()).isEqualTo(200);
        assertThat(webSearchSettings.get().backend()).as("off is a choice").isNull();
        assertThat(body(call("GET", PATH, root, null)).has("backend")).isFalse();
    }

    @Test
    void aBackendThisBuildDoesNotKnowIsRefusedAndAChangeIsRecordedWithoutItsValues() throws Exception {
        String root = token("root");
        webSearchSettings.change("seed", new WebSearchSettings.Patch("claude", null, null));

        MockHttpServletResponse bad = call("POST", PATH, root, Map.of("backend", "bing"));
        assertThat(bad.getStatus()).isEqualTo(400);
        assertThat(body(bad).path("code").asText()).isEqualTo("setting.invalidValue");
        assertThat(webSearchSettings.get().backend()).isEqualTo("claude");

        assertThat(call("POST", PATH, root, Map.of("backend", "openai", "model", "secret-looking-model")).getStatus())
                .isEqualTo(200);
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'SETTING_CHANGED' AND actor = 'root' AND allowed = 1", String.class))
                .containsExactly("setting:web-search openai");
    }

    @Test
    void theChatSurfaceFloorsAreAnAdminSettingPerUniverseThatStartAtTheOldScreenAndRefuseAnUnknownLevelSpotOrUniverse()
            throws Exception {
        String root = token("root");
        String acc = token("acc");
        GroupRows.clear(jdbc);
        GroupRows.group(jdbc, "Sales", 7L);

        assertThat(call("GET", SURFACES_PATH, null, null).getStatus()).isEqualTo(401);
        assertThat(call("GET", SURFACES_PATH, acc, null).getStatus()).isEqualTo(403);
        assertThat(call("POST", SURFACES_PATH, acc, change(7, "sqlEditor", "NONE")).getStatus()).isEqualTo(403);
        assertThat(chatSurfaceFloors.floor(7L, ChatSurface.SQL_EDITOR)).as("a refused try changes nothing")
                .isEqualTo(ChatUiFloor.UNIVERSE_ADMIN);

        JsonNode start = body(call("GET", SURFACES_PATH + "?universeId=7", root, null));
        assertThat(start.path("universeId").asLong()).isEqualTo(7L);
        assertThat(JSON.convertValue(start.path("universeIds"), List.class)).containsExactly(0, 7);
        assertThat(JSON.convertValue(start.path("floors"), Map.class)).isEqualTo(Map.of("sqlEditor", "UNIVERSE_ADMIN",
                "sqlSteps", "UNIVERSE_ADMIN", "resultExport", "UNIVERSE_ADMIN", "imageAttachment", "EVERYONE"));
        assertThat(start.path("deploymentOpen").asBoolean()).isTrue();
        assertThat(JSON.convertValue(start.path("choices"), List.class))
                .containsExactly("NONE", "SYSTEM_ADMIN", "UNIVERSE_ADMIN", "ANY_ROLE", "EVERYONE");

        JsonNode changed = body(call("POST", SURFACES_PATH, root, change(7, "imageAttachment", "universe_admin")));
        assertThat(changed.path("floors").path("imageAttachment").asText()).isEqualTo("UNIVERSE_ADMIN");
        assertThat(chatSurfaceFloors.floor(7L, ChatSurface.IMAGE_ATTACHMENT)).isEqualTo(ChatUiFloor.UNIVERSE_ADMIN);
        assertThat(chatSurfaceFloors.floor(0L, ChatSurface.IMAGE_ATTACHMENT)).as("another Universe is left alone")
                .isEqualTo(ChatUiFloor.EVERYONE);
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'SETTING_CHANGED' AND actor = 'root' AND allowed = 1", String.class))
                .containsExactly("setting:chat-surface:imageAttachment:7 UNIVERSE_ADMIN");

        for (Map<String, Object> bad : List.of(change(7, "imageAttachment", "admins"), change(7, "reportPptx", "NONE"),
                change(99, "imageAttachment", "NONE"))) {
            MockHttpServletResponse refused = call("POST", SURFACES_PATH, root, bad);
            assertThat(refused.getStatus()).as(bad.toString()).isEqualTo(400);
            assertThat(body(refused).path("code").asText()).isEqualTo("setting.invalidValue");
        }
        assertThat(chatSurfaceFloors.floor(7L, ChatSurface.IMAGE_ATTACHMENT)).isEqualTo(ChatUiFloor.UNIVERSE_ADMIN);
    }

    private static Map<String, Object> change(long universe, String surface, String floor) {
        return Map.of("universeId", universe, "surface", surface, "floor", floor);
    }

    @Test
    void theConversationRetentionPeriodIsAnAdminSettingThatStartsAtTheDeploymentsValueAndIsRecordedByItsNumberOnly()
            throws Exception {
        String root = token("root");
        String acc = token("acc");

        assertThat(call("GET", RETENTION_PATH, null, null).getStatus()).isEqualTo(401);
        assertThat(call("GET", RETENTION_PATH, acc, null).getStatus()).isEqualTo(403);
        assertThat(call("POST", RETENTION_PATH, acc, Map.of("days", 30)).getStatus()).isEqualTo(403);

        JsonNode start = body(call("GET", RETENTION_PATH, root, null));
        assertThat(start.path("days").asInt()).as("nothing is deleted until a period is set").isZero();
        assertThat(start.path("deploymentDefault").asInt()).isZero();
        assertThat(start.path("stored").asBoolean()).isFalse();

        JsonNode saved = body(call("POST", RETENTION_PATH, root, Map.of("days", 90)));
        assertThat(saved.path("days").asInt()).isEqualTo(90);
        assertThat(saved.path("stored").asBoolean()).isTrue();
        assertThat(conversationRetention.days()).isEqualTo(90);

        assertThat(body(call("POST", RETENTION_PATH, root, Map.of("days", 0))).path("stored").asBoolean())
                .as("0 saved is a choice: keep forever").isTrue();

        MockHttpServletResponse bad = call("POST", RETENTION_PATH, root, Map.of("days", -1));
        assertThat(bad.getStatus()).isEqualTo(400);
        assertThat(body(bad).path("code").asText()).isEqualTo("setting.invalidValue");
        assertThat(call("POST", RETENTION_PATH, root, Map.of("days", 100000)).getStatus()).isEqualTo(400);
        assertThat(conversationRetention.days()).isZero();

        Map<String, Object> clear = new java.util.HashMap<>();
        clear.put("days", null);
        JsonNode cleared = body(call("POST", RETENTION_PATH, root, clear));
        assertThat(cleared.path("stored").asBoolean()).isFalse();
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'SETTING_CHANGED' AND actor = 'root' AND allowed = 1 ORDER BY logged_at, reason",
                String.class)).containsExactlyInAnyOrder("setting:conversation-retention 90",
                "setting:conversation-retention 0", "setting:conversation-retention default");
    }

    // ===== 돕는 것 =====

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
