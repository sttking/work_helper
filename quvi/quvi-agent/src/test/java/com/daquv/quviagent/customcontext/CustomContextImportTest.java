package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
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

import com.daquv.quviagent.identity.TestPeople;
import com.fasterxml.jackson.databind.JsonNode;

import com.daquv.quviagent.permission.TestPermissions;

/**
 * invariant — a quvi deployment's Orchestrator items are imported once, row by row: an item that did not load at the
 * data surface's Orchestrator (its target agents and loading nodes read as the data surface reads them, a node value
 * never written filled with the agent's receiving nodes) is skipped silently; an item already there with the same
 * kind, body and condition is skipped silently, so running the import again makes nothing twice; a same-named different
 * one is skipped with a warning; universe-owned items become Approval Requests by the importing System Admin for items
 * of the Group the first start made for the file's Universe (registration checks first), applied at once as they
 * approved them since a System Admin holds {@code quring.shared-context.maintain} — with no such Group, or none still
 * standing, or no Universe named, they are skipped with a warning. A user-owned row is skipped silently and registers
 * nothing: quring uses the person's rows on the shared database as they are. Only a System Admin imports a
 * version export.
 *
 * Rule: ACC-C17, ACC-I21, ACC-I22, ACC-I25, ACC-I26, ACC-I29, PID-I33
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class CustomContextImportTest {

    private static final String IMPORT = "/api/admin/custom-context/import";
    private static final String IMPORT_ONE = IMPORT + "?universeId=1";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CustomContexts contexts;

    private CustomContextApiCalls api;

    @BeforeEach
    void setUp() {
        CustomContextApiCalls.clean(jdbc);
        CustomContextApiCalls.person(jdbc, "root", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        CustomContextApiCalls.person(jdbc, "uma", 1L, "UNIVERSE_ADMIN");
        api = new CustomContextApiCalls(mvc);
        // 첫 기동이 Universe 1 을 위해 만든 Group — 그 Universe 의 사람들이 그 구성원이다.
        ones = jdbc.queryForObject("SELECT group_id FROM quring_group WHERE group_nm = 'Universe 1'", Long.class);
        jdbc.update("UPDATE quring_group SET made_for_universe_id = 1 WHERE group_id = ?", ones);
    }

    private long ones;

    private static Map<String, Object> row(String ownerKey, String title, String kind, String status, String body,
                                           String when, String pipelineTypes, String nodes) {
        Map<String, Object> m = new HashMap<>();
        m.put("ownerKey", ownerKey);
        m.put("title", title);
        m.put("kind", kind);
        m.put("status", status);
        m.put("body", body);
        m.put("when", when);
        m.put("pipelineTypes", pipelineTypes);
        m.put("nodes", nodes);
        return m;
    }

    private static Map<String, Object> versionExport(List<Map<String, Object>> global,
                                                     List<Map<String, Object>> semantic) {
        Map<String, Object> m = new HashMap<>();
        m.put("exportedAt", "2026-12-16T00:00:00");
        m.put("customContexts", global);
        m.put("semanticContexts", semantic);
        m.put("prompts", List.of());
        return m;
    }

    @Test
    void universeOwnedItemsReachingTheOrchestratorBecomeRequests_andTheRestAreSkippedSilently()
            throws Exception {
        List<Map<String, Object>> global = new ArrayList<>(List.of(
                row("*", "Orchestrator memory", "MEMORY", "ACTIVE", "answer in won", null, "ORCHESTRATOR", null),
                row("*", "Orchestrator skill", "SKILL", "DEACTIVE", "close steps", "when closing", "ORCHESTRATOR", ""),
                row("*", "Answer rule", null, "ACTIVE", "integers only", null, "NL2SQL", "SQL_AGENT,RESPONDENT"),
                row("*", "Bot only", "MEMORY", "ACTIVE", "x", null, "BOT", null),
                row("*", "SQL only", "MEMORY", "ACTIVE", "x", null, "NL2SQL", null),
                row("*", "Retired node", "MEMORY", "ACTIVE", "x", null, "ORCHESTRATOR", "GONE_NODE")));
        List<Map<String, Object>> semantic = List.of(
                row("*", "Both", "SKILL", "ACTIVE", "y", "when sums", "NL2SQL", "SQL_AGENT,ORCHESTRATOR"));

        JsonNode result = api.ok(api.post("root", IMPORT_ONE, versionExport(global, semantic)));

        assertThat(result.path("requested").asInt()).isEqualTo(4);
        assertThat(result.path("registered").asInt()).isZero();
        assertThat(result.path("skipped").asInt()).isEqualTo(3);
        assertThat(result.path("warnings")).isEmpty();
        // System Admin 은 자기 변경을 곧바로 적용하므로, 신청은 그가 승인한 것으로 남는다.
        JsonNode requests = api.ok(api.get("root", "/api/custom-context/organization/changes?state=APPROVED"))
                .path("changes");
        Map<String, JsonNode> byName = new HashMap<>();
        requests.forEach(c -> byName.put(c.path("name").asText(), c));
        assertThat(byName.keySet()).containsExactlyInAnyOrder("Orchestrator memory", "Orchestrator skill",
                "Answer rule", "Both");
        assertThat(byName.get("Orchestrator memory").path("requestedBy").asText()).isEqualTo("root");
        assertThat(byName.get("Orchestrator memory").path("groupId").asText()).isEqualTo(String.valueOf(ones));
        assertThat(byName.get("Orchestrator memory").path("decidedBy").asText()).isEqualTo("root");
        assertThat(byName.get("Orchestrator memory").path("after").path("on").asBoolean()).isTrue();
        assertThat(byName.get("Orchestrator skill").path("after").path("on").asBoolean()).isFalse();
        assertThat(byName.get("Orchestrator skill").path("after").path("description").asText())
                .isEqualTo("when closing");
        assertThat(byName.get("Answer rule").path("kind").asText()).as("no kind and no condition reads as a memory")
                .isEqualTo("MEMORY");
        assertThat(contexts.forTurn("ann", 1L).groupMemories()).extracting(TurnCustomContext.Item::body)
                .as("the memories that were on; one memory is on per ownership").containsExactly("integers only");
        assertThat(contexts.forTurn("ann", 1L).groupSkills()).extracting(TurnCustomContext.Item::name)
                .containsExactly("Both");
        assertThat(contexts.forTurn("ann", 1L).organizationMemories()).isEmpty();
    }

    @Test
    void runningItAgainMakesNothingTwice_andASameNamedDifferentItemIsWarned() throws Exception {
        Map<String, Object> file = versionExport(List.of(
                row("*", "Orchestrator memory", "MEMORY", "ACTIVE", "answer in won", null, "ORCHESTRATOR", null)),
                List.of());
        api.ok(api.post("root", IMPORT_ONE, file));

        JsonNode again = api.ok(api.post("root", IMPORT_ONE, file));

        assertThat(again.path("requested").asInt()).isZero();
        assertThat(again.path("skipped").asInt()).isEqualTo(1);
        assertThat(again.path("warnings")).isEmpty();
        assertThat(api.ok(api.get("root", "/api/custom-context")).path("groups").get(0).path("items")).hasSize(1);

        JsonNode different = api.ok(api.post("root", IMPORT_ONE, versionExport(List.of(
                row("*", "orchestrator MEMORY", "MEMORY", "ACTIVE", "something else", null, "ORCHESTRATOR", null)),
                List.of())));
        assertThat(different.path("skipped").asInt()).isEqualTo(1);
        assertThat(different.path("warnings").get(0).asText()).contains("orchestrator MEMORY")
                .contains("already exists");
    }

    @Test
    void aUserOwnedRowIsSkippedSilently_andRegistersNothing() throws Exception {

        JsonNode result = api.ok(api.post("root", IMPORT, versionExport(List.of(
                row("ann", "Short", "MEMORY", "ACTIVE", "short answers", null, "ORCHESTRATOR", null)), List.of())));

        assertThat(result.path("requested").asInt()).isZero();
        assertThat(result.path("registered").asInt()).isZero();
        assertThat(result.path("skipped").asInt()).isEqualTo(1);
        assertThat(result.path("warnings")).isEmpty();
        assertThat(api.ok(api.get("ann", "/api/custom-context")).path("personal")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_agent_custom_context", Integer.class)).isZero();
    }

    @Test
    void aUniverseOwnedItemARegistrationCheckRefusesIsSkippedWithItsReason() throws Exception {
        JsonNode result = api.ok(api.post("root", IMPORT_ONE, versionExport(List.of(
                row("*", "Huge", "MEMORY", "ACTIVE", "x".repeat(8001), null, "ORCHESTRATOR", null),
                row("*", "Canvas Report twin", "SKILL", "ACTIVE", "x", "when", "ORCHESTRATOR", null),
                row("*", "Canvas Reports", "SKILL", "ACTIVE", "x", "when", "ORCHESTRATOR", null)), List.of())));

        assertThat(result.path("requested").asInt()).isEqualTo(1);
        assertThat(result.path("skipped").asInt()).isEqualTo(2);
        assertThat(result.path("warnings")).extracting(JsonNode::asText)
                .anySatisfy(w -> assertThat(w).contains("Huge").contains("8000"))
                .anySatisfy(w -> assertThat(w).contains("Canvas Reports").contains("Product skill"));
    }

    @Test
    void aUniverseOwnedItemWithNoGroupMadeForItsUniverseIsSkippedWithAWarning() throws Exception {
        Map<String, Object> file = versionExport(List.of(
                row("*", "Orchestrator memory", "MEMORY", "ACTIVE", "answer in won", null, "ORCHESTRATOR", null)),
                List.of());

        JsonNode unnamed = api.ok(api.post("root", IMPORT, file));
        JsonNode noGroup = api.ok(api.post("root", IMPORT + "?universeId=6", file));
        jdbc.update("UPDATE quring_group SET deleted_at = CURRENT_TIMESTAMP WHERE group_id = ?", ones);
        JsonNode deleted = api.ok(api.post("root", IMPORT_ONE, file));

        for (JsonNode result : List.of(unnamed, noGroup, deleted)) {
            assertThat(result.path("requested").asInt()).isZero();
            assertThat(result.path("skipped").asInt()).isEqualTo(1);
            assertThat(result.path("warnings")).hasSize(1);
        }
        assertThat(noGroup.path("warnings").get(0).asText()).contains("Universe 6");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_custom_context_change", Integer.class))
                .isZero();
    }

    @Test
    void onlyASystemAdminImports_andAFileOfAnotherShapeIsRefused() throws Exception {
        assertThat(api.post("uma", IMPORT, versionExport(List.of(), List.of())).getStatus()).isEqualTo(403);
        assertThat(api.post("ann", IMPORT, versionExport(List.of(), List.of())).getStatus()).isEqualTo(403);
        assertThat(CustomContextApiCalls.code(api.post("root", IMPORT, Map.of("tables", List.of()))))
                .isEqualTo("customContext.invalidFile");
        assertThat(CustomContextApiCalls.code(api.post("root", IMPORT,
                Map.of("format", "quvi.user-custom-context/1", "items", List.of()))))
                .isEqualTo("customContext.invalidFile");
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'CUSTOM_CONTEXT_REFUSED'"
                + " AND target = 'custom-context-import'", String.class)).hasSize(4);
    }

    @Test
    void readingTheNodesAsTheDataSurfaceDoes() {
        assertThat(CustomContextPlacement.reachesOrchestrator("ORCHESTRATOR", null)).isTrue();
        assertThat(CustomContextPlacement.reachesOrchestrator("ORCHESTRATOR", " ")).as("never written: filled").isTrue();
        assertThat(CustomContextPlacement.reachesOrchestrator("NL2SQL,ORCHESTRATOR", "SQL_AGENT")).isFalse();
        assertThat(CustomContextPlacement.reachesOrchestrator(null, "ORCHESTRATOR")).as("no agent reads as NL2SQL")
                .isTrue();
        assertThat(CustomContextPlacement.reachesOrchestrator("NL2SQL", "NODATA_RESPONDENT")).isTrue();
        assertThat(CustomContextPlacement.reachesOrchestrator("BOT", "ORCHESTRATOR")).isFalse();
        assertThat(CustomContextPlacement.reachesOrchestrator("ANALYTICS", null)).isFalse();
        assertThat(CustomContextPlacement.reachesOrchestrator("ORCHESTRATOR", "RETIRED")).as("written, nothing readable")
                .isFalse();
    }
}
