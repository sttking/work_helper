package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthGrantStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Purpose: invariant — ExecuteSql's write on the MCP data surface is asked through the client and never runs unasked: the
 * person reads its effects outside the DB, permission changes and unread parts before its verb, then its summary and
 * SQL, and picks approve or decline with a free-text reason; a client that cannot ask gets the result with the line
 * that nothing was written; an approve runs the statement as sent through the data surface's own path once, and the
 * same requestState sent again runs nothing; a decline runs nothing and is recorded with its reason; a requestState
 * issued for other SQL is refused; a run refused before it starts leaves the question answerable. An insert from a
 * query is asked with that query's own breakdown — its conditions, grouping and row limit, and whether it is partial.
 *
 * Rule: MSF-C8, QB-C12
 */
class McpDataSurfaceWriteDecisionTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Map<String, Object> ARGS = Map.of("sql", "DELETE FROM orders WHERE status = 'open'");

    private final ConfirmCardApplyService confirmCards = mock(ConfirmCardApplyService.class);
    private final McpOAuthGrantStore uses = RequestStateUses.inMemory();
    private final McpPersonDecision decision = new McpPersonDecision(
            new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null), uses, confirmCards,
            mock(SuggestionApplyService.class), mock(SlVersionController.class), mock(IssueController.class),
            mock(SettingService.class), mock(AuditLogService.class), mock(AuditTargetNamer.class),
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));

    private static JsonNode writeAsked() {
        ObjectNode data = MAPPER.createObjectNode().put("message", "Not run yet — tell them what it does.")
                .put("applied", false).put("confirmRequired", true);
        data.putArray("targets").add("orders");
        ObjectNode statement = data.putObject("writeBreakdown").putArray("statements").addObject();
        statement.putArray("outside_effects").add("dblink_exec");
        statement.put("action", "DELETE");
        statement.putArray("target").add("orders");
        statement.put("scale", 42);
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw.toString());
        return result;
    }

    private static JsonNode insertFromQueryAsked() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true);
        ObjectNode statement = data.putObject("writeBreakdown").putArray("statements").addObject();
        statement.put("action", "INSERT");
        statement.putArray("target").add("archive");
        statement.putArray("values").addObject().putArray("columns").add("id");
        ObjectNode query = statement.putObject("insert_query");
        query.putArray("filters").addObject().put("column", "kind").put("op", "=").put("value", "closed");
        query.putArray("group_by").addObject().put("column", "region");
        query.put("limit", 10);
        query.put("partial", true);
        query.putObject("coverage").put("predicates", 1);
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw.toString());
        return result;
    }

    private static JsonNode request(boolean elicitation) {
        ObjectNode request = MAPPER.createObjectNode();
        ObjectNode meta = request.putObject("params").putObject("_meta");
        meta.put(McpServer.META_PROTOCOL_VERSION, "2026-07-28");
        if (elicitation) {
            meta.putObject(McpServer.META_CLIENT_CAPABILITIES).putObject("elicitation").putObject("form");
        }
        return request;
    }

    private static ObjectNode answer(String state, String choice, String reason) {
        ObjectNode params = MAPPER.createObjectNode().put("requestState", state);
        ObjectNode content = params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY)
                .put("action", "accept").putObject("content").put(McpPersonDecision.CHOICE, choice);
        if (reason != null) {
            content.put(McpPersonDecision.TEXT, reason);
        }
        return params;
    }

    private static JsonNode ran() {
        ObjectNode result = MAPPER.createObjectNode().put("isError", false);
        result.putArray("content").addObject().put("type", "text").put("text", "{\"success\":true}");
        return result;
    }

    @Test
    void theWriteIsAskedWithWhatThePersonReadsFirstAndChoicesApproveOrDecline() {
        JsonNode asked = decision.afterCall(request(true), true, "user1", "ExecuteSql", ARGS, null, writeAsked());

        assertThat(asked.path("resultType").asText()).isEqualTo("input_required");
        JsonNode params = asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params");
        assertThat(params.path("requestedSchema").path("properties").path("choice").path("enum"))
                .extracting(JsonNode::asText).containsExactly("approve", "decline");
        assertThat(params.path("requestedSchema").path("properties").has(McpPersonDecision.TEXT)).isTrue();
        String message = params.path("message").asText();
        assertThat(message.indexOf("dblink_exec")).isLessThan(message.indexOf("DELETE"));
        assertThat(message).contains("Estimated rows: 42", ARGS.get("sql").toString())
                .doesNotContain("tell them what it does");
    }

    @Test
    void anInsertFromAQueryIsAskedWithThatQuerysBreakdown() {
        Map<String, Object> args = Map.of("sql", "INSERT INTO archive (id) SELECT id FROM orders WHERE kind = 'closed'");
        JsonNode asked = decision.afterCall(request(true), true, "user1", "ExecuteSql", args, null,
                insertFromQueryAsked());

        String message = asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params").path("message")
                .asText();
        assertThat(message).contains("Query it takes its rows from", "Only part of this query is broken down",
                "closed", "region", "Row limit: 10").doesNotContain("predicates");
        assertThat(message.indexOf("closed")).isLessThan(message.indexOf("SQL:"));
    }

    @Test
    void aClientThatCannotAskIsToldNothingWasWritten() {
        JsonNode result = decision.afterCall(request(false), true, "user1", "ExecuteSql", ARGS, null, writeAsked());

        assertThat(result.path("resultType").isMissingNode()).isTrue();
        assertThat(result.toString()).contains("Nothing was written").doesNotContain("tell them what it does");
    }

    @Test
    void anApproveRunsTheStatementOnceThroughTheDataSurface() {
        String state = decision.afterCall(request(true), true, "user1", "ExecuteSql", ARGS, null, writeAsked())
                .path("requestState").asText();
        AtomicInteger runs = new AtomicInteger();
        McpPersonDecision.DataSurfaceWrite surface = arguments -> {
            assertThat(arguments).isEqualTo(ARGS);
            runs.incrementAndGet();
            return ran();
        };

        JsonNode first = decision.resume(answer(state, "approve", null), "user1", "ExecuteSql", ARGS, () -> null,
                surface);
        JsonNode again = decision.resume(answer(state, "approve", null), "user1", "ExecuteSql", ARGS, () -> null,
                surface);

        assertThat(first.path("isError").asBoolean()).isFalse();
        assertThat(again.path("isError").asBoolean()).isTrue();
        assertThat(runs).hasValue(1);
        verifyNoInteractions(confirmCards);
    }

    @Test
    void aRunRefusedBeforeItStartsLeavesTheQuestionAnswerable() {
        String state = decision.afterCall(request(true), true, "user1", "ExecuteSql", ARGS, null, writeAsked())
                .path("requestState").asText();
        AtomicInteger runs = new AtomicInteger();

        JsonNode refused = decision.resume(answer(state, "approve", null), "user1", "ExecuteSql", ARGS, () -> null,
                arguments -> {
                    runs.incrementAndGet();
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT, "writes are off now");
                });
        JsonNode retried = decision.resume(answer(state, "approve", null), "user1", "ExecuteSql", ARGS, () -> null,
                arguments -> {
                    runs.incrementAndGet();
                    return ran();
                });

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(retried.path("isError").asBoolean()).isFalse();
        assertThat(runs).hasValue(2);
    }

    @Test
    void aDeclineRunsNothingAndIsRecordedWithItsReason() {
        String state = decision.afterCall(request(true), true, "user1", "ExecuteSql", ARGS, null, writeAsked())
                .path("requestState").asText();
        AtomicInteger runs = new AtomicInteger();

        JsonNode done = decision.resume(answer(state, "decline", "wrong table"), "user1", "ExecuteSql", ARGS,
                () -> null, arguments -> {
                    runs.incrementAndGet();
                    return ran();
                });

        assertThat(done.toString()).contains("Nothing was written");
        assertThat(runs).hasValue(0);
        verify(confirmCards).decline("ExecuteSql", ARGS, "wrong table", "user1", WriteTrail.VIA_FORM);
    }

    @Test
    void aRequestStateIssuedForOtherSqlRunsNothing() {
        String state = decision.afterCall(request(true), true, "user1", "ExecuteSql", ARGS, null, writeAsked())
                .path("requestState").asText();
        AtomicInteger runs = new AtomicInteger();

        JsonNode done = decision.resume(answer(state, "approve", null), "user1", "ExecuteSql",
                Map.of("sql", "DROP TABLE orders"), () -> null, arguments -> {
                    runs.incrementAndGet();
                    return ran();
                });

        assertThat(done.path("isError").asBoolean()).isTrue();
        assertThat(runs).hasValue(0);
    }
}
