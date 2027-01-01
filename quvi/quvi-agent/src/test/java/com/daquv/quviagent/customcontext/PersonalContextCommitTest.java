package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.account.People;
import com.daquv.quviagent.identity.TestPeople;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a person's own items are undone by their linear commits: a commit is the whole set, none is taken when
 * nothing changed since the last, and restoring is forward — what was deleted since comes back, what was created since
 * goes, on/off is the commit's, and the state just before is committed first so a restore can itself be undone; it
 * works with the personal context setting off. Commits are per person and only the latest 50 are kept, their
 * snapshots with them. Deleting the account removes its items and commits, the person's items that load only on the
 * data surface included.
 *
 * Rule: ACC-I18, ACC-C5, ACC-C13
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class PersonalContextCommitTest {

    private static final String COMMITS = "/api/custom-context/personal/commits";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private People people;

    private CustomContextApiCalls api;

    @BeforeEach
    void setUp() {
        CustomContextApiCalls.clean(jdbc);
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        CustomContextApiCalls.person(jdbc, "bob", 1L);
        CustomContextApiCalls.person(jdbc, "root", 1L, "SYSTEM_ADMIN");
        CustomContextApiCalls.person(jdbc, "acc", 1L, "ACCESS_ADMIN");
        api = new CustomContextApiCalls(mvc);
    }

    private JsonNode commit(String who) throws Exception {
        return api.ok(api.post(who, COMMITS, null));
    }

    private Map<String, JsonNode> items(String who) throws Exception {
        Map<String, JsonNode> out = new TreeMap<>();
        for (JsonNode item : api.ok(api.get(who, "/api/custom-context")).path("personal")) {
            out.put(item.path("name").asText(), item);
        }
        return out;
    }

    @Test
    void restoreIsForward_revivingTheDeletedAndRemovingTheCreated() throws Exception {
        String kept = api.personal("ann", "SKILL", "Totals", "when totals", "add a total row");
        String gone = api.personal("ann", "MEMORY", "Integers", null, "integers only");
        long at = commit("ann").path("commit").path("id").asLong();

        api.post("ann", "/api/custom-context/personal/" + kept, Map.of("description", "when sums", "body", "changed"));
        api.post("ann", "/api/custom-context/personal/" + kept + "/active", Map.of("on", false));
        api.post("ann", "/api/custom-context/personal/" + gone + "/delete", null);
        api.personal("ann", "MEMORY", "Later", null, "made after the commit");

        JsonNode restored = api.ok(api.post("ann", COMMITS + "/" + at + "/restore", null));

        assertThat(restored.path("commit").path("trigger").asText()).isEqualTo("RESTORE");
        assertThat(restored.path("commit").path("restoredFrom").asLong()).isEqualTo(at);
        Map<String, JsonNode> now = items("ann");
        assertThat(now.keySet()).containsExactly("Integers", "Totals");
        assertThat(now.get("Totals").path("body").asText()).isEqualTo("add a total row");
        assertThat(now.get("Totals").path("description").asText()).isEqualTo("when totals");
        assertThat(now.get("Totals").path("on").asBoolean()).isTrue();
        assertThat(now.get("Totals").path("kind").asText()).isEqualTo("SKILL");
        assertThat(now.get("Integers").path("body").asText()).isEqualTo("integers only");
    }

    @Test
    void aRestoreIsItselfRestorable() throws Exception {
        api.personal("ann", "MEMORY", "First", null, "a");
        long first = commit("ann").path("commit").path("id").asLong();
        api.personal("ann", "MEMORY", "Second", null, "b");

        api.ok(api.post("ann", COMMITS + "/" + first + "/restore", null));
        JsonNode log = api.ok(api.get("ann", COMMITS)).path("commits");
        long beforeRestore = -1;
        for (JsonNode c : log) {
            if (c.path("trigger").asText().equals("BEFORE_RESTORE")) {
                beforeRestore = c.path("id").asLong();
            }
        }
        api.ok(api.post("ann", COMMITS + "/" + beforeRestore + "/restore", null));

        assertThat(items("ann").keySet()).containsExactly("First", "Second");
    }

    @Test
    void nothingChanged_noNewCommit() throws Exception {
        api.personal("ann", "MEMORY", "m", null, "a");
        assertThat(commit("ann").has("commit")).isTrue();

        assertThat(commit("ann").has("commit")).as("same as the last commit").isFalse();
        assertThat(api.ok(api.get("ann", COMMITS)).path("commits")).hasSize(1);
    }

    @Test
    void restoreWorksWithTheSettingOff() throws Exception {
        api.personal("ann", "MEMORY", "m", null, "a");
        long at = commit("ann").path("commit").path("id").asLong();
        String id = items("ann").get("m").path("id").asText();
        api.post("ann", "/api/custom-context/personal/" + id + "/delete", null);
        CustomContextApiCalls.personalContext(jdbc, false);

        api.ok(api.post("ann", COMMITS + "/" + at + "/restore", null));

        assertThat(items("ann").keySet()).containsExactly("m");
    }

    @Test
    void onlyTheMostRecent50AreKept_andTheirSnapshotsGoWithThem() throws Exception {
        String id = api.personal("ann", "MEMORY", "m", null, "v0");
        for (int i = 1; i <= 52; i++) {
            api.post("ann", "/api/custom-context/personal/" + id, Map.of("body", "v" + i));
            commit("ann");
        }

        List<Long> ids = new ArrayList<>();
        api.ok(api.get("ann", COMMITS)).path("commits").forEach(c -> ids.add(c.path("id").asLong()));
        assertThat(ids).hasSize(50);
        assertThat(ids.get(0)).as("newest first").isEqualTo(52L);
        assertThat(ids.get(49)).isEqualTo(3L);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT field_name) FROM quvi_text_store"
                + " WHERE entity_type = 'CUSTOM_CONTEXT_COMMIT' AND entity_id = 'ann' AND field_name LIKE 'snap:%'",
                Integer.class)).isEqualTo(50);
        assertThat(api.post("ann", COMMITS + "/1/restore", null).getStatus()).as("a dropped commit").isEqualTo(404);
    }

    @Test
    void commitsArePerPerson() throws Exception {
        api.personal("ann", "MEMORY", "anns", null, "a");
        api.personal("bob", "MEMORY", "bobs", null, "b");
        commit("ann");
        long bobs = commit("bob").path("commit").path("id").asLong();

        assertThat(api.ok(api.get("ann", COMMITS)).path("commits")).hasSize(1);
        assertThat(api.ok(api.get("ann", COMMITS)).path("commits").get(0).path("names"))
                .extracting(JsonNode::asText).containsExactly("anns");
        api.personal("ann", "MEMORY", "more", null, "c");
        api.ok(api.post("ann", COMMITS + "/" + bobs + "/restore", null));
        assertThat(items("ann").keySet()).as("ann's own commit of the same number").containsExactly("anns");
        assertThat(items("bob").keySet()).containsExactly("bobs");
    }

    @Test
    void deletingTheAccountRemovesItsItemsAndCommits_thoseOnTheDataSurfaceToo() throws Exception {
        api.personal("ann", "MEMORY", "m", null, "a");
        QuviRows.memory(jdbc, 9_200_001L, "ann", "for queries", "NL2SQL", "SCHEMA_LINKING,SQL_AGENT,LABEL", true, "q");
        commit("ann");
        api.personal("bob", "MEMORY", "b", null, "b");

        people.delete("acc", "ann");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_agent_custom_context WHERE owner_key = 'ann'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_text_store WHERE entity_type = 'CUSTOM_CONTEXT_COMMIT'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_text_store WHERE entity_type = 'AGENT_CUSTOM_CONTEXT'",
                Integer.class)).as("bob's body only").isEqualTo(1);
    }
}
