package com.daquv.quviagent.scim;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.group.Memberships;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — the SCIM door answers the request sequence of Okta's SCIM 2.0 test suite as RFC 7643/7644 and the
 * suite expect: list with paging, a userName filter that finds nothing and then, whatever the case, the one User; an
 * unknown id is a SCIM 404; create answers 201 with the account's id as id and userName and never a password; the same
 * create again is a 409 uniqueness error; replace renames; a PATCH with active false stops the account and one with
 * true restores it; Groups are created with members, found by displayName, renamed and changed by PATCH, replaced and
 * deleted, and a pushed member reaches the Universe quring linked to that Group. Every change is an audit line.
 *
 * Rule: PID-C5, PID-I32, PID-I28
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class ScimOktaSequenceTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private Accounts accounts;
    @Autowired
    private Memberships memberships;

    private ScimCalls scim;

    @BeforeEach
    void setUp() throws Exception {
        scim = new ScimCalls(mvc, jdbc, hasher);
        scim.reset();
        scim.issueToken();
    }

    @Test
    void oktaUserLifecycle() throws Exception {
        // Test Users endpoint — 쪽 하나.
        JsonNode page = scim.ok(scim.scim("GET", "/Users?count=1&startIndex=1", null), 200);
        assertThat(page.path("schemas").get(0).asText()).isEqualTo("urn:ietf:params:scim:api:messages:2.0:ListResponse");
        assertThat(page.path("itemsPerPage").asInt()).isEqualTo(1);
        assertThat(page.path("startIndex").asInt()).isEqualTo(1);
        assertThat(page.path("totalResults").asInt()).isEqualTo(1);
        assertThat(page.path("Resources")).hasSize(1);

        // Make sure random user doesn't exist · Test invalid User by ID.
        String userName = "ada." + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        JsonNode none = scim.ok(scim.scim("GET", "/Users?filter=" + q("userName eq \"" + userName + "\""), null),
                200);
        assertThat(none.path("totalResults").asInt()).isZero();
        assertThat(none.path("Resources")).isEmpty();
        scim.error(scim.scim("GET", "/Users/" + UUID.randomUUID(), null), 404, null);

        // Create Okta user with realistic values.
        String created = """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],"userName":"%s",
                 "name":{"givenName":"Ada","familyName":"Lovelace"},
                 "emails":[{"primary":true,"value":"%s","type":"work"}],
                 "displayName":"Ada Lovelace","locale":"en-US","externalId":"00u1okta","groups":[],
                 "password":"1mP4ssw0rd!","active":true}""".formatted(userName, userName);
        JsonNode made = scim.ok(scim.scim("POST", "/Users", created), 201);
        assertThat(made.path("id").asText()).isEqualTo(userName);
        assertThat(made.path("userName").asText()).isEqualTo(userName);
        assertThat(made.path("active").asBoolean()).isTrue();
        assertThat(made.has("password")).as("a password is never returned").isFalse();
        assertThat(made.path("meta").path("location").asText())
                .isEqualTo("https://quring.example/scim/v2/Users/" + userName);
        assertThat(accounts.require(userName).name()).isEqualTo("Ada Lovelace");
        assertThat(jdbc.queryForObject("SELECT user_pwd FROM quvi_user WHERE user_id = ?", String.class, userName))
                .as("a created account has no password").isEmpty();

        // Verify user got created.
        JsonNode read = scim.ok(scim.scim("GET", "/Users/" + userName, null), 200);
        assertThat(read.path("userName").asText()).isEqualTo(userName);
        assertThat(read.path("name").path("givenName").asText()).isEqualTo("Ada");
        assertThat(read.path("name").path("familyName").asText()).isEqualTo("Lovelace");
        assertThat(read.path("emails").get(0).path("value").asText()).isEqualTo(userName);
        assertThat(read.path("externalId").asText()).isEqualTo("00u1okta");

        // Expect failure when recreating user with same values.
        scim.error(scim.scim("POST", "/Users", created), 409, "uniqueness");

        // Username Case Sensitivity Check.
        JsonNode upper = scim.ok(scim.scim("GET", "/Users?filter=" + q("userName eq \"" + userName.toUpperCase()
                + "\""), null), 200);
        assertThat(upper.path("totalResults").asInt()).isEqualTo(1);
        assertThat(upper.path("Resources").get(0).path("id").asText()).isEqualTo(userName);

        // Okta 의 프로필 바꿈 — PUT 으로 통째.
        JsonNode replaced = scim.ok(scim.scim("PUT", "/Users/" + userName, """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],"id":"%s","userName":"%s",
                 "name":{"givenName":"Augusta","familyName":"King"},"displayName":"Augusta King",
                 "emails":[{"primary":true,"value":"%s","type":"work"}],"active":true}"""
                .formatted(userName, userName, userName)), 200);
        assertThat(replaced.path("name").path("givenName").asText()).isEqualTo("Augusta");
        assertThat(replaced.has("externalId")).as("PUT replaces the whole User").isFalse();
        assertThat(accounts.require(userName).name()).isEqualTo("Augusta King");

        // Deactivate user — Okta sends the no-path form.
        JsonNode stopped = scim.ok(scim.scim("PATCH", "/Users/" + userName, """
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"replace","value":{"active":false}}]}"""), 200);
        assertThat(stopped.path("active").asBoolean()).isFalse();
        assertThat(accounts.usable(userName)).as("a stopped account mints nothing").isEmpty();
        assertThat(scim.ok(scim.scim("GET", "/Users/" + userName, null), 200).path("active").asBoolean()).isFalse();

        JsonNode restored = scim.ok(scim.scim("PATCH", "/Users/" + userName, """
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"replace","value":{"active":true}}]}"""), 200);
        assertThat(restored.path("active").asBoolean()).isTrue();
        assertThat(accounts.usable(userName)).isPresent();

        jdbc.update("INSERT INTO quring_mcp_oauth_grant (grant_id, user_id, refresh_jti, created_at)"
                + " VALUES ('g-okta', ?, 'j-okta', CURRENT_TIMESTAMP)", userName);
        scim.ok(scim.scim("DELETE", "/Users/" + userName, null), 204);
        scim.error(scim.scim("GET", "/Users/" + userName, null), 404, null);
        scim.error(scim.scim("POST", "/Users", created), 409, "uniqueness");

        String target = "user:" + userName.replace('@', '_');
        assertThat(scim.auditLines("SCIM_PROVISIONED")).containsExactly(target + " create", target + " replace",
                target + " stop", target + " restore", target + " delete");
        assertThat(scim.auditLines("SCIM_REFUSED")).containsExactly("user:new idTaken", "user:new tombstone");
        assertThat(scim.auditLines("GRANT_REVOKED")).containsExactly(target + " ACCOUNT_DELETED");
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE verb = 'GRANT_REVOKED'", String.class))
                .as("SCIM did it, not the deleted person").containsExactly("scim");
    }

    @Test
    void oktaGroupPush() throws Exception {
        String ada = user("ada@example.com");
        String bo = user("bo@example.com");

        JsonNode made = scim.ok(scim.scim("POST", "/Groups", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:Group"],"displayName":"Okta Sales",
                 "members":[{"value":"%s","display":"ada"}]}""".formatted(ada)), 201);
        String id = made.path("id").asText();
        assertThat(made.path("displayName").asText()).isEqualTo("Okta Sales");
        assertThat(made.path("members")).extracting(m -> m.path("value").asText()).containsExactly(ada);
        assertThat(jdbc.queryForObject("SELECT source_cd || ' ' || idp_key FROM quring_group WHERE group_id = ?",
                String.class, Long.valueOf(id))).isEqualTo("IDP Okta Sales");

        // 그 Group 에 quring 이 Universe 를 이으면 SCIM 이 넣은 구성원이 닿는다.
        jdbc.update("INSERT INTO quring_group_universe (group_id, universe_id) VALUES (?, 7)", Long.valueOf(id));
        assertThat(memberships.universesOf(ada)).containsExactly(7L);

        JsonNode found = scim.ok(scim.scim("GET", "/Groups?filter=" + q("displayName eq \"Okta Sales\""), null), 200);
        assertThat(found.path("totalResults").asInt()).isEqualTo(1);
        assertThat(found.path("Resources").get(0).path("id").asText()).isEqualTo(id);

        // Okta 의 Group 바꿈 — 이름은 path 없는 replace, 구성원은 add 와 거르개로 remove.
        scim.ok(scim.scim("PATCH", "/Groups/" + id, """
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"replace","value":{"id":"%s","displayName":"Okta Sales EMEA"}}]}"""
                .formatted(id)), 200);
        scim.ok(scim.scim("PATCH", "/Groups/" + id, """
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"add","path":"members","value":[{"value":"%s","display":"bo"}]}]}"""
                .formatted(bo)), 200);
        JsonNode removed = scim.ok(scim.scim("PATCH", "/Groups/" + id, """
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"remove","path":"members[value eq \\"%s\\"]"}]}""".formatted(ada)), 200);
        assertThat(removed.path("displayName").asText()).isEqualTo("Okta Sales EMEA");
        assertThat(removed.path("members")).extracting(m -> m.path("value").asText()).containsExactly(bo);
        assertThat(memberships.universesOf(ada)).as("ada left the Group").isEmpty();
        assertThat(memberships.universesOf(bo)).containsExactly(7L);

        JsonNode replaced = scim.ok(scim.scim("PUT", "/Groups/" + id, """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:Group"],"displayName":"Okta Sales",
                 "members":[{"value":"%s"},{"value":"%s"}]}""".formatted(ada, bo)), 200);
        assertThat(replaced.path("members")).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group_universe WHERE group_id = ?",
                Integer.class, Long.valueOf(id))).as("the Universe link is quring's, not SCIM's").isEqualTo(1);

        scim.ok(scim.scim("DELETE", "/Groups/" + id, null), 204);
        scim.error(scim.scim("GET", "/Groups/" + id, null), 404, null);
        assertThat(memberships.universesOf(bo)).isEmpty();
        assertThat(scim.auditLines("SCIM_PROVISIONED")).filteredOn(l -> l.startsWith("group:")).extracting(
                l -> l.substring(l.indexOf(' ') + 1)).containsExactly("create", "patch", "patch", "patch", "replace",
                "delete");
    }

    @Test
    void discoveryNamesWhatTheDoorDoes() throws Exception {
        JsonNode config = scim.ok(scim.scim("GET", "/ServiceProviderConfig", null), 200);
        assertThat(config.path("patch").path("supported").asBoolean()).isTrue();
        assertThat(config.path("filter").path("supported").asBoolean()).isTrue();
        assertThat(config.path("bulk").path("supported").asBoolean()).isFalse();
        assertThat(config.path("authenticationSchemes").get(0).path("type").asText()).isEqualTo("oauthbearertoken");
        JsonNode types = scim.ok(scim.scim("GET", "/ResourceTypes", null), 200);
        assertThat(types.path("Resources")).extracting(t -> t.path("endpoint").asText())
                .containsExactly("/Users", "/Groups");
        JsonNode schemas = scim.ok(scim.scim("GET", "/Schemas", null), 200);
        assertThat(schemas.path("Resources")).extracting(s -> s.path("id").asText()).contains(
                "urn:ietf:params:scim:schemas:core:2.0:User", "urn:ietf:params:scim:schemas:core:2.0:Group",
                "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User");
        scim.ok(scim.scim("GET", "/Schemas/urn:ietf:params:scim:schemas:core:2.0:User", null), 200);
        scim.error(scim.scim("GET", "/Users?filter=" + q("userName co \"a\""), null), 400, "invalidFilter");
    }

    private String user(String userName) throws Exception {
        return scim.ok(scim.scim("POST", "/Users", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],"userName":"%s",
                 "name":{"givenName":"G","familyName":"F"},"active":true}""".formatted(userName)), 201)
                .path("id").asText();
    }

    private static String q(String filter) {
        return URLEncoder.encode(filter, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
