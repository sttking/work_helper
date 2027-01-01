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
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — an organization-owned item changes only through an approved Approval Request: asking stores nothing and
 * loads into no turn; the requester never decides their own request; deciding needs
 * {@code quring.shared-context.approve} (holding write is not enough), read at each decision; only a PENDING request
 * is decided; approving over an item that changed or was deleted since, or a registration whose name is now taken, is
 * refused and leaves the request PENDING; approving stores the change and keeps the item as it stood before; the
 * requester alone cancels. A holder of {@code quring.shared-context.maintain} applies their own change at once, kept
 * as a request they approved and recorded as both; a holder of write alone waits. A PENDING request is shown to its
 * requester and to holders of write or approve, nobody else.
 *
 * Rule: ACC-I26, ACC-I30, ACC-C16, ACC-I25, AP-A2
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class OrganizationApprovalTest {

    private static final String CHANGES = "/api/custom-context/organization/changes";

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
        // root 는 System Admin 이라 쓰기·승인·자기 적용을 모두 쥔다. wes·wil 은 쓰기만 쥐어 신청이 기다린다.
        CustomContextApiCalls.person(jdbc, "root", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        CustomContextApiCalls.person(jdbc, "sam", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "sam");
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        CustomContextApiCalls.person(jdbc, "wes", 1L);
        CustomContextApiCalls.person(jdbc, "wil", 1L);
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        TestPermissions.grant(jdbc, "wil", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        api = new CustomContextApiCalls(mvc);
    }

    private JsonNode ask(String who, Map<String, Object> change) throws Exception {
        return api.ok(api.post(who, CHANGES, change));
    }

    private static Map<String, Object> create(String name, String body) {
        Map<String, Object> m = new HashMap<>();
        m.put("action", "CREATE");
        m.put("kind", "MEMORY");
        m.put("name", name);
        m.put("body", body);
        m.put("on", true);
        return m;
    }

    private static Map<String, Object> on(String action, String itemId) {
        return new HashMap<>(Map.of("action", action, "itemId", itemId));
    }

    private static Map<String, Object> edit(String itemId, String body) {
        return new HashMap<>(Map.of("action", "EDIT", "itemId", itemId, "body", body));
    }

    private MockHttpServletResponse decide(String who, String changeId, String verb) throws Exception {
        return api.post(who, CHANGES + "/" + changeId + "/" + verb, null);
    }

    private String approvedItem(String name, String body) throws Exception {
        String id = ask("wes", create(name, body)).path("id").asText();
        return api.ok(decide("sam", id, "approve")).path("itemId").asText();
    }

    @Test
    void aPendingChangeLoadsNowhere_andApprovingStoresIt() throws Exception {
        JsonNode asked = ask("wes", create("House style", "use the fiscal year"));

        assertThat(asked.path("state").asText()).isEqualTo("PENDING");
        assertThat(asked.has("itemId")).isFalse();
        assertThat(asked.has("before")).isFalse();
        assertThat(asked.path("after").path("body").asText()).isEqualTo("use the fiscal year");
        assertThat(contexts.forTurn("ann").organizationMemories()).isEmpty();
        assertThat(api.ok(api.get("ann", "/api/custom-context")).path("organization")).isEmpty();

        JsonNode approved = api.ok(decide("sam", asked.path("id").asText(), "approve"));

        assertThat(approved.path("state").asText()).isEqualTo("APPROVED");
        assertThat(approved.path("decidedBy").asText()).isEqualTo("sam");
        assertThat(contexts.forTurn("ann").organizationMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("use the fiscal year");
    }

    @Test
    void aMaintainHoldersChangeLoadsAtOnce_recordedAsApprovedByThemselves() throws Exception {
        JsonNode applied = ask("root", create("House style", "use the fiscal year"));

        assertThat(applied.path("state").asText()).isEqualTo("APPROVED");
        assertThat(applied.path("requestedBy").asText()).isEqualTo("root");
        assertThat(applied.path("decidedBy").asText()).isEqualTo("root");
        assertThat(applied.has("itemId")).isTrue();
        assertThat(contexts.forTurn("ann").organizationMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("use the fiscal year");
        String target = "custom-context-change:" + applied.path("id").asText();
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'CUSTOM_CONTEXT_CHANGED'"
                + " AND actor = 'root' AND target = ?", String.class, target)).containsExactlyInAnyOrder("request",
                "approve");

        TestPermissions.grant(jdbc, "wil", CustomContextPermissions.SHARED_CONTEXT_MAINTAIN);
        JsonNode edited = ask("wil", edit(applied.path("itemId").asText(), "use the calendar year"));
        assertThat(edited.path("state").asText()).as("a Custom Role can give it").isEqualTo("APPROVED");
        assertThat(edited.path("before").path("body").asText()).isEqualTo("use the fiscal year");
    }

    @Test
    void aWriteOnlyHolderStillWaits() throws Exception {
        JsonNode asked = ask("wes", create("m", "b"));

        assertThat(asked.path("state").asText()).isEqualTo("PENDING");
        assertThat(asked.has("decidedBy")).isFalse();
        assertThat(contexts.forTurn("ann").organizationMemories()).isEmpty();
    }

    @Test
    void theRequesterNeverDecidesTheirOwnRequest() throws Exception {
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_APPROVE);
        String id = ask("wes", create("m", "b")).path("id").asText();

        assertThat(decide("wes", id, "approve").getStatus()).isEqualTo(403);
        assertThat(decide("wes", id, "decline").getStatus()).isEqualTo(403);
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_MAINTAIN);
        assertThat(decide("wes", id, "approve").getStatus()).as("maintain applies at asking, not by deciding")
                .isEqualTo(403);
        assertThat(api.ok(api.get("wes", CHANGES)).path("changes").get(0).path("state").asText()).isEqualTo("PENDING");
    }

    @Test
    void decidingNeedsTheApprovePermission_writeIsNotEnough() throws Exception {
        String id = ask("wes", create("m", "b")).path("id").asText();

        assertThat(decide("wil", id, "approve").getStatus()).isEqualTo(403);
        assertThat(decide("ann", id, "approve").getStatus()).isEqualTo(403);

        TestPermissions.grant(jdbc, "ann", CustomContextPermissions.SHARED_CONTEXT_APPROVE);
        assertThat(decide("ann", id, "approve").getStatus()).isEqualTo(200);
    }

    @Test
    void onlyAPendingRequestIsDecided() throws Exception {
        String id = ask("wes", create("m", "b")).path("id").asText();
        api.ok(decide("sam", id, "decline"));

        MockHttpServletResponse again = decide("sam", id, "approve");

        assertThat(again.getStatus()).isEqualTo(409);
        assertThat(CustomContextApiCalls.code(again)).isEqualTo("customContext.notPending");
        assertThat(contexts.forTurn("ann").organizationMemories()).as("a declined change is never stored").isEmpty();
    }

    @Test
    void approvingOverAnItemThatMovedSince_isRefusedAndStaysPending() throws Exception {
        String item = approvedItem("m", "first");
        String older = ask("wes", edit(item, "second")).path("id").asText();
        String newer = ask("wil", edit(item, "third")).path("id").asText();
        api.ok(decide("sam", newer, "approve"));

        MockHttpServletResponse stale = decide("sam", older, "approve");

        assertThat(stale.getStatus()).isEqualTo(409);
        assertThat(CustomContextApiCalls.code(stale)).isEqualTo("customContext.changeStale");
        assertThat(contexts.forTurn("ann").organizationMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("third");
        JsonNode pending = api.ok(api.get("wes", CHANGES)).path("changes");
        assertThat(pending).extracting(c -> c.path("id").asText()).containsExactly(older);
    }

    @Test
    void approvingOverADeletedItem_orATakenName_isRefused() throws Exception {
        String item = approvedItem("m", "b");
        String turnOff = ask("wes", on("OFF", item)).path("id").asText();
        api.ok(decide("sam", ask("wil", on("DELETE", item)).path("id").asText(), "approve"));
        assertThat(CustomContextApiCalls.code(decide("sam", turnOff, "approve"))).isEqualTo("customContext.changeStale");

        String first = ask("wes", create("Same", "x")).path("id").asText();
        // 신청은 같은 이름을 막으므로, 그 사이 다른 길(동시에 든 승인)로 같은 이름이 생긴 경우를 줄로 만든다.
        jdbc.update("INSERT INTO quring_custom_context (item_id, owner_cd, owner_key, kind_cd, item_nm,"
                + " status_cd, revision_no, created_by, created_at, updated_by, updated_at) VALUES (7, 'ORGANIZATION',"
                + " '*', 'MEMORY', 'same', 'DEACTIVE', 1, 'x', CURRENT_TIMESTAMP, 'x', CURRENT_TIMESTAMP)");
        assertThat(CustomContextApiCalls.code(decide("sam", first, "approve"))).isEqualTo("customContext.changeStale");
    }

    @Test
    void approvingKeepsTheItemAsItStoodBefore() throws Exception {
        String item = approvedItem("m", "first");

        JsonNode edited = api.ok(decide("sam", ask("wes", edit(item, "second")).path("id").asText(), "approve"));

        assertThat(edited.path("before").path("body").asText()).isEqualTo("first");
        assertThat(edited.path("after").path("body").asText()).isEqualTo("second");
    }

    @Test
    void theRequesterAloneCancels() throws Exception {
        String id = ask("wes", create("m", "b")).path("id").asText();

        assertThat(decide("sam", id, "cancel").getStatus()).isEqualTo(403);
        assertThat(api.ok(decide("wes", id, "cancel")).path("state").asText()).isEqualTo("CANCELED");
        assertThat(decide("wes", id, "cancel").getStatus()).isEqualTo(409);
        assertThat(api.ok(api.get("wes", CHANGES + "?state=CANCELED")).path("changes")).hasSize(1);
    }

    @Test
    void aPendingRequestIsShownToItsRequesterAndToHoldersOfWriteOrApprove() throws Exception {
        TestPermissions.grant(jdbc, "ann", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        CustomContextApiCalls.person(jdbc, "eve", 1L);
        CustomContextApiCalls.person(jdbc, "abe", 1L);
        TestPermissions.grant(jdbc, "abe", CustomContextPermissions.SHARED_CONTEXT_APPROVE);
        ask("ann", create("m", "b"));
        jdbc.update("DELETE FROM quring_custom_role_permission WHERE custom_role_id IN (SELECT custom_role_id"
                + " FROM quvi_custom_role_member WHERE user_id = 'ann')");

        assertThat(api.ok(api.get("ann", CHANGES)).path("changes")).as("its requester").hasSize(1);
        assertThat(api.ok(api.get("wes", CHANGES)).path("changes")).as("a holder of write").hasSize(1);
        assertThat(api.ok(api.get("abe", CHANGES)).path("changes")).as("a holder of approve").hasSize(1);
        assertThat(api.ok(api.get("eve", CHANGES)).path("changes")).isEmpty();
        assertThat(api.ok(api.get("eve", "/api/custom-context")).path("changes")).isEmpty();
        assertThat(api.ok(api.get("abe", "/api/custom-context")).path("changes")).hasSize(1);
    }
}
