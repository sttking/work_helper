package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.context.AddContextTool;
import com.daquv.quviagent.runtime.tool.context.DeleteContextTool;
import com.daquv.quviagent.runtime.tool.context.EditContextTool;
import com.daquv.quviagent.runtime.tool.context.GetContextTool;
import com.daquv.quviagent.runtime.tool.context.ListContextsTool;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the Orchestrator's memory and skill tools act only as the person who opened the turn may, and only on
 * their card. They see the organization's items and that person's own, both only while on; another person's items and
 * off items exist nowhere for them. The person's own item is written only when that person approves the confirmation
 * card, which shows the current and the new values, and a commit of their items is taken just before in the same
 * write; a rejected card writes nothing and takes no commit. The tools never create a person-owned item and never turn
 * one on or off. An organization change becomes an Approval Request in the person's name: PENDING for a holder of
 * write, applied for a holder of maintain only when they approve the confirmation card, refused (and recorded) for anyone
 * else; an item it creates is on once approved, and a card approved over an item that moved since is refused. A turn
 * no person opened writes nothing and asks nobody.
 *
 * Rule: ACC-C19, ACC-C4, ACC-C5, ACC-I17, ACC-I18, ACC-I26, ACC-I29, AOP-I3, AOP-I4
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
@ExtendWith(InEnglish.class)
class OrchestratorContextToolsTest {

    private static final String CHANGES = "/api/custom-context/organization/changes";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OrchestratorContextEdits edits;
    @Autowired
    private PersonalContextCommits commits;
    @Autowired
    private CustomContexts contexts;
    @Autowired
    private CustomContextChanges changes;

    private CustomContextApiCalls api;
    private Relay relay;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private WorkflowControl control;

