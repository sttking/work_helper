package com.daquv.quviagent.scim;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.group.KeptAttributes;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — the SCIM door answers the request sequence of Microsoft Entra's SCIM validator: a User created with the
 * enterprise extension and found by an externalId filter; PATCH with a path (a sub-attribute, a filtered
 * multi-valued attribute, an extension attribute) and without one (dotted and extension keys in the value), with
 * {@code Replace} capitalised and {@code active} as the strings "False" and "True"; a remove of an extension attribute;
 * a Group created with an externalId, its members added and removed by value, renamed by path, and found by externalId
 * and displayName with members excluded. The attributes the deployment maps become kept Request Attributes and follow
 * every change; nothing unmapped is kept; and what the IdP sent is what it reads back.
 *
 * Rule: PID-C5, PID-I32, PID-I29
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class ScimEntraSequenceTest {

    private static final String ENTERPRISE = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";
    private static final String PATCH_OP = "\"schemas\":[\"urn:ietf:params:scim:api:messages:2.0:PatchOp\"]";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private Accounts accounts;
    @Autowired
    private KeptAttributes attributes;

    private ScimCalls scim;

    @BeforeEach
    void setUp() throws Exception {
        scim = new ScimCalls(mvc, jdbc, hasher);
        scim.reset();
        scim.issueToken();
        scim.mappings(Map.of("scim", List.of(
                Map.of("from", ENTERPRISE + ":department", "name", "dept"),
                Map.of("from", "title", "name", "title"),
                Map.of("from", "emails[type eq \"work\"].value", "name", "workEmail"),
                Map.of("from", ENTERPRISE + ":manager", "name", "manager"))));
    }

    @Test
    void entraUserValidatorSequence() throws Exception {
        String userName = "kim.lee@contoso.example";
        JsonNode made = scim.ok(scim.scim("POST", "/Users", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User","%s"],
                 "externalId":"b6a5f1e2","userName":"%s","active":true,"displayName":"Kim Lee",
                 "title":"Analyst","preferredLanguage":"ko-KR","nickName":"kim",
                 "emails":[{"primary":true,"type":"work","value":"%s"}],
                 "name":{"formatted":"Kim Lee","familyName":"Lee","givenName":"Kim"},
                 "addresses":[{"type":"work","locality":"Seoul","country":"KR"}],
                 "%s":{"employeeNumber":"E-1","department":"Finance","manager":{"value":"boss@contoso.example"}}}"""
                .formatted(ENTERPRISE, userName, userName, ENTERPRISE)), 201);
        assertThat(made.path("schemas")).extracting(JsonNode::asText).contains(ENTERPRISE);
        assertThat(attributes.claims(userName)).containsEntry("dept", "Finance").containsEntry("title", "Analyst")
                .containsEntry("workEmail", userName).containsEntry("manager", "boss@contoso.example")
                .doesNotContainKeys("employeeNumber", "nickName", "preferredLanguage");

        // Filter for an existing user by externalId — and one that is not there.
        JsonNode byExternal = scim.ok(scim.scim("GET", "/Users?filter=" + q("externalId eq \"b6a5f1e2\""), null), 200);
        assertThat(byExternal.path("Resources")).extracting(r -> r.path("id").asText()).containsExactly(userName);
        assertThat(scim.ok(scim.scim("GET", "/Users?filter=" + q("externalId eq \"B6A5F1E2\""), null), 200)
                .path("totalResults").asInt()).as("externalId is case-exact").isZero();

        // PATCH with a path, Replace capitalised.
        JsonNode patched = scim.ok(scim.scim("PATCH", "/Users/" + userName, """
                {%s,"Operations":[
                 {"op":"Replace","path":"title","value":"Lead"},
                 {"op":"Replace","path":"name.givenName","value":"Kimberly"},
                 {"op":"Replace","path":"emails[type eq \\"work\\"].value","value":"kim@contoso.example"},
                 {"op":"Replace","path":"%s:department","value":"Treasury"},
                 {"op":"Add","path":"phoneNumbers[type eq \\"work\\"].value","value":"+82-2-000-0000"}]}"""
                .formatted(PATCH_OP, ENTERPRISE)), 200);
        assertThat(patched.path("title").asText()).isEqualTo("Lead");
        assertThat(patched.path("name").path("givenName").asText()).isEqualTo("Kimberly");
        assertThat(patched.path("name").path("familyName").asText()).as("the other sub-attributes stay")
                .isEqualTo("Lee");
        assertThat(patched.path(ENTERPRISE).path("employeeNumber").asText()).isEqualTo("E-1");
        assertThat(patched.path("phoneNumbers").get(0).path("value").asText()).isEqualTo("+82-2-000-0000");
        assertThat(attributes.claims(userName)).containsEntry("title", "Lead").containsEntry("dept", "Treasury")
                .containsEntry("workEmail", "kim@contoso.example");

        // PATCH with no path — dotted and extension keys in the value.
        scim.ok(scim.scim("PATCH", "/Users/" + userName, """
                {%s,"Operations":[{"op":"Replace","value":{"displayName":"Kimberly Lee",
                 "name.familyName":"Park","%s:department":"Audit"}}]}""".formatted(PATCH_OP, ENTERPRISE)), 200);
        assertThat(accounts.require(userName).name()).isEqualTo("Kimberly Lee");
        assertThat(attributes.claims(userName)).containsEntry("dept", "Audit");
        JsonNode read = scim.ok(scim.scim("GET", "/Users/" + userName, null), 200);
        assertThat(read.path("name").path("familyName").asText()).isEqualTo("Park");
        assertThat(read.path("addresses").get(0).path("locality").asText()).as("what the IdP sent reads back")
                .isEqualTo("Seoul");

        // Remove an extension attribute; disable and enable with active as a string.
        scim.ok(scim.scim("PATCH", "/Users/" + userName, """
                {%s,"Operations":[{"op":"Remove","path":"%s:manager"}]}""".formatted(PATCH_OP, ENTERPRISE)), 200);
        assertThat(attributes.claims(userName)).doesNotContainKey("manager");
        JsonNode disabled = scim.ok(scim.scim("PATCH", "/Users/" + userName, """
                {%s,"Operations":[{"op":"Replace","path":"active","value":"False"}]}""".formatted(PATCH_OP)), 200);
        assertThat(disabled.path("active").asBoolean()).isFalse();
        assertThat(accounts.usable(userName)).isEmpty();
        scim.ok(scim.scim("PATCH", "/Users/" + userName, """
                {%s,"Operations":[{"op":"Replace","path":"active","value":"True"}]}""".formatted(PATCH_OP)), 200);
        assertThat(accounts.usable(userName)).isPresent();

        // userName is the account's id and does not move.
        scim.error(scim.scim("PATCH", "/Users/" + userName, """
                {%s,"Operations":[{"op":"Replace","path":"userName","value":"other@contoso.example"}]}"""
                .formatted(PATCH_OP)), 400, "mutability");
        scim.error(scim.scim("PATCH", "/Users/" + userName, """
                {%s,"Operations":[{"op":"Replace","path":"active","value":"maybe"}]}""".formatted(PATCH_OP)), 400,
                "invalidValue");

        scim.ok(scim.scim("DELETE", "/Users/" + userName, null), 204);
        assertThat(attributes.claims(userName)).as("deleting the account takes its attributes").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_scim_user", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = ?",
                Integer.class, ScimUsers.TEXT_TYPE)).isZero();
    }

    @Test
    void entraGroupValidatorSequence() throws Exception {
        String a = user("a@contoso.example");
        String b = user("b@contoso.example");

        JsonNode made = scim.ok(scim.scim("POST", "/Groups", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:Group"],"externalId":"9f2c-41d0",
                 "displayName":"Finance Team","members":[]}"""), 201);
        String id = made.path("id").asText();
        assertThat(made.path("externalId").asText()).isEqualTo("9f2c-41d0");

        scim.ok(scim.scim("PATCH", "/Groups/" + id, """
                {%s,"Operations":[{"op":"Add","path":"members","value":[{"value":"%s"},{"value":"%s"}]}]}"""
                .formatted(PATCH_OP, a, b)), 200);
        JsonNode removed = scim.ok(scim.scim("PATCH", "/Groups/" + id, """
                {%s,"Operations":[{"op":"Remove","path":"members","value":[{"value":"%s"}]}]}"""
                .formatted(PATCH_OP, a)), 200);
        assertThat(removed.path("members")).extracting(m -> m.path("value").asText()).containsExactly(b);

        scim.ok(scim.scim("PATCH", "/Groups/" + id, """
                {%s,"Operations":[{"op":"Replace","path":"displayName","value":"Finance Ops"}]}"""
                .formatted(PATCH_OP)), 200);
        assertThat(jdbc.queryForObject("SELECT idp_key FROM quring_group WHERE group_id = ?", String.class,
                Long.valueOf(id))).as("the IdP still names it by its externalId").isEqualTo("9f2c-41d0");

        JsonNode byExternal = scim.ok(scim.scim("GET", "/Groups?excludedAttributes=members&filter="
                + q("externalId eq \"9f2c-41d0\""), null), 200);
        assertThat(byExternal.path("Resources")).hasSize(1);
        assertThat(byExternal.path("Resources").get(0).has("members")).isFalse();
        JsonNode byName = scim.ok(scim.scim("GET", "/Groups?filter=" + q("displayName eq \"finance ops\""), null),
                200);
        assertThat(byName.path("Resources").get(0).path("members")).hasSize(1);
        assertThat(scim.ok(scim.scim("GET", "/Groups/" + id + "?excludedAttributes=members", null), 200)
                .has("members")).isFalse();

        scim.error(scim.scim("PATCH", "/Groups/" + id, """
                {%s,"Operations":[{"op":"Add","path":"members","value":[{"value":"nobody@contoso.example"}]}]}"""
                .formatted(PATCH_OP)), 400, "invalidValue");
        scim.error(scim.scim("POST", "/Groups", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:Group"],"externalId":"9f2c-41d0",
                 "displayName":"Again"}"""), 409, "uniqueness");

        scim.ok(scim.scim("DELETE", "/Groups/" + id, null), 204);
        scim.error(scim.scim("GET", "/Groups/" + id, null), 404, null);
    }

    @Test
    void anExternalIdEqualToTheNameStaysTheIdpsValueWhenTheGroupIsRenamed() throws Exception {
        JsonNode made = scim.ok(scim.scim("POST", "/Groups", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:Group"],"externalId":"Finance",
                 "displayName":"Finance"}"""), 201);
        String id = made.path("id").asText();
        assertThat(made.path("externalId").asText()).isEqualTo("Finance");

        scim.ok(scim.scim("PATCH", "/Groups/" + id, """
                {%s,"Operations":[{"op":"Replace","path":"displayName","value":"Finance Ops"}]}"""
                .formatted(PATCH_OP)), 200);
        assertThat(jdbc.queryForObject("SELECT idp_key FROM quring_group WHERE group_id = ?", String.class,
                Long.valueOf(id))).isEqualTo("Finance");
        JsonNode byExternal = scim.ok(scim.scim("GET", "/Groups?filter=" + q("externalId eq \"Finance\""), null),
                200);
        assertThat(byExternal.path("Resources")).extracting(g -> g.path("id").asText()).containsExactly(id);
        scim.error(scim.scim("POST", "/Groups", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:Group"],"externalId":"Finance",
                 "displayName":"Finance"}"""), 409, "uniqueness");
    }

    private String user(String userName) throws Exception {
        return scim.ok(scim.scim("POST", "/Users", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],"userName":"%s","active":true,
                 "displayName":"%s"}""".formatted(userName, userName)), 201).path("id").asText();
    }

    private static String q(String filter) {
        return URLEncoder.encode(filter, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
