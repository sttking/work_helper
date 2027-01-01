package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditEntry.Action;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.audit.ReadAgentAuditLogTool;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — the Orchestrator reads quring's Audit Log as the screen shows it to the turn's person, also where
 * the deployment has the screen off (this context's default): a Universe Admin reads the lines whose Actor shares a Universe with it, an Auditor every line, a person with no reading role is
 * refused, and the read leaves no line. Consecutive same lines fold into one and keep each line; an unknown view or
 * kind is refused, not widened to every line; a day is the turn's day in its time zone; the tool advertises every
 * Action kind the record classifies. A call's line hands out its call id and the token's jti, the keys to quvi-data's
 * lines for the same call.
 *
 * Rule: AU-C12, AU-C14, AU-C16
 */
@SpringBootTest
class ReadAgentAuditLogToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private AuditLogAccess access;
    @Autowired
    private AuditLog audit;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ApplicationContext context;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        // ua 와 ada 는 Universe 7 에, bo 는 8 에 닿는다. ed 는 읽는 역할이 없다.
        TestPermissions.role(jdbc, "ua", "UNIVERSE_ADMIN");
        GroupRows.reach(jdbc, "ua", 7L);
        TestPermissions.role(jdbc, "aud", "AUDITOR");
        TestPermissions.role(jdbc, "ed", "SL_EDITOR");
        TestPermissions.account(jdbc, "ada");
        GroupRows.reach(jdbc, "ada", 7L);
        TestPermissions.account(jdbc, "bo");
        GroupRows.reach(jdbc, "bo", 8L);

        line("2026-03-01T01:00:00Z", "ada", Action.PRESET_CHANGED, "preset:p-1:org", "update");
        line("2026-03-01T02:00:00Z", "bo", Action.APP_CHANGED, "app:a-1", "create");
    }

    @Test
    void aUniverseAdminReadsOnlyThePeopleItSharesAUniverseWith() throws Exception {
        JsonNode body = call("ua", "view", "all", "target", ":").path("data").path("body");

        assertThat(actors(body)).containsExactly("ada");
        assertThat(body.path("totalElements").asLong()).isEqualTo(1L);
        assertThat(actors(call("aud", "view", "all", "target", ":").path("data").path("body")))
                .containsExactly("bo", "ada");
    }

    @Test
    void theRecordIsReadWhileTheScreenIsOff() throws Exception {
        assertThat(context.getBeanNamesForType(AuditLogController.class)).as("the screen is off").isEmpty();

        assertThat(call("aud", "view", "all").path("success").asBoolean()).isTrue();
    }

    @Test
    void aPersonWithNoReadingRoleIsRefusedAndReadingLeavesNoLine() throws Exception {
        int before = lines();

        JsonNode refused = call("ed", "view", "all");
        call("aud");

        assertThat(refused.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(refused.path("error").path("message").asText()).isEqualTo("all: " + AuditLogAccess.REFUSED);
        assertThat(call("ed", "view", "nope").path("error").path("code").asText()).as("the person before the value")
                .isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(lines()).isEqualTo(before);
    }

    @Test
    void consecutiveSameLinesFoldIntoOneAndKeepEachLine() throws Exception {
        for (int i = 0; i < 3; i++) {
            line("2026-03-02T00:0" + i + ":00Z", "bo", Action.LOGIN_REFUSED, "password", "auth.invalidCredentials");
        }
        line("2026-03-02T00:05:00Z", "bo", Action.LOGIN, "password", "OK");

        JsonNode body = call("aud", "view", "all", "actor", "BO", "target", "password").path("data").path("body");

        JsonNode lines = body.path("lines");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).path("allowed").asBoolean()).isTrue();
        assertThat(lines.get(0).has("count")).isFalse();
        assertThat(lines.get(1).path("count").asInt()).isEqualTo(3);
        assertThat(lines.get(1).path("repeats")).hasSize(2);
        assertThat(lines.get(1).path("firstAt").asText()).isEqualTo("2026-03-02T09:00:00+09:00");
        assertThat(body.path("totalElements").asLong()).isEqualTo(4L);
        assertThat(body.path("blockedCount").asLong()).isEqualTo(3L);
        assertThat(body.path("actionKindCounts").has("EDIT")).as("kinds with no line are left out").isFalse();
    }

    @Test
    void theDefaultViewIsChangesAndBlocked() throws Exception {
        line("2026-03-03T00:00:00Z", "bo", Action.LOGIN, "password", "OK");

        JsonNode body = call("aud").path("data").path("body");

        assertThat(call("aud").path("data").path("view").asText()).isEqualTo("changes");
        assertThat(actions(body)).containsExactly("APP_CHANGED", "PRESET_CHANGED");
        assertThat(body.path("viewCounts").path("all").asLong()).isEqualTo(3L);
    }

    @Test
    void anUnknownViewKindOrDateIsRefusedNotWidened() throws Exception {
        for (JsonNode r : List.of(call("aud", "view", "blocked"), call("aud", "actionKind", "LOGINS"),
                call("aud", "from", "yesterday"), call("aud", "from", "2026-03-02", "to", "2026-03-01"),
                call("aud", "limit", 201))) {
            assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
    }

    @Test
    void aDayIsTheTurnsDayInItsTimeZone() throws Exception {
        // 2026-03-01T16:00Z 는 서울의 3월 2일 01시다.
        line("2026-03-01T16:00:00Z", "ada", Action.GROUP_CHANGED, "group:9", "members");

        JsonNode body = call("aud", "view", "all", "from", "2026-03-02", "to", "2026-03-02").path("data").path("body");

        assertThat(actions(body)).containsExactly("GROUP_CHANGED");
        assertThat(body.path("lines").get(0).path("loggedAt").asText()).isEqualTo("2026-03-02T01:00:00+09:00");
    }

    @Test
    void aCallsLineHandsOutItsCallIdAndTokenId() throws Exception {
        audit.record(new AuditEntry(Instant.parse("2026-03-04T00:00:00Z"), "s-1", "wf-1", "ada", Action.TOOL_RESULT,
                "AskData", null, "OK", null, 10, null, "jti-1", "call-1"));

        JsonNode line = call("aud", "view", "all", "target", "AskData").path("data").path("body").path("lines").get(0);

        assertThat(line.path("callId").asText()).isEqualTo("call-1");
        assertThat(line.path("tokenId").asText()).isEqualTo("jti-1");
    }

    @Test
    void theToolAdvertisesEveryActionKind() {
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) ReadAgentAuditLogTool.definition().getParameters()
                .get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> kind = (Map<String, Object>) properties.get("actionKind");

        assertThat(kind.get("enum")).isEqualTo(Arrays.stream(AuditKind.values()).map(Enum::name).toList());
    }

    private JsonNode call(String person, Object... kv) throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        ReadAgentAuditLogTool tool = new ReadAgentAuditLogTool(access, person, SEOUL);
        return JSON.readTree(tool.execute(new WorkflowControl("workflow-1", e -> { }), "call-1", ReadAgentAuditLogTool.NAME, args));
    }

    private void line(String at, String actor, Action action, String target, String code) {
        audit.record(new AuditEntry(Instant.parse(at), null, null, actor, action, target, null, code, null, null));
    }

    private int lines() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log", Integer.class);
    }

    private static List<String> actors(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("lines").forEach(l -> out.add(l.path("actor").asText()));
        return out;
    }

    private static List<String> actions(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("lines").forEach(l -> out.add(l.path("action").asText()));
        return out;
    }
}
