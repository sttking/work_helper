package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — when a decision a person answered on the MCP surface fails on the server, the tool result
 * carries the fixed wording and the error ID, never the failure's raw text; a refusal the person can act on keeps its
 * sentence.
 *
 * Rule: SS-I9
 */
class McpPersonDecisionFailureWordingTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Map<String, Object> ARGS = Map.of("name", "net_sales");
    private static final String RAW = "could not execute statement; SQL [update quvi_internal set secret_col = 1]";

    private final ConfirmCardApplyService confirmCards = mock(ConfirmCardApplyService.class);
    private final McpPersonDecision decision = new McpPersonDecision(
            new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
            RequestStateUses.inMemory(), confirmCards,
            mock(SuggestionApplyService.class), mock(SlVersionController.class), mock(IssueController.class),
            mock(SettingService.class), mock(AuditLogService.class), mock(AuditTargetNamer.class),
            Clock.fixed(Instant.parse("2026-11-26T00:00:00Z"), ZoneOffset.UTC));

    @AfterEach
    void clearRequestId() {
        MDC.remove("requestId");
    }

    private String applied() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true);
        data.putArray("targets").add("net_sales");
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode toolResult = MAPPER.createObjectNode();
        toolResult.putArray("content").addObject().put("type", "text").put("text", raw.toString());
        ObjectNode request = MAPPER.createObjectNode();
        ObjectNode meta = request.putObject("params").putObject("_meta");
        meta.put(McpServer.META_PROTOCOL_VERSION, "2026-07-28");
        meta.putObject(McpServer.META_CLIENT_CAPABILITIES).putObject("elicitation").putObject("form");

        String state = decision.afterCall(request, true, "user1", "DeleteExpression", ARGS, 7L, toolResult)
                .path("requestState").asText();
        ObjectNode params = MAPPER.createObjectNode().put("requestState", state);
        params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY).put("action", "accept")
                .putObject("content").put(McpPersonDecision.CHOICE, "apply");
        JsonNode done = decision.resume(params, "user1", "DeleteExpression", ARGS, () -> 9L);
        assertThat(done.path("isError").asBoolean()).isTrue();
        return done.path("content").path(0).path("text").asText();
    }

    @Test
    void aServerFailureShowsTheFixedWordingAndTheErrorIdNotItsRawText() {
        when(confirmCards.apply(any(), anyString(), any(), anyString()))
                .thenThrow(new BusinessException(ExceptionMessage.INTERNAL_ERROR, RAW));
        MDC.put("requestId", "req-42");

        assertThat(applied()).contains("req-42").doesNotContain("secret_col", "quvi_internal");
    }

    @Test
    void aRefusalKeepsItsSentence() {
        when(confirmCards.apply(any(), anyString(), any(), anyString()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "net_sales is used by 2 Metrics"));

        assertThat(applied()).contains("net_sales is used by 2 Metrics");
    }
}
