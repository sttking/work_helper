package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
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
import com.fasterxml.jackson.databind.JsonNode;

import com.daquv.quviagent.permission.TestPermissions;

/**
 * invariant — the personal context setting gates person-owned items only, and while it is off it refuses their
 * registration instead of storing what would not load; organization-owned items ignore it. Registration checks are one
 * for every owner: the body cap is keyed on the owner (the person's 2000 characters, the organization's 8000), an
 * application condition is held to 1024 characters and 4000 UTF-8 bytes, a name to 200 UTF-8 bytes, a name is stripped
 * of what would break the list and is unique within its owner with case ignored, and a skill may not take a Product
 * skill's name. A person's names are one set with their items on the data surface.
 *
 * Rule: ACC-C1, ACC-I3, ACC-I3-S, ACC-I10, ACC-I5e, ACC-I25
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class CustomContextOwnerAxisTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    private CustomContextApiCalls api;

    @BeforeEach
    void setUp() {
        CustomContextApiCalls.clean(jdbc);
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        CustomContextApiCalls.person(jdbc, "root", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        api = new CustomContextApiCalls(mvc);
    }

    private static Map<String, Object> item(String kind, String name, String description, String body) {
        Map<String, Object> m = new HashMap<>();
        m.put("kind", kind);
        m.put("name", name);
        m.put("description", description);
        m.put("body", body);
        return m;
    }

    private MockHttpServletResponse register(String body) throws Exception {
        return api.post("ann", "/api/custom-context/personal", item("MEMORY", "Integers", null, body));
    }

    private MockHttpServletResponse request(Map<String, Object> change) throws Exception {
        change.put("action", "CREATE");
        return api.post("root", "/api/custom-context/organization/changes", change);
    }

    @Test
    void settingOff_refusesPersonOwnedRegistration() throws Exception {
        CustomContextApiCalls.personalContext(jdbc, false);

        MockHttpServletResponse refused = register("integers only");

        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(CustomContextApiCalls.code(refused)).isEqualTo("customContext.personalContextOff");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_agent_custom_context", Integer.class)).isZero();
    }

    @Test
    void withNoSettingSaved_acceptsPersonOwnedRegistration_bornOn() throws Exception {
        JsonNode registered = api.ok(register("integers only"));

        assertThat(registered.path("item").path("owner").asText()).isEqualTo("PERSON");
        assertThat(registered.path("item").path("on").asBoolean()).isTrue();
        assertThat(registered.path("item").path("body").asText()).isEqualTo("integers only");
    }

    @Test
    void settingOff_stillAcceptsAnOrganizationRequest() throws Exception {
        CustomContextApiCalls.personalContext(jdbc, false);

        assertThat(request(item("MEMORY", "House style", null, "use the fiscal year")).getStatus()).isEqualTo(200);
    }

    @Test
    void allFourCellsAreOpen() throws Exception {
        assertThat(api.personal("ann", "MEMORY", "m", null, "b")).isNotBlank();
        assertThat(api.personal("ann", "SKILL", "s", "when asked for totals", "b")).isNotBlank();
        assertThat(request(item("MEMORY", "om", null, "b")).getStatus()).isEqualTo(200);
        assertThat(request(item("SKILL", "os", "when asked for totals", "b")).getStatus()).isEqualTo(200);
    }

    @Test
    void bodyCapsAreKeyedOnOwner() throws Exception {
        String person = "x".repeat(2001);
        String organization = "x".repeat(8001);

        MockHttpServletResponse personOver = register(person);
        assertThat(personOver.getStatus()).isEqualTo(400);
        assertThat(CustomContextApiCalls.code(personOver)).isEqualTo("customContext.bodyTooLong");
        assertThat(register("x".repeat(2000)).getStatus()).isEqualTo(200);

        assertThat(CustomContextApiCalls.code(request(item("MEMORY", "big", null, organization))))
                .isEqualTo("customContext.bodyTooLong");
        assertThat(request(item("MEMORY", "big", null, person)).getStatus())
                .as("the organization's cap is wider").isEqualTo(200);
    }

    @Test
    void anApplicationConditionIsHeldTo1024CharactersAnd4000Bytes() throws Exception {
        assertThat(api.post("ann", "/api/custom-context/personal", item("SKILL", "s", "가".repeat(1024), "b"))
                .getStatus()).as("1024 three-byte characters fit").isEqualTo(200);
        assertThat(CustomContextApiCalls.code(api.post("ann", "/api/custom-context/personal",
                item("SKILL", "t", "a".repeat(1025), "b")))).isEqualTo("customContext.conditionTooLong");
        // 4 바이트 문자 1001 개 = 1001 자지만 4004 바이트.
        assertThat(CustomContextApiCalls.code(api.post("ann", "/api/custom-context/personal",
                item("SKILL", "u", "😀".repeat(1001), "b")))).isEqualTo("customContext.conditionTooLong");
        assertThat(CustomContextApiCalls.code(api.post("ann", "/api/custom-context/personal",
                item("SKILL", "v", " ", "b")))).isEqualTo("customContext.conditionRequired");
    }

    @Test
    void aNameIsHeldTo200BytesAndStrippedOfWhatBreaksTheList() throws Exception {
        assertThat(CustomContextApiCalls.code(api.post("ann", "/api/custom-context/personal",
                item("MEMORY", "가".repeat(67), null, "b")))).isEqualTo("customContext.nameTooLong");

        JsonNode registered = api.ok(api.post("ann", "/api/custom-context/personal",
                item("SKILL", "  total\n<row>  {x} ", "when asked", "b")));

        assertThat(registered.path("item").path("name").asText()).isEqualTo("total row x");
    }

    @Test
    void aNameIsUniqueWithinItsOwnerWithCaseIgnored() throws Exception {
        CustomContextApiCalls.person(jdbc, "bob", 1L);
        api.personal("ann", "MEMORY", "Integers", null, "b");

        MockHttpServletResponse again = api.post("ann", "/api/custom-context/personal",
                item("SKILL", "integers", "when", "b"));

        assertThat(again.getStatus()).isEqualTo(400);
        assertThat(CustomContextApiCalls.code(again)).isEqualTo("customContext.nameTaken");
        assertThat(api.personal("bob", "MEMORY", "Integers", null, "b")).as("another owner").isNotBlank();
    }

    // 사람의 이름은 data 쪽 memory·skill 과 한 벌이다 — quvi-data 의 화면이 쓴, Orchestrator 에 실리지 않는 줄과도 겹치지 않는다.
    @Test
    void aNameIsUniqueWithTheOwnersItemsOnTheDataSurfaceToo() throws Exception {
        QuviRows.memory(jdbc, 9_100_001L, "ann", "For Queries", "NL2SQL", "SCHEMA_LINKING,SQL_AGENT,LABEL", true, "q");

        MockHttpServletResponse taken = api.post("ann", "/api/custom-context/personal",
                item("MEMORY", "for queries", null, "b"));

        assertThat(CustomContextApiCalls.code(taken)).isEqualTo("customContext.nameTaken");
    }

    @Test
    void aSkillNamedLikeAProductSkill_isRefusedAtRegistration() throws Exception {

        MockHttpServletResponse person = api.post("ann", "/api/custom-context/personal",
                item("SKILL", "canvas reports", "when", "b"));
        MockHttpServletResponse organization = request(item("SKILL", "Canvas Reports", "when", "b"));

        assertThat(CustomContextApiCalls.code(person)).isEqualTo("customContext.productSkillName");
        assertThat(CustomContextApiCalls.code(organization)).isEqualTo("customContext.productSkillName");
        assertThat(api.personal("ann", "MEMORY", "Canvas Reports", null, "b"))
                .as("a memory is not listed, so its name does not collide").isNotBlank();
    }
}
