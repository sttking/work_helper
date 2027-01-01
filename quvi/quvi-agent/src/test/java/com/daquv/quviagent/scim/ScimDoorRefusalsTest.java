package com.daquv.quviagent.scim;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.group.GroupRows;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — SCIM changes people only with the deployment's SCIM token: with none issued the door does not exist (404,
 * nothing recorded), and any other bearer is a recorded 401. Only an Access Admin issues, replaces and revokes the token;
 * it is shown once, only its hash is kept sealed, and replacing it shuts the old one out. SCIM never stops or deletes an
 * account holding System Admin or Access Admin, never touches a quring group, never revives a deleted id, gives no
 * role and keeps no password; each refusal is a SCIM error and an audit line that carries no secret.
 *
 * Rule: PID-I32, PID-I13, PID-C5
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class ScimDoorRefusalsTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private Accounts accounts;

    private ScimCalls scim;

    @BeforeEach
    void setUp() {
        scim = new ScimCalls(mvc, jdbc, hasher);
        scim.reset();
        scim.user("sam");
        scim.role("sam", "SYSTEM_ADMIN");
    }

    @Test
    void onlyTheCurrentTokenOpensTheDoor_andOnlyAnAccessAdminIssuesIt() throws Exception {
        scim.error(scim.scim("GET", "/Users", null, "Bearer anything"), 404, null);
        scim.error(scim.scim("GET", "/ServiceProviderConfig", null, null), 404, null);
        assertThat(scim.auditLines("SCIM_REFUSED")).as("a door that does not exist records nothing").isEmpty();

        String root = scim.signIn("root");
        String sam = scim.signIn("sam");
        assertThat(scim.admin("POST", "/api/admin/scim/token", sam, null).getStatus()).isEqualTo(403);
        assertThat(scim.admin("GET", "/api/admin/scim/token", sam, null).getStatus()).isEqualTo(403);
        JsonNode before = ScimCalls.body(scim.admin("GET", "/api/admin/scim/token", root, null));
        assertThat(before.path("issued").asBoolean()).isFalse();
        assertThat(before.path("scimUrl").asText()).isEqualTo("https://quring.example/scim/v2");

        MockHttpServletResponse issued = scim.admin("POST", "/api/admin/scim/token", root, null);
        assertThat(issued.getHeader("Cache-Control")).contains("no-store");
        String first = ScimCalls.body(issued).path("token").asText();
        JsonNode status = ScimCalls.body(scim.admin("GET", "/api/admin/scim/token", root, null));
        assertThat(status.path("issued").asBoolean()).isTrue();
        assertThat(status.has("token")).as("shown once").isFalse();
        String stored = jdbc.queryForObject("SELECT secret_value FROM quring_deployment_secret"
                + " WHERE secret_name = ?", String.class, ScimTokens.SECRET);
        assertThat(stored).doesNotContain(first).doesNotContain(first.substring(5));

        scim.ok(scim.scim("GET", "/Users", null, "Bearer " + first), 200);
        scim.error(scim.scim("GET", "/Users", null, "Bearer " + first + "x"), 401, null);
        scim.error(scim.scim("GET", "/Users", null, null), 401, null);

        String second = ScimCalls.body(scim.admin("POST", "/api/admin/scim/token", root, null)).path("token").asText();
        scim.error(scim.scim("GET", "/Users", null, "Bearer " + first), 401, null);
        scim.ok(scim.scim("GET", "/Users", null, "Bearer " + second), 200);

        assertThat(scim.admin("POST", "/api/admin/scim/token/delete", root, null).getStatus()).isEqualTo(204);
        scim.error(scim.scim("GET", "/Users", null, "Bearer " + second), 404, null);

        assertThat(scim.auditLines("SCIM_REFUSED")).containsExactly("token bearer", "token bearer", "token bearer");
        assertThat(scim.auditLines("SCIM_TOKEN_CHANGED")).containsExactly("scim-token issue", "scim-token issue",
                "scim-token revoke");
        assertThat(jdbc.queryForList("SELECT * FROM quring_audit_log").toString())
                .doesNotContain(first.substring(5)).doesNotContain(second.substring(5));
    }

    @Test
    void scimNeverStopsOrDeletesAnAccountThatRestoresOthers() throws Exception {
        scim.issueToken();
        for (String admin : List.of("root", "sam")) {
            scim.error(scim.scim("PATCH", "/Users/" + admin, """
                    {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                     "Operations":[{"op":"replace","path":"active","value":false}]}"""), 403, null);
            scim.error(scim.scim("PUT", "/Users/" + admin, """
                    {"userName":"%s","displayName":"x","active":false}""".formatted(admin)), 403, null);
            scim.error(scim.scim("DELETE", "/Users/" + admin, null), 403, null);
            assertThat(accounts.usable(admin)).as(admin).isPresent();
            assertThat(accounts.require(admin).name()).as("a refused replace changes nothing").isEqualTo(admin);
        }
        assertThat(scim.auditLines("SCIM_REFUSED")).containsExactly("user:root restoresOthers",
                "user:root restoresOthers", "user:root restoresOthers", "user:sam restoresOthers",
                "user:sam restoresOthers", "user:sam restoresOthers");
    }

    @Test
    void scimNamesNoQuringGroup_revivesNoDeletedId_givesNoRole_andKeepsNoPassword() throws Exception {
        scim.issueToken();
        long quring = GroupRows.group(jdbc, "Made on quring", 7L);
        scim.error(scim.scim("GET", "/Groups/" + quring, null), 404, null);
        scim.error(scim.scim("PATCH", "/Groups/" + quring, """
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"replace","path":"displayName","value":"Mine"}]}"""), 403, null);
        scim.error(scim.scim("DELETE", "/Groups/" + quring, null), 403, null);
        assertThat(scim.ok(scim.scim("GET", "/Groups", null), 200).path("totalResults").asInt())
                .as("a quring group is not listed").isZero();
        assertThat(jdbc.queryForObject("SELECT group_nm FROM quring_group WHERE group_id = ?", String.class,
                quring)).isEqualTo("Made on quring");

        JsonNode made = scim.ok(scim.scim("POST", "/Users", """
                {"userName":"eve@example.com","displayName":"Eve","password":"S3cret-pass!",
                 "roles":[{"value":"SYSTEM_ADMIN"}],"active":true}"""), 201);
        assertThat(made.has("password")).isFalse();
        assertThat(accounts.require("eve@example.com").roles()).as("SCIM gives no role").isEmpty();
        assertThat(jdbc.queryForObject("SELECT user_pwd FROM quvi_user WHERE user_id = 'eve@example.com'",
                String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE content LIKE ?",
                Integer.class, "%S3cret-pass!%")).as("the password is not kept with what the IdP sent").isZero();

        jdbc.update("UPDATE quvi_user SET deleted_at = CURRENT_TIMESTAMP WHERE user_id = 'eve@example.com'");
        scim.error(scim.scim("POST", "/Users", """
                {"userName":"eve@example.com","displayName":"Eve","active":true}"""), 409, "uniqueness");
        scim.error(scim.scim("POST", "/Users", "{not json"), 400, "invalidSyntax");
        scim.error(scim.scim("POST", "/Users", "{\"displayName\":\"no userName\"}"), 400, "invalidValue");

        assertThat(scim.auditLines("SCIM_REFUSED")).containsExactly("group:" + quring + " quringGroup",
                "group:" + quring + " quringGroup", "user:new tombstone", "user:new invalidSyntax",
                "user:new invalidValue");
        assertThat(jdbc.queryForList("SELECT * FROM quring_audit_log").toString())
                .doesNotContain("S3cret-pass!");
    }

    @Test
    void mappingsAreAnAccessAdminsAndNameOnlyUsableNames() throws Exception {
        String root = scim.signIn("root");
        String sam = scim.signIn("sam");
        Map<String, Object> wanted = Map.of("groupClaim", "groups",
                "scim", List.of(Map.of("from", "title", "name", "title")),
                "claims", List.of(Map.of("from", "dept", "name", "dept")));
        assertThat(scim.admin("POST", "/api/admin/idp/mappings", sam, wanted).getStatus()).isEqualTo(403);
        JsonNode set = ScimCalls.body(scim.admin("POST", "/api/admin/idp/mappings", root, wanted));
        assertThat(set.path("groupClaim").asText()).isEqualTo("groups");
        assertThat(set.path("scim").get(0).path("from").asText()).isEqualTo("title");
        assertThat(ScimCalls.body(scim.admin("GET", "/api/admin/idp/mappings", root, null))).isEqualTo(set);

        for (Map<String, Object> bad : List.of(
                Map.<String, Object>of("claims", List.of(Map.of("from", "x", "name", "sub"))),
                Map.<String, Object>of("claims", List.of(Map.of("from", "x", "name", "quvi_universe_id"))),
                Map.<String, Object>of("scim", List.of(Map.of("from", "emails[type ne \"work\"]", "name", "e"))),
                Map.<String, Object>of("claims", List.of(Map.of("from", "a", "name", "n"),
                        Map.of("from", "b", "name", "n"))))) {
            assertThat(scim.admin("POST", "/api/admin/idp/mappings", root, bad).getStatus()).as(bad.toString())
                    .isEqualTo(400);
        }
        assertThat(scim.auditLines("IDP_MAPPING_CHANGED")).containsExactly("idp-mappings replace");
    }
}