    @BeforeEach
    void setUp() throws Exception {
        CustomContextApiCalls.clean(jdbc);
        // root 는 System Admin 이라 자기 변경을 남의 승인 없이 적용한다. wes 는 쓰기만 쥐어 신청이 기다린다. ann·bob 은 아무 권한이 없다.
        CustomContextApiCalls.person(jdbc, "root", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        CustomContextApiCalls.person(jdbc, "bob", 1L);
        CustomContextApiCalls.person(jdbc, "wes", 1L);
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        api = new CustomContextApiCalls(mvc);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    // ===== 부르기 =====

    private ToolGate gate(String person) {
        return relay.gate(person, "conv-1", McpClient.none());
    }

    private JsonNode call(ToolHandler tool, String name, Map<String, Object> args) throws Exception {
        return CustomContextApiCalls.JSON.readTree(tool.execute(control, "call-1", name, args));
    }

    /** 카드를 세우는 호출 — 카드가 서면 {@code decision} 으로 결정하고 결과를 돌려준다. 카드 자체는 {@link #card()}. */
    private JsonNode decided(ToolHandler tool, String name, Map<String, Object> args, String decider,
                             Decision decision) throws Exception {
        CompletableFuture<String> running = InEnglish.async(() -> {
            try {
                return tool.execute(control, "call-1", name, args);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard();
        assertThat(running).isNotDone();
        relay.decide(card.id(), decision, decider);
        return CustomContextApiCalls.JSON.readTree(running.get(10, TimeUnit.SECONDS));
    }

    private Entry.Confirmation awaitCard() throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            Entry.Confirmation card = card();
            if (card != null) {
                return card;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no confirmation card was put up");
    }

    private Entry.Confirmation card() {
        return events.stream().filter(e -> e instanceof OrchestratorEvent.EntryStarted s
                        && s.entry() instanceof Entry.Confirmation).map(e -> (Entry.Confirmation)
                        ((OrchestratorEvent.EntryStarted) e).entry()).findFirst().orElse(null);
    }

    private String shown() {
        return card().changes().toString();
    }

    private String organization(String kind, String name, String description, String body) throws Exception {
        Map<String, Object> m = new HashMap<>();
        m.put("action", "CREATE");
        m.put("kind", kind);
        m.put("name", name);
        m.put("description", description);
        m.put("body", body);
        m.put("on", true);
        return api.ok(api.post("root", CHANGES, m)).path("itemId").asText();
    }

    private String body(String owner, String name) {
        return contexts.stored(Ownership.PERSON, owner).stream().filter(s -> s.name().equals(name))
                .map(CustomContexts.Stored::body).findFirst().orElse(null);
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private List<String> auditLines(String actor) {
        return jdbc.queryForList("SELECT verb || ' ' || target || ' ' || reason FROM quring_audit_log"
                + " WHERE actor = ? AND verb LIKE 'CUSTOM_CONTEXT%'", String.class, actor);
    }

    // ===== 보이는 것 =====

    @Test
    void theToolsSeeTheOrganizationsAndTheirPersonsOwnItemsThatAreOn_andNothingElse() throws Exception {
        organization("MEMORY", "House style", null, "use the fiscal year");
        api.personal("ann", "MEMORY", "Integers", null, "integers only");
        String off = api.personal("ann", "SKILL", "Totals", "when totals", "add a total row");
        api.post("ann", "/api/custom-context/personal/" + off + "/active", Map.of("on", false));
        api.personal("bob", "MEMORY", "Bob only", null, "bob's own");

        JsonNode memories = call(new ListContextsTool(edits, "ann"), "ListContexts", args("type", "memory"));
        JsonNode skills = call(new ListContextsTool(edits, "ann"), "ListContexts", args("type", "skill"));

        assertThat(memories.path("data").path("items")).extracting(i -> i.path("name").asText() + "/"
                + i.path("owner").asText()).containsExactly("House style/organization", "Integers/person");
        assertThat(memories.path("data").path("items").get(0).has("content")).isFalse();
        assertThat(skills.path("data").path("count").asInt()).isZero();
        // 다른 사람의 것과 꺼진 것은 상세도 편집 대상도 없다.
        assertThat(call(new GetContextTool(edits, "ann"), "GetContext", args("type", "memory", "name", "Bob only"))
                .path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(call(new EditContextTool(edits, "ann", gate("ann")), "EditContext",
                args("type", "skill", "name", "Totals", "content", "x")).path("success").asBoolean()).isFalse();
        assertThat(call(new GetContextTool(edits, "ann"), "GetContext", args("type", "memory", "name", "Integers"))
                .path("data").path("content").asText()).isEqualTo("integers only");
        // 사람이 없는 턴은 아무것도 보지 않는다.
        assertThat(call(new ListContextsTool(edits, null), "ListContexts", args("type", "memory"))
                .path("data").path("count").asInt()).isZero();
    }

    @Test
    void aNameUnderTheOtherKind_isRefusedNamingTheKind() throws Exception {
        api.personal("ann", "MEMORY", "Integers", null, "integers only");

        JsonNode deleted = call(new DeleteContextTool(edits, "ann", gate("ann")), "DeleteContext",
                args("type", "skill", "name", "Integers"));

        assertThat(deleted.path("error").path("message").asText()).contains("type=memory");
        assertThat(card()).isNull();
        assertThat(body("ann", "Integers")).isEqualTo("integers only");
    }

    // ===== 그 사람의 것 — 카드 =====

    @Test
    void anEditOfTheirOwnItemIsWrittenOnlyOnTheApprovedCard_afterACommitOfTheStateBefore() throws Exception {
        String id = api.personal("ann", "MEMORY", "Integers", null, "integers only");

        JsonNode result = decided(new EditContextTool(edits, "ann", gate("ann")), "EditContext",
                args("type", "memory", "name", "Integers", "content", "integers, no decimals"), "ann",
                Decision.APPROVE);

        Entry.Confirmation card = card();
        assertThat(card.tool()).isEqualTo("EditContext");
        assertThat(shown()).contains("Body", "from=integers only", "to=integers, no decimals");
        assertThat(result.path("success").asBoolean()).isTrue();
        assertThat(result.path("data").path("message").asText()).contains("commit 1").contains("restore");
        assertThat(body("ann", "Integers")).isEqualTo("integers, no decimals");
        List<CustomContextApi.Commit> log = commits.log("ann");
        assertThat(log).hasSize(1);
        assertThat(log.get(0).trigger()).isEqualTo("BEFORE_AGENT_EDIT");
        assertThat(log.get(0).names()).containsExactly("Integers");
        assertThat(auditLines("ann")).contains("CUSTOM_CONTEXT_CHANGED custom-context:person:" + id + " edit",
                "CUSTOM_CONTEXT_CHANGED custom-context-commit:1 commit");
        // commit 은 고치기 전의 상태다 — 되돌리면 옛 본문이 돌아온다.
        commits.restore("ann", log.get(0).id());
        assertThat(body("ann", "Integers")).isEqualTo("integers only");
    }

    @Test
    void aRejectedCardWritesNothingAndTakesNoCommit() throws Exception {
        api.personal("ann", "MEMORY", "Integers", null, "integers only");

        JsonNode edited = decided(new EditContextTool(edits, "ann", gate("ann")), "EditContext",
                args("type", "memory", "name", "Integers", "content", "rewritten"), "ann", Decision.REJECT);

        assertThat(edited.path("error").path("code").asText()).isEqualTo("CONFIRMATION_REJECTED");
        assertThat(body("ann", "Integers")).isEqualTo("integers only");
        assertThat(commits.log("ann")).isEmpty();
    }

    @Test
    void aDeleteOfTheirOwnItemWaitsForTheCard_andTakesACommitFirst() throws Exception {
        api.personal("ann", "SKILL", "Totals", "when totals", "add a total row");

        JsonNode deleted = decided(new DeleteContextTool(edits, "ann", gate("ann")), "DeleteContext",
                args("type", "skill", "name", "Totals"), "ann", Decision.APPROVE);

        assertThat(card().sections().toString()).contains("add a total row");
        assertThat(deleted.path("success").asBoolean()).isTrue();
        assertThat(body("ann", "Totals")).isNull();
        assertThat(commits.log("ann")).singleElement().satisfies(c -> assertThat(c.names()).containsExactly("Totals"));
    }

    @Test
    void anEditThatChangesNothing_isRefusedWithTheStoredValues_andRaisesNoCard() throws Exception {
        api.personal("ann", "SKILL", "Totals", "when totals", "add a total row");
        EditContextTool edit = new EditContextTool(edits, "ann", gate("ann"));

        JsonNode same = call(edit, "EditContext", args("type", "skill", "name", "Totals", "content", "add a total row"));
        JsonNode nothing = call(edit, "EditContext", args("type", "skill", "name", "Totals"));
        JsonNode sameName = call(edit, "EditContext",
                args("type", "skill", "name", "Totals", "newName", "Totals"));

        assertThat(same.path("error").path("code").asText()).isEqualTo("NO_OP_EDIT");
        assertThat(same.path("error").path("message").asText()).contains("--- current content ---\nadd a total row");
        assertThat(nothing.path("error").path("code").asText()).isEqualTo("NO_OP_EDIT");
        assertThat(sameName.path("error").path("code").asText()).isEqualTo("NO_OP_EDIT");
        assertThat(card()).isNull();
        assertThat(commits.log("ann")).isEmpty();
    }

    @Test
    void aTurnNoPersonOpened_asksNobodyAndWritesNothing() throws Exception {
        api.personal("ann", "MEMORY", "Integers", null, "integers only");

        JsonNode edited = call(new EditContextTool(edits, null, gate(null)), "EditContext",
                args("type", "memory", "name", "Integers", "content", "rewritten"));
        JsonNode deleted = call(new DeleteContextTool(edits, null, gate(null)), "DeleteContext",
                args("type", "memory", "name", "Integers"));
        JsonNode added = call(new AddContextTool(edits, null, gate(null)), "AddContext",
                args("type", "memory", "name", "New", "content", "x"));

        assertThat(List.of(edited, deleted, added)).allSatisfy(r ->
                assertThat(r.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET"));
        assertThat(card()).isNull();
        assertThat(body("ann", "Integers")).isEqualTo("integers only");
        assertThat(changes.visible("root", "PENDING")).isEmpty();
    }

    // ===== 조직의 것 — Approval Request =====

    @Test
    void addingAsksForAnOrganizationItem_pendingForAWriteHolder_andOnOnceApproved() throws Exception {
        JsonNode added = call(new AddContextTool(edits, "wes", gate("wes")), "AddContext", args("type", "skill",
                "name", "Quarter close", "description", "When the user closes a quarter", "content", "QC-BODY"));

        assertThat(added.path("data").path("approvalRequest").path("state").asText()).isEqualTo("PENDING");
        assertThat(contexts.forTurn("ann").organizationSkills()).isEmpty();
        // 개인 항목은 만들지 않는다.
        assertThat(contexts.stored(Ownership.PERSON, "wes")).isEmpty();
        assertThat(card()).isNull();

        changes.approve("root", Long.valueOf(added.path("data").path("approvalRequest").path("id").asText()));

        assertThat(contexts.forTurn("ann").organizationSkills()).extracting(TurnCustomContext.Item::name)
                .containsExactly("Quarter close");
    }

    @Test
    void aMaintainHoldersEditIsAppliedOnlyOnTheirApprovedCard() throws Exception {
        organization("MEMORY", "House style", null, "use the fiscal year");
        Map<String, Object> edit = args("type", "memory", "name", "House style", "content", "use the calendar year");

        JsonNode rejected = decided(new EditContextTool(edits, "root", gate("root")), "EditContext", edit, "root",
                Decision.REJECT);

        assertThat(rejected.path("error").path("code").asText()).isEqualTo("CONFIRMATION_REJECTED");
        assertThat(shown()).contains("Body", "use the fiscal year",
                "use the calendar year");
        assertThat(contexts.forTurn("ann").organizationMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("use the fiscal year");
        assertThat(changes.visible("root", "PENDING")).isEmpty();

        events.clear();
        JsonNode approved = decided(new EditContextTool(edits, "root", gate("root")), "EditContext", edit, "root",
                Decision.APPROVE);

        assertThat(approved.path("data").path("approvalRequest").path("state").asText()).isEqualTo("APPROVED");
        assertThat(contexts.forTurn("ann").organizationMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("use the calendar year");
    }

    @Test
    void aMaintainHoldersAddAndDeleteWaitForTheCardToo() throws Exception {
        organization("MEMORY", "House style", null, "use the fiscal year");

        JsonNode added = decided(new AddContextTool(edits, "root", gate("root")), "AddContext", args("type", "skill",
                "name", "Quarter close", "description", "When the user closes a quarter", "content", "QC-BODY"), "root",
                Decision.REJECT);
        assertThat(shown()).contains("Application condition", "When the user closes a quarter", "QC-BODY");
        events.clear();
        JsonNode deleted = decided(new DeleteContextTool(edits, "root", gate("root")), "DeleteContext",
                args("type", "memory", "name", "House style"), "root", Decision.REJECT);

        assertThat(List.of(added, deleted)).allSatisfy(r ->
                assertThat(r.path("error").path("code").asText()).isEqualTo("CONFIRMATION_REJECTED"));
        assertThat(contexts.forTurn("ann").organizationSkills()).isEmpty();
        assertThat(contexts.forTurn("ann").organizationMemories()).hasSize(1);

        events.clear();
        decided(new AddContextTool(edits, "root", gate("root")), "AddContext", args("type", "skill",
                "name", "Quarter close", "description", "When the user closes a quarter", "content", "QC-BODY"), "root",
                Decision.APPROVE);
        events.clear();
        decided(new DeleteContextTool(edits, "root", gate("root")), "DeleteContext",
                args("type", "memory", "name", "House style"), "root", Decision.APPROVE);

        assertThat(contexts.forTurn("ann").organizationSkills()).extracting(TurnCustomContext.Item::name)
                .containsExactly("Quarter close");
        assertThat(contexts.forTurn("ann").organizationMemories()).isEmpty();
    }

    @Test
    void aSharedChangeNobodyPressedStaysPending_evenForAMaintainHolder() throws Exception {
        organization("MEMORY", "House style", null, "use the fiscal year");
        OrchestratorContextEdits.Visible seen = edits.visible("root").get(0);

        assertThat(edits.requestEdit("root", null, seen, null, null, "rewritten", false).state()).isEqualTo("PENDING");

        assertThat(contexts.forTurn("ann").organizationMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("use the fiscal year");
    }

    @Test
    void aCardApprovedOverAnItemThatMovedSinceIsRefused() throws Exception {
        String id = organization("MEMORY", "House style", null, "use the fiscal year");
        OrchestratorContextEdits.Visible seen = edits.visible("root").get(0);
        changes.request("root", new CustomContextApi.ChangeInput("EDIT", id, null, null, null, "newer", null, null));

        assertThatThrownBy(() -> edits.requestEdit("root", null, seen, null, null, "older", true))
                .isInstanceOfSatisfying(CustomContextRejected.class,
                        e -> assertThat(e.code()).isEqualTo("customContext.changeStale"));

        assertThat(contexts.forTurn("ann").organizationMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("newer");
    }

    @Test
    void anOrganizationEditOrDeleteByAWriteHolderWaits_andChangesNothingYet() throws Exception {
        organization("MEMORY", "House style", null, "use the fiscal year");

        JsonNode edited = call(new EditContextTool(edits, "wes", gate("wes")), "EditContext",
                args("type", "memory", "name", "House style", "content", "use the calendar year"));
        JsonNode deleted = call(new DeleteContextTool(edits, "wes", gate("wes")), "DeleteContext",
                args("type", "memory", "name", "House style"));

        assertThat(edited.path("data").path("approvalRequest").path("state").asText()).isEqualTo("PENDING");
        assertThat(deleted.path("data").path("approvalRequest").path("state").asText()).isEqualTo("PENDING");
        assertThat(changes.visible("wes", "PENDING")).extracting(CustomContextApi.Change::action)
                .containsExactly("EDIT", "DELETE");
        assertThat(contexts.forTurn("ann").organizationMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("use the fiscal year");
    }

    @Test
    void someoneWithoutWriteIsRefused_recorded_andNoPersonItemIsMadeInstead() throws Exception {
        String id = organization("MEMORY", "House style", null, "use the fiscal year");

        JsonNode added = call(new AddContextTool(edits, "ann", gate("ann")), "AddContext", args("type", "skill",
                "name", "Totals", "description", "when totals", "content", "add a total row"));
        JsonNode edited = call(new EditContextTool(edits, "ann", gate("ann")), "EditContext",
                args("type", "memory", "name", "House style", "content", "rewritten"));

        assertThat(added.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(added.path("error").path("message").asText()).contains("no Approval Request was made");
        assertThat(edited.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(changes.visible("root", "PENDING")).isEmpty();
        assertThat(contexts.stored(Ownership.PERSON, "ann")).isEmpty();
        assertThat(auditLines("ann")).containsExactlyInAnyOrder(
                "CUSTOM_CONTEXT_REFUSED custom-context:organization auth.forbidden",
                "CUSTOM_CONTEXT_REFUSED custom-context:organization:" + id + " auth.forbidden");
    }

    @Test
    void aNewOrganizationMemoryIsRefusedWhileOneIsOn() throws Exception {
        organization("MEMORY", "House style", null, "use the fiscal year");

        JsonNode added = call(new AddContextTool(edits, "wes", gate("wes")), "AddContext",
                args("type", "memory", "name", "Second", "content", "x"));
        JsonNode memoryWithCondition = call(new AddContextTool(edits, "wes", gate("wes")), "AddContext",
                args("type", "memory", "name", "Third", "description", "when", "content", "x"));

        assertThat(added.path("error").path("message").asText()).contains("House style").contains("EditContext");
        assertThat(memoryWithCondition.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(changes.visible("wes", "PENDING")).isEmpty();
    }
}
