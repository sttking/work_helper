package com.daquv.quviagent.permission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.announcement.AnnouncementPermissions;
import com.daquv.quviagent.apps.AppPermissions;
import com.daquv.quviagent.askorder.AskOrderPermissions;
import com.daquv.quviagent.customcontext.CustomContextPermissions;
import com.daquv.quviagent.group.GroupPermissions;
import com.daquv.quviagent.mcpregistry.McpServerPermissions;
import com.daquv.quviagent.remotedir.RemoteDirPermissions;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.CustomRoles;
import com.daquv.quviagent.account.IdpIdentities;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.AccessApi;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.session.RoomPermissions;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.usage.report.UsagePermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — a declared permission opens a quring action only to a person whose built-in role the component declared,
 * or whose Custom Role an Access Admin bound it to, whether they hold that Custom Role directly or through an IdP group;
 * the judgement is made again at each action. Only an Access Admin binds, and every change is a revision and an audit
 * line. An Access Admin never gives itself a Permission that opens a System Admin setting. An outside MCP Server is
 * registered only by a holder and never at a loopback or a link-local address.
 *
 * Rule: PID-I3, PID-I14, PID-I15, PID-I16, PID-I17, PID-I18, PID-I40
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class CustomRolePermissionsTest {

    private static final String ROOT = "Bearer t|root";
    private static final String DANA = "Bearer t|dana";
    private static final String NOTES = "{\"id\":\"notes\",\"name\":\"Notes\",\"files\":{\"index.html\":\"<p>n</p>\"}}";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private IdpIdentities idp;
    @Autowired
    private Permissions permissions;
    @Autowired
    private McpServerRegistrations mcpServers;
    @Autowired
    private Accounts accounts;
    @Autowired
    private CustomRoles customRoles;
    @Autowired
    private AuditLog audit;
    @Autowired
    private LongTexts texts;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_audit_log");
        jdbc.update("DELETE FROM quring_app");
        TestPermissions.clear(jdbc);
        TestPermissions.role(jdbc, "root", "ACCESS_ADMIN");
        TestPermissions.account(jdbc, "dana");
    }

    @Test
    void aPermissionBoundToACustomRoleOpensToAPersonInTheIdpGroupAndClosesWhenTheGroupGoes() throws Exception {
        String id = createRole("Publishers", List.of(AppPermissions.APP_PUBLISH));
        assertThat(send(ROOT, "/api/admin/custom-roles/" + id + "/idp-mappings",
                Map.of("mappings", List.of(Map.of("attribute", "groups", "value", "publishers")))).getStatus())
                .isEqualTo(200);
        assertThat(send(DANA, "/api/apps", NOTES).getStatus()).as("before the IdP sign-in").isEqualTo(403);

        idp.syncRoles("dana", json.readTree("{\"groups\":[\"staff\",\"publishers\"]}"));
        assertThat(send(DANA, "/api/apps", NOTES).getStatus()).isEqualTo(200);

        idp.syncRoles("dana", json.readTree("{\"groups\":[\"staff\"]}"));
        assertThat(send(DANA, "/api/apps/notes/delete", "{}").getStatus()).as("the group left at the next sign-in")
                .isEqualTo(403);
    }

    // 그대로인 그룹으로 다시 로그인하면 같은 (역할, 사람)의 보유를 갈아 끼운다 — 바꾼 줄도 IdP 가 준 것이라 그룹이 사라지면 빠진다.
    @Test
    void aRepeatedSignInThatStillCarriesTheGroupKeepsTheCustomRoleAsTheIdps() throws Exception {
        String id = createRole("Publishers", List.of(AppPermissions.APP_PUBLISH));
        send(ROOT, "/api/admin/custom-roles/" + id + "/idp-mappings",
                Map.of("mappings", List.of(Map.of("attribute", "groups", "value", "publishers"))));

        idp.syncRoles("dana", json.readTree("{\"groups\":[\"publishers\"]}"));
        idp.syncRoles("dana", json.readTree("{\"groups\":[\"publishers\"]}"));
        assertThat(permissions.holds("dana", AppPermissions.APP_PUBLISH)).isTrue();

        idp.syncRoles("dana", json.readTree("{\"groups\":[\"staff\"]}"));
        assertThat(permissions.holds("dana", AppPermissions.APP_PUBLISH)).as("the group left").isFalse();
    }

    @Test
    void aHolderAnAccessAdminGaveKeepsTheCustomRoleWhateverTheIdpSays() throws Exception {
        String id = createRole("Group restrictions", List.of(GroupPermissions.GROUP_RESTRICTION_WRITE));
        send(ROOT, "/api/admin/custom-roles/" + id + "/idp-mappings",
                Map.of("mappings", List.of(Map.of("attribute", "dept", "value", "ops"))));
        idp.syncRoles("dana", json.readTree("{\"dept\":\"ops\"}"));
        JsonNode given = body(send(ROOT, "/api/admin/custom-roles/" + id + "/holders",
                Map.of("holders", List.of("dana"))));
        assertThat(given.path("holders").get(0).asText()).isEqualTo("dana");

        idp.syncRoles("dana", json.readTree("{\"dept\":\"sales\"}"));

        assertThat(permissions.holds("dana", GroupPermissions.GROUP_RESTRICTION_WRITE)).isTrue();
        assertThat(permissions.holds("dana", AppPermissions.APP_PUBLISH)).as("only what the role binds").isFalse();
    }

    // quvi 의 화면이 준 소유는 quring 의 IdP 표시가 없다 — 사람이 준 것이라 IdP 로그인이 빼지 않는다.
    @Test
    void aHoldingQuviGaveIsDirectAndTheIdpSignInLeavesIt() throws Exception {
        String id = createRole("Group restrictions", List.of(GroupPermissions.GROUP_RESTRICTION_WRITE));
        send(ROOT, "/api/admin/custom-roles/" + id + "/idp-mappings",
                Map.of("mappings", List.of(Map.of("attribute", "dept", "value", "ops"))));
        jdbc.update("INSERT INTO quvi_custom_role_member (custom_role_member_id, custom_role_id, user_id, granted_by,"
                + " granted_at) VALUES (990001, ?, 'dana', 'admin', CURRENT_TIMESTAMP)", Long.valueOf(id));

        idp.syncRoles("dana", json.readTree("{\"dept\":\"sales\"}"));

        assertThat(permissions.holds("dana", GroupPermissions.GROUP_RESTRICTION_WRITE)).isTrue();
    }

    // 이름을 바꾼 권한 — 옛 이름으로 묶여 저장된 줄은 지금 이름으로 열고, 지금 이름으로 보이며, 옛 이름으로 다시 묶어도 지금 이름이 된다.
    @Test
    void aCustomRoleBoundUnderAFormerPermissionNameHoldsItUnderTheCurrentName() throws Exception {
        String id = createRole("Group restrictions", List.of(GroupPermissions.GROUP_RESTRICTION_WRITE));
        jdbc.update("UPDATE quring_custom_role_permission SET permission_cd = 'quring.org-preset.write'"
                + " WHERE custom_role_id = ?", Long.valueOf(id));
        assertThat(send(ROOT, "/api/admin/custom-roles/" + id + "/holders", Map.of("holders", List.of("dana")))
                .getStatus()).isEqualTo(200);

        assertThat(permissions.holds("dana", GroupPermissions.GROUP_RESTRICTION_WRITE)).isTrue();
        assertThat(customRoles.list("root")).filteredOn(r -> r.id().equals(id)).singleElement()
                .satisfies(r -> assertThat(r.permissions()).containsExactly(GroupPermissions.GROUP_RESTRICTION_WRITE));

        JsonNode rebound = body(send(ROOT, "/api/admin/custom-roles/" + id,
                Map.of("name", "Group restrictions", "permissions", List.of("quring.org-preset.write"))));
        assertThat(rebound.path("permissions").toString())
                .isEqualTo("[\"" + GroupPermissions.GROUP_RESTRICTION_WRITE + "\"]");
    }

    @Test
    void noBuiltInRoleHoldsAPermissionUntilACustomRoleGivesIt() {
        List<String> declared = List.of(GroupPermissions.GROUP_RESTRICTION_WRITE,
                CustomContextPermissions.SHARED_CONTEXT_WRITE, McpServerPermissions.MCP_SERVER_REGISTER,
                AppPermissions.APP_PUBLISH, CustomContextPermissions.SHARED_CONTEXT_APPROVE,
                CustomContextPermissions.SHARED_CONTEXT_MAINTAIN, AnnouncementPermissions.ANNOUNCEMENT_WRITE);
        List<String> holders = new ArrayList<>();
        for (Role role : Role.values()) {
            TestPermissions.role(jdbc, "r-" + role.name(), role.name());
            holders.add("r-" + role.name());
        }
        Permissions judge = new Permissions(accounts, customRoles, PermissionCatalog.of(() -> List.of(
                new Permission("acme.report.publish", "Publish a report."))), audit);

        for (String permission : declared) {
            for (String holder : holders) {
                assertThat(permissions.holds(holder, permission)).as(holder + " " + permission).isFalse();
            }
        }
        for (String holder : holders) {
            assertThat(judge.holds(holder, "acme.report.publish")).as(holder).isFalse();
        }

        TestPermissions.grant(jdbc, "r-" + Role.SYSTEM_ADMIN.name(), McpServerPermissions.MCP_SERVER_REGISTER);
        assertThat(permissions.holds("r-" + Role.SYSTEM_ADMIN.name(), McpServerPermissions.MCP_SERVER_REGISTER)).isTrue();
        assertThat(permissions.holds("r-" + Role.ACCESS_ADMIN.name(), McpServerPermissions.MCP_SERVER_REGISTER)).isFalse();
        jdbc.update("UPDATE quvi_user SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = ?",
                "r-" + Role.SYSTEM_ADMIN.name());
        assertThat(permissions.holds("r-" + Role.SYSTEM_ADMIN.name(), McpServerPermissions.MCP_SERVER_REGISTER))
                .as("an account that is not usable holds nothing").isFalse();
    }

    @Test
    void onlyAnAccessAdminReadsAndChangesCustomRolesAndOnlyDeclaredPermissionsCanBeBound() throws Exception {
        TestPermissions.role(jdbc, "dana", "SYSTEM_ADMIN");
        assertThat(mvc.perform(get("/api/admin/custom-roles").header(HttpHeaders.AUTHORIZATION, DANA)).andReturn()
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get("/api/admin/permissions").header(HttpHeaders.AUTHORIZATION, DANA)).andReturn()
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(send(DANA, "/api/admin/custom-roles", Map.of("name", "Mine")).getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get("/api/admin/custom-roles")).andReturn().getResponse().getStatus()).isEqualTo(401);

        MockHttpServletResponse undeclared = send(ROOT, "/api/admin/custom-roles",
                Map.of("name", "Made up", "permissions", List.of("quring.everything.do")));
        assertThat(undeclared.getStatus()).isEqualTo(400);
        assertThat(body(undeclared).path("code").asText()).isEqualTo("request.invalid");

        createRole("Reviewers", List.of());
        assertThat(send(ROOT, "/api/admin/custom-roles", Map.of("name", "REVIEWERS")).getStatus())
                .as("names are one, case ignored").isEqualTo(400);

        JsonNode declared = body(mvc.perform(get("/api/admin/permissions").header(HttpHeaders.AUTHORIZATION, ROOT))
                .andReturn().getResponse());
        assertShape(AccessApi.PermissionList.class, declared);
        List<String> names = new ArrayList<>();
        declared.path("items").forEach(p -> names.add(p.path("name").asText()));
        assertThat(names).containsExactly(AnnouncementPermissions.ANNOUNCEMENT_WRITE, AppPermissions.APP_PUBLISH,
                AskOrderPermissions.ASK_ORDER_MANAGE, RemoteDirPermissions.BOX_MANAGE,
                SettingPermissions.CHAT_SURFACE_CONFIGURE,
                SettingPermissions.CONVERSATION_RETENTION_CONFIGURE, RemoteDirPermissions.DOMAIN_MANAGE,
                GroupPermissions.GROUP_RESTRICTION_WRITE, SettingPermissions.LLM_CONFIGURE,
                McpServerPermissions.MCP_SERVER_REGISTER, RoomPermissions.NOTICE_ROOM_MANAGE,
                SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE, SettingPermissions.ORCHESTRATOR_ADAPTER_CONFIGURE,
                SettingPermissions.PC_FILES_CONFIGURE,
                SettingPermissions.ROOM_SETTINGS_CONFIGURE, CustomContextPermissions.SHARED_CONTEXT_APPROVE,
                CustomContextPermissions.SHARED_CONTEXT_MAINTAIN, CustomContextPermissions.SHARED_CONTEXT_WRITE,
                UsagePermissions.USAGE_READ, SettingPermissions.WEB_SEARCH_CONFIGURE);
    }

    @Test
    void everyChangeOfACustomRoleIsARevisionOfTheWholeDefinitionAndAnAuditLine() throws Exception {
        String id = createRole("Publishers", List.of(AppPermissions.APP_PUBLISH));
        JsonNode changed = body(send(ROOT, "/api/admin/custom-roles/" + id,
                Map.of("permissions", List.of(AppPermissions.APP_PUBLISH,
                        GroupPermissions.GROUP_RESTRICTION_WRITE))));
        assertShape(AccessApi.CustomRole.class, changed);
        assertThat(changed.path("name").asText()).as("an absent field is kept").isEqualTo("Publishers");
        send(ROOT, "/api/admin/custom-roles/" + id + "/holders", Map.of("holders", List.of("dana")));
        assertThat(send(ROOT, "/api/admin/custom-roles/" + id + "/holders", Map.of("holders", List.of("nobody")))
                .getStatus()).as("only an active account holds a Custom Role").isEqualTo(400);

        List<Map<String, Object>> revisions = jdbc.queryForList("SELECT revision_id, revision_no, kind, actor_id"
                + " FROM quring_custom_role_revision WHERE custom_role_id = ? ORDER BY revision_no",
                Long.valueOf(id));
        assertThat(revisions).extracting(r -> r.get("KIND")).containsExactly("create", "update", "holders");
        assertThat(revisions).extracting(r -> r.get("ACTOR_ID")).containsOnly("root");
        String second = texts.read("customRoleRevision", (String) revisions.get(1).get("REVISION_ID"), "body");
        assertThat(json.readTree(second).path("permissions")).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'CUSTOM_ROLE_CHANGED'"
                + " AND actor = 'root' AND target = ?", Integer.class, "custom-role:" + id)).isEqualTo(3);
    }

    @Test
    void anAccessAdminGivesASystemAdminSettingsPermissionToOthersButNeverToItself() throws Exception {
        String llm = createRole("LLM", List.of(SettingPermissions.LLM_CONFIGURE));
        assertThat(send(ROOT, "/api/admin/custom-roles/" + llm + "/holders", Map.of("holders", List.of("root", "dana")))
                .getStatus()).as("making itself a holder").isEqualTo(403);
        assertThat(send(ROOT, "/api/admin/custom-roles/" + llm + "/holders", Map.of("holders", List.of("dana")))
                .getStatus()).isEqualTo(200);
        assertThat(permissions.holds("dana", SettingPermissions.LLM_CONFIGURE)).isTrue();
        assertThat(permissions.holds("root", SettingPermissions.LLM_CONFIGURE)).isFalse();

        String held = createRole("Publishers", List.of(AppPermissions.APP_PUBLISH));
        assertThat(send(ROOT, "/api/admin/custom-roles/" + held + "/holders", Map.of("holders", List.of("root")))
                .getStatus()).as("a Permission that opens no System Admin setting").isEqualTo(200);
        assertThat(send(ROOT, "/api/admin/custom-roles/" + held, Map.of("permissions",
                List.of(AppPermissions.APP_PUBLISH, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE))).getStatus())
                .as("binding one to a Custom Role it holds").isEqualTo(403);
        assertThat(permissions.holds("root", SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE)).isFalse();
        assertThat(customRoles.list("root")).filteredOn(r -> r.id().equals(held)).singleElement()
                .satisfies(r -> assertThat(r.permissions()).containsExactly(AppPermissions.APP_PUBLISH));
    }

    // 회수된 보유자가 있어도 읽은 목록에 한 사람을 더해 보낼 수 있고, 그 계정을 되살리면 Custom Role 도 돌아온다.
    @Test
    void aStoppedHolderStaysWhileOthersChangeAndOnlyAnAddedHolderMustBeUsable() throws Exception {
        TestPermissions.account(jdbc, "erin");
        String id = createRole("Publishers", List.of(AppPermissions.APP_PUBLISH));
        String other = createRole("Other publishers", List.of(AppPermissions.APP_PUBLISH));
        send(ROOT, "/api/admin/custom-roles/" + id + "/holders", Map.of("holders", List.of("dana")));
        jdbc.update("UPDATE quvi_user SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = 'dana'");

        JsonNode given = body(send(ROOT, "/api/admin/custom-roles/" + id + "/holders",
                Map.of("holders", List.of("dana", "erin"))));
        assertThat(given.path("holders").toString()).isEqualTo("[\"dana\",\"erin\"]");
        assertThat(permissions.holds("dana", AppPermissions.APP_PUBLISH)).as("still revoked").isFalse();

        MockHttpServletResponse added = send(ROOT, "/api/admin/custom-roles/" + other + "/holders",
                Map.of("holders", List.of("erin", "dana")));
        assertThat(added.getStatus()).as("a revoked account is not added").isEqualTo(400);
        assertThat(body(added).path("message").asText()).as("which one is refused").contains("dana");

        jdbc.update("UPDATE quvi_user SET revoked_at = NULL WHERE user_id = 'dana'");
        assertThat(permissions.holds("dana", AppPermissions.APP_PUBLISH)).as("restored").isTrue();
    }

    // 대소문자를 가리지 않는 DB 에서는 다른 표기의 id 도 같은 계정을 찾는다 — 자기 id 를 달리 적어 자기에게 주지 못한다.
    @Test
    void anAccountNamedInAnotherLetterCaseIsTheAccountTheDatabaseFinds() throws Exception {
        String llm = createRole("LLM", List.of(SettingPermissions.LLM_CONFIGURE));
        String held = createRole("Publishers", List.of(AppPermissions.APP_PUBLISH));
        userIds("VARCHAR_IGNORECASE(100)");
        try {
            assertThat(send(ROOT, "/api/admin/custom-roles/" + llm + "/holders", Map.of("holders", List.of("ROOT")))
                    .getStatus()).as("making itself a holder").isEqualTo(403);
            assertThat(permissions.holds("root", SettingPermissions.LLM_CONFIGURE)).isFalse();

            JsonNode given = body(send(ROOT, "/api/admin/custom-roles/" + llm + "/holders",
                    Map.of("holders", List.of("DANA", "dana"))));
            assertThat(given.path("holders").toString()).as("kept once, as the account's own id")
                    .isEqualTo("[\"dana\"]");

            jdbc.update("INSERT INTO quvi_custom_role_member (custom_role_member_id, custom_role_id, user_id,"
                    + " granted_by, granted_at) VALUES (990002, ?, 'ROOT', 'admin', CURRENT_TIMESTAMP)",
                    Long.valueOf(held));
            assertThat(send(ROOT, "/api/admin/custom-roles/" + held, Map.of("permissions",
                    List.of(SettingPermissions.LLM_CONFIGURE))).getStatus())
                    .as("binding one to a Custom Role it holds under another spelling").isEqualTo(403);
        } finally {
            userIds("VARCHAR(100)");
        }
    }

    @Test
    void anMcpServerIsRegisteredOnlyByAHolderAndNeverAtALoopbackOrALinkLocalAddress() {
        assertThatThrownBy(() -> mcpServers.admit("dana", "https://mcp.example.com/mcp"))
                .isInstanceOfSatisfying(McpServerRegistrations.Refused.class,
                        e -> assertThat(e.reason()).isEqualTo(McpServerRegistrations.NOT_HELD));
        TestPermissions.grant(jdbc, "dana", McpServerPermissions.MCP_SERVER_REGISTER);

        mcpServers.admit("dana", "https://mcp.example.com/mcp");
        mcpServers.admit("dana", "https://MCP.example.com:443/other");
        mcpServers.admit("dana", "https://anywhere.example:8443/mcp");
        mcpServers.admit("dana", "http://10.20.30.40:8080/mcp");
        mcpServers.admit("dana", "http://100.100.100.201/mcp");
        for (String outside : List.of("http://127.0.0.1/mcp", "http://localhost:8080/mcp", "http://[::1]/mcp",
                "http://169.254.169.254/latest/meta-data", "http://[fd00:ec2::254]/", "http://100.100.100.200/latest/meta-data",
                "https://mcp.example.com@evil.example/mcp", "ftp://mcp.example.com/", "not a url")) {
            assertThatThrownBy(() -> mcpServers.admit("dana", outside)).as(outside)
                    .isInstanceOfSatisfying(McpServerRegistrations.Refused.class,
                            e -> assertThat(e.reason()).isEqualTo(McpServerRegistrations.ADDRESS_NOT_ALLOWED));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND actor = 'dana' AND target = ?", Integer.class, McpServerPermissions.MCP_SERVER_REGISTER))
                .isEqualTo(10);
    }

    // ===== 돕는 것 =====

    private void userIds(String type) {
        for (String table : List.of("quvi_user", "quvi_user_role", "quvi_custom_role_member")) {
            jdbc.execute("ALTER TABLE " + table + " ALTER COLUMN user_id SET DATA TYPE " + type);
        }
    }

    private String createRole(String name, List<String> granted) throws Exception {
        MockHttpServletResponse r = send(ROOT, "/api/admin/custom-roles", Map.of("name", name, "permissions", granted));
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
        JsonNode role = body(r);
        assertShape(AccessApi.CustomRole.class, role);
        return role.path("id").asText();
    }

    private MockHttpServletResponse send(String auth, String path, Object body) throws Exception {
        return mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(body instanceof String s ? s : json.writeValueAsString(body))).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse r) throws Exception {
        return json.readTree(r.getContentAsString());
    }

    private void assertShape(Class<?> type, JsonNode body) throws Exception {
        assertThat(json.readTree(json.writeValueAsString(json.treeToValue(body, type)))).isEqualTo(body);
    }
}
