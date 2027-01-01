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
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — one memory is on per node, and skills may be many: turning a person's memory on (or registering one, which
 * is turning it on) turns off that person's memory that was on at the same node and says which — a memory of theirs that
 * loads only on the data surface shares no node with the Orchestrator and stays on; skills, another person's memory and
 * the organization's are not touched. Turning one off tidies nothing. An organization memory turned on by an approved
 * Approval Request turns off the organization memory that was on.
 *
 * Rule: ACC-I7c, ACC-A7
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class MemoryIsOnePerNodeTest {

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
        CustomContextApiCalls.person(jdbc, "root", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        CustomContextApiCalls.person(jdbc, "sam", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "sam");
        CustomContextApiCalls.person(jdbc, "wes", 1L);
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        api = new CustomContextApiCalls(mvc);
    }

    private Map<String, Boolean> onByName(String who) throws Exception {
        Map<String, Boolean> out = new HashMap<>();
        for (JsonNode item : api.ok(api.get(who, "/api/custom-context")).path("personal")) {
            out.put(item.path("name").asText(), item.path("on").asBoolean());
        }
        return out;
    }

    @Test
    void registeringAMemory_turnsOffTheOneThatWasOn() throws Exception {
        api.personal("ann", "MEMORY", "first", null, "a");

        JsonNode second = api.ok(api.post("ann", "/api/custom-context/personal",
                Map.of("kind", "MEMORY", "name", "second", "body", "b")));

        assertThat(second.path("turnedOff")).extracting(JsonNode::asText).containsExactly("first");
        assertThat(onByName("ann")).containsEntry("first", false).containsEntry("second", true);
    }

    @Test
    void turningAMemoryOn_turnsOffTheOther_andSaysWhich() throws Exception {
        String first = api.personal("ann", "MEMORY", "first", null, "a");
        api.personal("ann", "MEMORY", "second", null, "b");

        JsonNode turned = api.ok(api.post("ann", "/api/custom-context/personal/" + first + "/active",
                Map.of("on", true)));

        assertThat(turned.path("turnedOff")).extracting(JsonNode::asText).containsExactly("second");
        assertThat(onByName("ann")).containsEntry("first", true).containsEntry("second", false);
    }

    @Test
    void skills_stayOnTogether_andAreNotTouchedByAMemorySelection() throws Exception {
        api.personal("ann", "SKILL", "s1", "when one", "a");
        api.personal("ann", "SKILL", "s2", "when two", "b");
        api.personal("ann", "MEMORY", "m", null, "c");

        assertThat(onByName("ann")).containsEntry("s1", true).containsEntry("s2", true).containsEntry("m", true);
    }

    @Test
    void aMemoryThatLoadsOnlyOnTheDataSurface_staysOn_andOneReachingTheOrchestratorIsTurnedOff() throws Exception {
        QuviRows.memory(jdbc, 9_000_001L, "ann", "for queries", "NL2SQL", "SCHEMA_LINKING,SQL_AGENT,LABEL", true, "q");
        QuviRows.memory(jdbc, 9_000_051L, "ann", "for answers", "NL2SQL", "SQL_AGENT,ORCHESTRATOR", true, "a");

        JsonNode mine = api.ok(api.post("ann", "/api/custom-context/personal",
                Map.of("kind", "MEMORY", "name", "mine", "body", "m")));

        assertThat(mine.path("turnedOff")).extracting(JsonNode::asText).containsExactly("for answers");
        assertThat(QuviRows.status(jdbc, 9_000_001L)).isEqualTo("ACTIVE");
        assertThat(QuviRows.status(jdbc, 9_000_051L)).isEqualTo("DEACTIVE");
    }

    @Test
    void anotherOwner_isNotTouched() throws Exception {
        api.personal("bob", "MEMORY", "bobs", null, "a");
        api.personal("ann", "MEMORY", "anns", null, "b");

        assertThat(onByName("bob")).containsEntry("bobs", true);
    }

    @Test
    void turningOneOff_doesNotTidyTheRest() throws Exception {
        String first = api.personal("ann", "MEMORY", "first", null, "a");
        api.personal("ann", "MEMORY", "second", null, "b");
        api.personal("ann", "MEMORY", "third", null, "c");
        // 켜기 전부터 여럿이 켜져 있던 상태 — 읽을 때 하나로 자르지 않으므로 그대로 둔다.
        jdbc.update("UPDATE quvi_agent_custom_context SET status = 'ACTIVE'");

        JsonNode off = api.ok(api.post("ann", "/api/custom-context/personal/" + first + "/active", Map.of("on", false)));

        assertThat(off.path("turnedOff")).isEmpty();
        assertThat(onByName("ann")).containsEntry("first", false).containsEntry("second", true)
                .containsEntry("third", true);
    }

    @Test
    void anApprovedOrganizationMemoryOn_turnsOffTheOrganizationMemoryThatWasOn() throws Exception {
        String a = approvedCreate("Org A", true);
        String b = approvedCreate("Org B", false);

        Map<String, Object> on = new HashMap<>(Map.of("action", "ON", "itemId", b));
        String change = api.ok(api.post("wes", "/api/custom-context/organization/changes", on)).path("id").asText();
        api.ok(api.post("sam", "/api/custom-context/organization/changes/" + change + "/approve", null));

        Map<String, Boolean> organization = new HashMap<>();
        for (JsonNode item : api.ok(api.get("ann", "/api/custom-context")).path("organization")) {
            organization.put(item.path("id").asText(), item.path("on").asBoolean());
        }
        assertThat(organization).containsEntry(a, false).containsEntry(b, true);
    }

    private String approvedCreate(String name, boolean on) throws Exception {
        // System Admin 은 자기 변경을 곧바로 적용한다.
        return api.ok(api.post("root", "/api/custom-context/organization/changes",
                Map.of("action", "CREATE", "kind", "MEMORY", "name", name, "body", "body of " + name, "on", on)))
                .path("itemId").asText();
    }
}
