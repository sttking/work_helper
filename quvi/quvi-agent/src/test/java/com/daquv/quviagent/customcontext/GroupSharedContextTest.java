package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a Group shares its memories and skills with the turns it applies to, those of its members in a
 * conversation standing in a Universe it reaches, or anywhere when it reaches none, and with no other turn. Its items
 * change only through Approval Requests, as organization items do, and are shown to its members and to whoever writes or
 * approves shared items. Each Group is an owner of its own: its names are its own and one memory is on per Group. In the
 * turn's prompt the organization's memory comes first, then one block per Group in name order, then the person's; Group
 * skills follow the organization's. Deleting the Group removes its items and cancels its pending Approval Requests.
 *
 * Rule: ACC-I25, ACC-I26, ACC-C16, PID-I43
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class GroupSharedContextTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CustomContexts contexts;
    @Autowired
    private OrchestratorContextEdits edits;
    @Autowired
    private Groups groups;

    private CustomContextApiCalls api;
    private long sales;
    private long readers;
    private long finance;

    @BeforeEach
    void setUp() throws Exception {
        CustomContextApiCalls.clean(jdbc);
        CustomContextApiCalls.person(jdbc, "ann", null);
        CustomContextApiCalls.person(jdbc, "bob", null);
        CustomContextApiCalls.person(jdbc, "root", null, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        api = new CustomContextApiCalls(mvc);
        sales = GroupRows.group(jdbc, "Sales", 7L);
        readers = GroupRows.group(jdbc, "Readers");
        finance = GroupRows.group(jdbc, "Finance", 8L);
        for (long g : new long[] {sales, readers, finance}) {
            GroupRows.member(jdbc, g, "ann");
        }
        shared(null, "MEMORY", "org", null, "ORG-MEMORY");
        shared(sales, "MEMORY", "notes", null, "SALES-MEMORY");
        shared(sales, "SKILL", "quota", "when quota", "SALES-SKILL");
        shared(readers, "MEMORY", "notes", null, "READERS-MEMORY");
        shared(finance, "MEMORY", "notes", null, "FINANCE-MEMORY");
    }

    private void shared(Long group, String kind, String name, String description, String body) throws Exception {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("action", "CREATE");
        input.put("kind", kind);
        input.put("name", name);
        input.put("description", description);
        input.put("body", body);
        input.put("on", true);
        if (group != null) {
            input.put("groupId", String.valueOf(group));
        }
        // System Admin 은 자기 변경을 곧바로 적용한다.
        api.ok(api.post("root", "/api/custom-context/organization/changes", input));
    }

    @Test
    void aGroupsItemsLoadOnlyForTheTurnsItAppliesTo() {
        TurnCustomContext inSales = contexts.forTurn("ann", 7L);
        assertThat(inSales.organizationMemories()).extracting(TurnCustomContext.Item::body).containsExactly("ORG-MEMORY");
        assertThat(inSales.groupMemories()).extracting(TurnCustomContext.Item::body)
                .as("Group name order: Readers before Sales").containsExactly("READERS-MEMORY", "SALES-MEMORY");
        assertThat(inSales.groupSkills()).extracting(TurnCustomContext.Item::name).containsExactly("quota");

        assertThat(contexts.forTurn("ann", null).groupMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("READERS-MEMORY");
        assertThat(contexts.forTurn("ann", 8L).groupMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("FINANCE-MEMORY", "READERS-MEMORY");
        assertThat(contexts.forTurn("bob", 7L).groupMemories()).as("not a member").isEmpty();

        String block = CustomContextBlock.memories(List.of("ORG-MEMORY"),
                List.of(List.of("READERS-MEMORY"), List.of("SALES-MEMORY")), List.of("ANN-MEMORY"));
        assertThat(block).isEqualTo("# Organization memory\nORG-MEMORY\n\n# Group memory\nREADERS-MEMORY\n\n"
                + "# Group memory\nSALES-MEMORY\n\n# User memory\nANN-MEMORY");
    }

    @Test
    void aGroupsItemsChangeOnlyThroughApprovalRequestsAndAreShownToItsMembers() throws Exception {
        api.ok(api.post("wes", "/api/custom-context/organization/changes", Map.of("action", "CREATE", "kind",
                "SKILL", "name", "pending", "description", "when", "body", "PENDING", "groupId",
                String.valueOf(sales))));
        assertThat(contexts.group(sales)).extracting(i -> i.name()).doesNotContain("pending");
        assertThat(api.post("bob", "/api/custom-context/organization/changes", Map.of("action", "CREATE", "kind",
                "MEMORY", "name", "x", "body", "X", "groupId", String.valueOf(sales))).getStatus()).isEqualTo(403);

        JsonNode anns = api.ok(api.get("ann", "/api/custom-context")).path("groups");
        assertThat(anns).extracting(g -> g.path("name").asText()).containsExactly("Finance", "Readers", "Sales");
        assertThat(api.ok(api.get("bob", "/api/custom-context")).path("groups")).isEmpty();
        assertThat(api.ok(api.get("wes", "/api/custom-context")).path("groups")).hasSize(3);

        // 각 Group 이 따로 한 주인이다 — 같은 이름이 Group 마다 서고, 한 Group 안에서는 하나다.
        assertThat(api.post("root", "/api/custom-context/organization/changes", Map.of("action", "CREATE", "kind",
                "MEMORY", "name", "Notes", "body", "AGAIN", "groupId", String.valueOf(sales))).getStatus())
                .isEqualTo(400);
        shared(sales, "MEMORY", "second", null, "SALES-SECOND");
        assertThat(contexts.forTurn("ann", 7L).groupMemories()).extracting(TurnCustomContext.Item::body)
                .as("turning one on turns the Group's other memory off").containsExactly("READERS-MEMORY",
                        "SALES-SECOND");
    }

    /** Rule: PID-I43 */
    @Test
    void theOrganizationsItemsAreInNoListOfAPersonAGroupTurnedThemOffFor() throws Exception {
        shared(null, "SKILL", "minutes", "when minutes", "ORG-SKILL");
        assertThat(edits.visible("ann", 7L)).extracting(v -> v.name()).contains("org", "minutes");
        GroupRows.restrict(jdbc, finance, "FEATURE_OFF", "ORGANIZATION_CONTEXT");
        GroupRows.member(jdbc, finance, "wes");

        TurnCustomContext anns = contexts.forTurn("ann", 7L);
        assertThat(anns.organizationMemories()).as("off in a Universe that Group does not reach, too").isEmpty();
        assertThat(anns.organizationSkills()).isEmpty();
        assertThat(anns.groupSkills()).extracting(TurnCustomContext.Item::name).containsExactly("quota");
        assertThat(edits.visible("ann", 7L)).extracting(v -> v.body())
                .containsExactlyInAnyOrder("READERS-MEMORY", "SALES-MEMORY", "SALES-SKILL");
        assertThat(api.ok(api.get("ann", "/api/custom-context")).path("organization")).isEmpty();
        assertThat(contexts.skillNameKeysSeenBy("ann", null)).contains("quota").doesNotContain("minutes");

        assertThat(api.ok(api.get("bob", "/api/custom-context")).path("organization")).hasSize(2);
        assertThat(edits.visible("bob", 7L)).extracting(v -> v.body()).containsExactly("ORG-MEMORY", "ORG-SKILL");
        assertThat(contexts.forTurn("wes", null).organizationMemories()).isEmpty();
        assertThat(api.ok(api.get("wes", "/api/custom-context")).path("organization"))
                .as("whoever writes shared items reads them to do it").hasSize(2);
    }

    @Test
    void deletingTheGroupRemovesItsItemsAndCancelsItsPendingRequests() throws Exception {
        String pending = api.ok(api.post("wes", "/api/custom-context/organization/changes", Map.of("action",
                "CREATE", "kind", "MEMORY", "name", "later", "body", "LATER", "groupId", String.valueOf(sales))))
                .path("id").asText();
        TestPermissions.role(jdbc, "acc", "ACCESS_ADMIN");

        groups.delete("acc", String.valueOf(sales));

        assertThat(contexts.group(sales)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_custom_context WHERE owner_key = ?",
                Integer.class, String.valueOf(sales))).isZero();
        assertThat(jdbc.queryForObject("SELECT state_cd FROM quring_custom_context_change WHERE change_id = ?",
                String.class, Long.valueOf(pending))).isEqualTo("CANCELED");
        assertThat(contexts.forTurn("ann", 7L).groupMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("READERS-MEMORY");
    }
}
