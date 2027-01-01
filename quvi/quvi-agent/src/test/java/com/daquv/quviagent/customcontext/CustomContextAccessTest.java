package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — who reads and writes quring's memories and skills, at the HTTP door: every person reads the
 * organization's items and none writes them except by an Approval Request, which needs
 * {@code quring.shared-context.write}; a person reads and writes their own; another person's are opened only by a
 * Universe Admin of that person's Universe, never by naming yourself, and an id outside the named owner's items is not
 * reached; no token is 401 and an account that is not usable gets nothing.
 *
 * Rule: ACC-C16, ACC-I16, ACC-I17, ACC-C7
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class CustomContextAccessTest {

    private static final String PEOPLE = "/api/admin/custom-context/people/";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private CustomContextApiCalls api;

    @BeforeEach
    void setUp() {
        CustomContextApiCalls.clean(jdbc);
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        CustomContextApiCalls.person(jdbc, "bob", 1L);
        CustomContextApiCalls.person(jdbc, "uma", 1L, "UNIVERSE_ADMIN");
        CustomContextApiCalls.person(jdbc, "otto", 2L, "UNIVERSE_ADMIN");
        CustomContextApiCalls.person(jdbc, "root", null, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        api = new CustomContextApiCalls(mvc);
    }

    @Test
    void everyPersonReadsTheOrganizationsItems_andOnlyTheirOwnPersonalOnes() throws Exception {
        api.personal("ann", "MEMORY", "anns", null, "ANN-BODY");
        api.personal("bob", "MEMORY", "bobs", null, "BOB-BODY");

        JsonNode anns = api.ok(api.get("ann", "/api/custom-context"));

        assertThat(anns.path("personal")).extracting(i -> i.path("name").asText()).containsExactly("anns");
        assertThat(anns.toString()).doesNotContain("BOB-BODY");
        assertThat(anns.path("canWriteOrganization").asBoolean()).isFalse();
        assertThat(anns.path("canApprove").asBoolean()).isFalse();
        assertThat(anns.path("personalEnabled").asBoolean()).isTrue();
        assertThat(anns.has("organization")).isTrue();
        assertThat(api.ok(api.get("root", "/api/custom-context")).path("canWriteOrganization").asBoolean()).isTrue();
    }

    @Test
    void aPersonWithNoRoleAndNoUniverseMakesChangesTurnsOffAndDeletesTheirOwn() throws Exception {
        CustomContextApiCalls.person(jdbc, "new", null);
        String id = api.personal("new", "SKILL", "mine", "when asked", "v1");
        String item = "/api/custom-context/personal/" + id;

        assertThat(api.ok(api.post("new", item, Map.of("description", "when asked", "body", "v2"))).path("body").asText())
                .isEqualTo("v2");
        assertThat(api.post("new", item + "/active", Map.of("on", false)).getStatus()).isEqualTo(200);
        assertThat(api.post("new", item + "/active", Map.of("on", true)).getStatus()).isEqualTo(200);
        assertThat(api.ok(api.get("bob", "/api/custom-context")).toString()).doesNotContain("mine");
        assertThat(api.post("new", item + "/delete", null).getStatus()).isEqualTo(204);
        assertThat(api.ok(api.get("new", "/api/custom-context")).path("personal")).isEmpty();
    }

    @Test
    void writingTheOrganizationsItemsNeedsTheWritePermission() throws Exception {
        MockHttpServletResponse refused = api.post("ann", "/api/custom-context/organization/changes",
                Map.of("action", "CREATE", "kind", "MEMORY", "name", "m", "body", "b"));
        assertThat(refused.getStatus()).isEqualTo(403);

        TestPermissions.grant(jdbc, "ann", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        assertThat(api.post("ann", "/api/custom-context/organization/changes",
                Map.of("action", "CREATE", "kind", "MEMORY", "name", "m", "body", "b")).getStatus()).isEqualTo(200);
    }

    @Test
    void anItemOfAnotherOwnerIsNotReachedThroughTheOwnDoor() throws Exception {
        String bobs = api.personal("bob", "MEMORY", "bobs", null, "b");

        assertThat(api.post("ann", "/api/custom-context/personal/" + bobs, Map.of("body", "x")).getStatus())
                .isEqualTo(404);
        assertThat(api.post("ann", "/api/custom-context/personal/" + bobs + "/active", Map.of("on", false))
                .getStatus()).isEqualTo(404);
        assertThat(api.post("ann", "/api/custom-context/personal/" + bobs + "/delete", null).getStatus())
                .isEqualTo(404);
        assertThat(api.ok(api.get("bob", "/api/custom-context")).path("personal").get(0).path("body").asText())
                .isEqualTo("b");
    }

    @Test
    void aUniverseAdminOfThePersonsUniverseOpensAndWritesTheirItems() throws Exception {
        String bobs = api.personal("bob", "SKILL", "bobs", "when", "b");

        JsonNode opened = api.ok(api.get("uma", PEOPLE + "bob"));
        assertThat(opened.path("personal")).extracting(i -> i.path("name").asText()).containsExactly("bobs");

        JsonNode renamed = api.ok(api.post("uma", PEOPLE + "bob/" + bobs,
                Map.of("name", "Renamed", "description", "when x", "body", "c")));
        assertThat(renamed.path("name").asText()).isEqualTo("Renamed");
        // quvi-data 의 줄은 고친 사람을 지니지 않는다 — 누가 고쳤는지는 감사가 말한다.
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE target = ? AND reason = 'edit'",
                String.class, "custom-context:person:" + bobs)).containsExactly("uma");
        assertThat(api.ok(api.post("uma", PEOPLE + "bob", Map.of("kind", "MEMORY", "name", "added", "body", "d")))
                .path("item").path("owner").asText()).isEqualTo("PERSON");
        assertThat(api.ok(api.get("bob", "/api/custom-context")).path("personal")).hasSize(2);
        assertThat(api.post("uma", PEOPLE + "bob/" + bobs + "/delete", null).getStatus()).isEqualTo(204);
    }

    @Test
    void anotherUniversesAdmin_orSomeoneWithoutTheRole_isRefused() throws Exception {
        api.personal("bob", "MEMORY", "bobs", null, "b");

        assertThat(api.get("otto", PEOPLE + "bob").getStatus()).isEqualTo(403);
        assertThat(api.get("ann", PEOPLE + "bob").getStatus()).isEqualTo(403);
        assertThat(api.get("root", PEOPLE + "bob").getStatus()).as("System Admin is not the role").isEqualTo(403);
        assertThat(api.post("otto", PEOPLE + "bob", Map.of("kind", "MEMORY", "name", "x", "body", "y")).getStatus())
                .isEqualTo(403);
    }

    @Test
    void namingYourselfIsRefusedFromOpeningOnward() throws Exception {
        String own = api.personal("uma", "MEMORY", "mine", null, "b");

        MockHttpServletResponse opened = api.get("uma", PEOPLE + "uma");
        assertThat(opened.getStatus()).isEqualTo(400);
        assertThat(CustomContextApiCalls.code(opened)).isEqualTo("customContext.ownItems");
        assertThat(api.post("uma", PEOPLE + "uma/" + own, Map.of("body", "x")).getStatus()).isEqualTo(400);
        assertThat(api.post("uma", PEOPLE + "uma/" + own + "/delete", null).getStatus()).isEqualTo(400);
    }

    @Test
    void anIdOutsideTheNamedOwnersItemsIsNotReached() throws Exception {
        String anns = api.personal("ann", "MEMORY", "anns", null, "a");

        assertThat(api.post("uma", PEOPLE + "bob/" + anns, Map.of("body", "x")).getStatus()).isEqualTo(404);
        assertThat(api.post("uma", PEOPLE + "bob/" + anns + "/delete", null).getStatus()).isEqualTo(404);
    }

    @Test
    void noTokenIs401_andAnAccountThatIsNotUsableGetsNothing() throws Exception {
        assertThat(api.get(null, "/api/custom-context").getStatus()).isEqualTo(401);

        jdbc.update("UPDATE quvi_user SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = 'ann'");
        assertThat(api.get("ann", "/api/custom-context").getStatus()).isEqualTo(403);
    }
}
