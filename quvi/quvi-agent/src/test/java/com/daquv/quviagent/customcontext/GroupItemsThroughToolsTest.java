package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Clock;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.group.GroupRows;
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
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the Orchestrator's memory and skill tools also see the items of the person's Groups that apply to the
 * conversation (those reaching its Universe and those reaching none), each named with its Group, and no other Group's.
 * Creating, editing or deleting a Group's item makes an Approval Request for that Group in the person's name, as an
 * organization item does: waiting for a holder of write, applied for a holder of maintain only on their approved
 * card, refused and recorded for anyone else; a Group that does not apply to the conversation cannot
 * be asked for, and one Group memory is on at a time. Two owners with the same name are not picked between.
 *
 * Rule: ACC-C19, ACC-I25, ACC-I26
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class GroupItemsThroughToolsTest {

    private static final String CHANGES = "/api/custom-context/organization/changes";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OrchestratorContextEdits edits;
    @Autowired
    private CustomContexts contexts;
    @Autowired
    private CustomContextChanges changes;

    private CustomContextApiCalls api;
    private Relay relay;
    private WorkflowControl control;
    private final BlockingQueue<Entry.Confirmation> cards = new LinkedBlockingQueue<>();
    private long sales;
    private long readers;
    private long finance;

    @BeforeEach
    void setUp() throws Exception {
        CustomContextApiCalls.clean(jdbc);
        // ann 은 Sales(Universe 7)·Readers(어디에도 닿지 않음)·Finance(Universe 8)의 구성원이고 아무 권한이 없다. wes 는 Sales 의
        // 구성원이고 쓰기를 쥔다. root 는 System Admin 이라 자기 변경을 남의 승인 없이 적용한다.
        CustomContextApiCalls.person(jdbc, "ann", null);
        CustomContextApiCalls.person(jdbc, "wes", null);
        CustomContextApiCalls.person(jdbc, "root", null, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        api = new CustomContextApiCalls(mvc);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        control = new WorkflowControl("workflow-1", e -> {
            if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                cards.add(c);
            }
        });
        sales = GroupRows.group(jdbc, "Sales", 7L);
        readers = GroupRows.group(jdbc, "Readers");
        finance = GroupRows.group(jdbc, "Finance", 8L);
        for (long g : new long[] {sales, readers, finance}) {
            GroupRows.member(jdbc, g, "ann");
        }
        GroupRows.member(jdbc, sales, "wes");
        GroupRows.member(jdbc, sales, "root");
        shared(null, "MEMORY", "house", null, "ORG-MEMORY");
        shared(sales, "MEMORY", "notes", null, "SALES-MEMORY");
        shared(sales, "SKILL", "quota", "when quota", "SALES-SKILL");
        shared(readers, "MEMORY", "notes", null, "READERS-MEMORY");
        shared(finance, "SKILL", "close", "when closing", "FINANCE-SKILL");
    }

    @Test
    void theToolsSeeTheItemsOfTheGroupsThatApplyToTheConversation_namedWithTheirGroup() throws Exception {
        assertThat(listed("ann", 7L, "memory")).containsExactly("house/organization/", "notes/group/Readers",
                "notes/group/Sales");
        assertThat(listed("ann", 7L, "skill")).containsExactly("quota/group/Sales");
        assertThat(listed("ann", 8L, "skill")).containsExactly("close/group/Finance");
        assertThat(listed("ann", null, "memory")).as("a conversation in no Universe: only Groups reaching none")
                .containsExactly("house/organization/", "notes/group/Readers");
        assertThat(listed("wes", 8L, "memory")).as("Sales does not apply in Universe 8").containsExactly(
                "house/organization/");

        JsonNode ambiguous = call(new GetContextTool(edits, "ann", 7L), args("type", "memory", "name", "notes"));
        assertThat(ambiguous.path("error").path("message").asText()).contains("group 'Readers'", "group 'Sales'");
        JsonNode read = call(new GetContextTool(edits, "ann", 7L), args("type", "memory", "name", "notes",
                "owner", "group", "group", "Sales"));
        assertThat(read.path("data").path("content").asText()).isEqualTo("SALES-MEMORY");
        assertThat(read.path("data").path("group").asText()).isEqualTo("Sales");
        assertThat(call(new GetContextTool(edits, "ann", 8L), args("type", "skill", "name", "quota"))
                .path("success").asBoolean()).as("another Group's item does not exist for the tools").isFalse();
    }

    @Test
    void editingOrDeletingAGroupsItemMakesAnApprovalRequestForThatGroup() throws Exception {
        JsonNode edited = call(new EditContextTool(edits, "wes", 7L, gate("wes")), args("type", "skill",
                "name", "quota", "content", "SALES-SKILL-2"));
        assertThat(edited.path("data").path("approvalRequest").path("state").asText()).isEqualTo("PENDING");
        assertThat(edited.path("data").path("message").asText()).contains("the Group 'Sales'");
        JsonNode deleted = call(new DeleteContextTool(edits, "wes", 7L, gate("wes")), args("type", "memory",
                "name", "notes"));
        assertThat(deleted.path("data").path("approvalRequest").path("state").asText()).isEqualTo("PENDING");
        assertThat(changes.visible("wes", "PENDING")).extracting(CustomContextApi.Change::action,
                CustomContextApi.Change::groupId).containsExactlyInAnyOrder(
                        tuple("EDIT", String.valueOf(sales)),
                        tuple("DELETE", String.valueOf(sales)));
        assertThat(body(sales, "quota")).as("nothing changes before approval").isEqualTo("SALES-SKILL");

        CompletableFuture<JsonNode> running = CompletableFuture.supplyAsync(() -> {
            try {
                return call(new EditContextTool(edits, "root", 7L, gate("root")), args("type", "memory",
                        "name", "notes", "content", "SALES-MEMORY-2"));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = cards.poll(10, TimeUnit.SECONDS);
        assertThat(card).as("a maintain holder is asked first").isNotNull();
        assertThat(card.summary().get(0)).contains("\"Sales\" Group");
        assertThat(body(sales, "notes")).isEqualTo("SALES-MEMORY");
        relay.decide(card.id(), Decision.APPROVE, "root");
        JsonNode applied = running.get(10, TimeUnit.SECONDS);
        assertThat(applied.path("data").path("approvalRequest").path("state").asText()).isEqualTo("APPROVED");
        assertThat(body(sales, "notes")).isEqualTo("SALES-MEMORY-2");
    }

    @Test
    void someoneWithoutWriteIsRefusedOnAGroupsItem_andTheRefusalIsRecorded() throws Exception {
        JsonNode refused = call(new EditContextTool(edits, "ann", 7L, gate("ann")), args("type", "skill",
                "name", "quota", "content", "x"));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(body(sales, "quota")).isEqualTo("SALES-SKILL");
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE actor = 'ann'"
                + " AND verb = 'CUSTOM_CONTEXT_REFUSED'", String.class)).singleElement().asString()
                .startsWith("custom-context:group:" + sales + ":");
    }

    @Test
    void addingToAGroupAsksForThatGroup_onlyOneThatApplies_andOneMemoryPerGroup() throws Exception {
        JsonNode asked = call(new AddContextTool(edits, "wes", 7L, gate("wes")), args("type", "skill", "name", "pipeline",
                "description", "when pipeline", "content", "PIPELINE", "group", "Sales"));
        assertThat(asked.path("data").path("approvalRequest").path("state").asText()).isEqualTo("PENDING");
        assertThat(changes.visible("wes", "PENDING")).singleElement()
                .extracting(CustomContextApi.Change::groupId).isEqualTo(String.valueOf(sales));

        JsonNode elsewhere = call(new AddContextTool(edits, "wes", 7L, gate("wes")), args("type", "skill", "name", "x",
                "description", "when x", "content", "X", "group", "Finance"));
        assertThat(elsewhere.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(elsewhere.path("error").path("message").asText()).contains("Groups that apply: [Sales]");

        JsonNode memory = call(new AddContextTool(edits, "wes", 7L, gate("wes")), args("type", "memory", "name", "more",
                "content", "MORE", "group", "Sales"));
        assertThat(memory.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(memory.path("error").path("message").asText()).contains("Group 'Sales' Memory 'notes'");

        JsonNode organization = call(new AddContextTool(edits, "wes", 7L, gate("wes")), args("type", "skill",
                "name", "quota", "description", "when", "content", "ORG"));
        assertThat(organization.path("data").path("approvalRequest").path("state").asText())
                .as("without group it is the organization's, whose names are its own").isEqualTo("PENDING");
    }

    // ===== 돕는 것 =====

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
        api.ok(api.post("root", CHANGES, input));
    }

    private List<String> listed(String person, Long universe, String type) throws Exception {
        JsonNode items = call(new ListContextsTool(edits, person, universe), args("type", type)).path("data")
                .path("items");
        return StreamSupport.stream(items.spliterator(), false)
                .map(i -> i.path("name").asText() + "/" + i.path("owner").asText() + "/" + i.path("group").asText())
                .toList();
    }

    private String body(long group, String name) {
        return contexts.stored(Ownership.GROUP, String.valueOf(group)).stream().filter(s -> s.name().equals(name))
                .map(CustomContexts.Stored::body).findFirst().orElse(null);
    }

    private ToolGate gate(String person) {
        return relay.gate(person, "conv-1", McpClient.none());
    }

    private JsonNode call(ToolHandler tool, Map<String, Object> args) throws Exception {
        String name = tool instanceof ListContextsTool ? ListContextsTool.NAME
                : tool instanceof GetContextTool ? GetContextTool.NAME
                : tool instanceof AddContextTool ? AddContextTool.NAME
                : tool instanceof EditContextTool ? EditContextTool.NAME : DeleteContextTool.NAME;
        return CustomContextApiCalls.JSON.readTree(tool.execute(control, "call-1", name, args));
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
