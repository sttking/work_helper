package com.daquv.quviagent.customcontext;

import static org.assertj.core.api.Assertions.assertThat;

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
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditKind;

/**
 * invariant — every register, edit, turn on, turn off, delete, commit, restore, request, approve, decline, cancel and
 * import of quring's memories and skills, and every refusal of them, leaves one Audit Log line naming the actor,
 * the ownership and the item (or the Approval Request) and the outcome, classified as Edit; neither the body nor the
 * application condition is ever in it. A memory turned off because another one took its place leaves its own turn-off
 * line, by the person whose act it was — for an Approval Request, the one who approved it.
 *
 * Rule: ACC-I29, AU-C11
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class CustomContextAuditLinesTest {

    private static final String BODY = "SECRET-BODY-TEXT";
    private static final String CONDITION = "SECRET-CONDITION-TEXT";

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
        CustomContextApiCalls.person(jdbc, "sam", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "sam");
        CustomContextApiCalls.person(jdbc, "wes", 1L);
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        api = new CustomContextApiCalls(mvc);
    }

    private List<String> lines() {
        return jdbc.queryForList("SELECT actor || ' ' || verb || ' ' || target || ' ' || reason FROM"
                + " quring_audit_log WHERE verb LIKE 'CUSTOM_CONTEXT%'", String.class);
    }

    @Test
    void everyActAndRefusalLeavesOneLineWithoutBodyOrCondition() throws Exception {
        String id = api.personal("ann", "SKILL", "Totals", CONDITION, BODY);
        api.post("ann", "/api/custom-context/personal/" + id, Map.of("description", CONDITION, "body", BODY + "2"));
        api.post("ann", "/api/custom-context/personal/" + id + "/active", Map.of("on", false));
        api.post("ann", "/api/custom-context/personal/" + id + "/load-here", null);
        api.post("ann", "/api/custom-context/personal/commits", null);
        api.post("ann", "/api/custom-context/personal/commits/1/restore", null);
        api.post("ann", "/api/custom-context/personal/" + id + "/delete", null);
        api.post("ann", "/api/custom-context/personal", Map.of("kind", "SKILL", "name", "x", "body", BODY));
        String change = api.ok(api.post("wes", "/api/custom-context/organization/changes", Map.of("action", "CREATE",
                "kind", "SKILL", "name", "Org", "description", CONDITION, "body", BODY))).path("id").asText();
        api.post("wes", "/api/custom-context/organization/changes/" + change + "/approve", null);
        api.post("sam", "/api/custom-context/organization/changes/" + change + "/approve", null);

        List<String> lines = lines();

        assertThat(lines).allSatisfy(l -> assertThat(l).doesNotContain(BODY).doesNotContain(CONDITION));
        assertThat(lines).anySatisfy(l -> assertThat(l).startsWith("ann CUSTOM_CONTEXT_CHANGED custom-context:person:")
                .endsWith(" create"));
        assertThat(lines).filteredOn(l -> l.startsWith("ann CUSTOM_CONTEXT_CHANGED"))
                .extracting(l -> l.substring(l.lastIndexOf(' ') + 1))
                .containsExactlyInAnyOrder("create", "edit", "off", "load-here", "commit", "restore", "delete");
        assertThat(lines).anySatisfy(l -> assertThat(l).isEqualTo("ann CUSTOM_CONTEXT_REFUSED custom-context:person"
                + " customContext.conditionRequired"));
        assertThat(lines).contains("wes CUSTOM_CONTEXT_CHANGED custom-context-change:" + change + " request",
                "wes CUSTOM_CONTEXT_REFUSED custom-context-change:" + change + " auth.forbidden",
                "sam CUSTOM_CONTEXT_CHANGED custom-context-change:" + change + " approve");
        assertThat(AuditKind.of("CUSTOM_CONTEXT_CHANGED")).isEqualTo(AuditKind.EDIT);
        assertThat(AuditKind.of("CUSTOM_CONTEXT_REFUSED")).isEqualTo(AuditKind.EDIT);
        assertThat(jdbc.queryForList("SELECT DISTINCT allowed FROM quring_audit_log WHERE verb ="
                + " 'CUSTOM_CONTEXT_REFUSED'", Integer.class)).containsExactly(0);
    }

    @Test
    void aPersonsMemoryReplacedByAnother_leavesItsOwnTurnOffLine() throws Exception {
        String first = api.personal("ann", "MEMORY", "first", null, BODY);
        String second = api.personal("ann", "MEMORY", "second", null, BODY);
        assertThat(offLines()).containsExactly("ann custom-context:person:" + first);

        api.ok(api.post("ann", "/api/custom-context/personal/" + first + "/active", Map.of("on", true)));
        assertThat(offLines()).containsExactlyInAnyOrder("ann custom-context:person:" + first,
                "ann custom-context:person:" + second);

        QuviRows.memory(jdbc, 9_000_001L, "ann", "for queries", "NL2SQL", "SQL_AGENT", true, BODY);
        api.ok(api.post("ann", "/api/custom-context/personal/9000001/load-here", null));
        assertThat(offLines()).containsExactlyInAnyOrder("ann custom-context:person:" + first,
                "ann custom-context:person:" + second, "ann custom-context:person:" + first);
    }

    @Test
    void aSharedMemoryReplacedByAnApprovedChange_leavesATurnOffLineOfTheApprover() throws Exception {
        String group = String.valueOf(GroupRows.group(jdbc, "Sales"));
        String org = approved(Map.of("action", "CREATE", "kind", "MEMORY", "name", "Org A", "body", BODY, "on", true));
        String ofGroup = approved(Map.of("action", "CREATE", "kind", "MEMORY", "name", "Sales A", "body", BODY, "on",
                true, "groupId", group));
        assertThat(offLines()).isEmpty();

        approved(Map.of("action", "CREATE", "kind", "MEMORY", "name", "Org B", "body", BODY, "on", true));
        String next = approved(Map.of("action", "CREATE", "kind", "MEMORY", "name", "Sales B", "body", BODY, "on",
                false, "groupId", group));
        approved(Map.of("action", "ON", "itemId", next, "groupId", group));

        assertThat(offLines()).containsExactlyInAnyOrder("sam custom-context:organization:" + org,
                "sam custom-context:group:" + group + ":" + ofGroup);
    }

    private List<String> offLines() {
        return jdbc.queryForList("SELECT actor || ' ' || target FROM quring_audit_log WHERE verb ="
                + " 'CUSTOM_CONTEXT_CHANGED' AND reason = 'off'", String.class);
    }

    /** wes 가 신청하고 sam 이 승인한다 — 그 항목의 id 를 돌려준다. */
    private String approved(Map<String, Object> input) throws Exception {
        String change = api.ok(api.post("wes", "/api/custom-context/organization/changes", input)).path("id").asText();
        return api.ok(api.post("sam", "/api/custom-context/organization/changes/" + change + "/approve", null))
                .path("itemId").asText();
    }
}
