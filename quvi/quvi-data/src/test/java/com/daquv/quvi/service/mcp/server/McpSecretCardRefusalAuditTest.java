package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.tool.ConfirmCardApplied;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthGrantStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a press of [Apply] on a secret card an MCP client opened as a link, refused before the tool runs
 * because the link is someone else's, has expired or was already answered, leaves one blocked line of the tool call the
 * card carries, with the presser as Actor. The common entrance skips a press of a card it could read, so without it
 * the attempt is in no line. A link that cannot be read carries no tool call; that press is not skipped at the common
 * entrance, which records it as a blocked request.
 *
 * Rule: AU-I2, AU-I3
 */
class McpSecretCardRefusalAuditTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");
    private static final String TOOL = "EditResources";
    private static final Map<String, Object> ARGS = Map.of("area", "dbSources", "op", "add",
            "values", Map.of("dbType", "POSTGRESQL", "dbUserPw", Map.of("secret", true)));

    private final ConfirmCardApplyService confirmCards = mock(ConfirmCardApplyService.class);
    private final AuditLogService auditLog = mock(AuditLogService.class);
    private final McpOAuthSigningKey key = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null);
    private final McpOAuthGrantStore uses = RequestStateUses.inMemory();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final McpSecretCard page = pageAt(clock);
    private final McpPersonDecision decision = new McpPersonDecision(key, uses, confirmCards,
            mock(SuggestionApplyService.class), mock(SlVersionController.class), mock(IssueController.class),
            mock(SettingService.class), mock(AuditLogService.class), mock(AuditTargetNamer.class), clock);

    McpSecretCardRefusalAuditTest() {
        decision.setSecretCards(page);
        when(confirmCards.apply(any(), anyString(), anyMap(), anyMap(), anyString()))
                .thenReturn(new ConfirmCardApplied(Map.of("id", "12"), List.of()));
    }

    private McpSecretCard pageAt(Clock at) {
        return new McpSecretCard(key, uses, confirmCards, auditLog, new PublicBaseUrl("https://quvi.example.com/"), at);
    }

    private String link() {
        ObjectNode request = MAPPER.createObjectNode();
        ObjectNode meta = request.putObject("params").putObject("_meta");
        meta.put(McpServer.META_PROTOCOL_VERSION, "2026-07-28");
        meta.putObject(McpServer.META_CLIENT_CAPABILITIES).putObject("elicitation").putObject("url");

        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true);
        data.putArray("secretFields").add("dbUserPw");
        ObjectNode card = data.putObject("card").put("tool", TOOL).put("versionId", 7);
        card.set("arguments", MAPPER.valueToTree(ARGS));
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw.toString());

        JsonNode asked = decision.afterCall(request, true, "user1", TOOL, ARGS, 7L, result);
        String url = asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params").path("url").asText();
        String query = "?" + McpSecretCard.CARD_PARAM + "=";
        return url.substring(url.indexOf(query) + query.length());
    }

    private void assertOneBlockedToolLine(String actor) {
        verify(auditLog, times(1)).recordAs(eq(actor), eq("tool." + TOOL), any(), eq(false), anyString(), any());
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyMap(), anyString());
    }

    @Test
    void pressingSomeoneElsesLinkIsTheirToolLineBlocked() {
        String token = link();

        assertThat(page.readable(token)).isTrue();
        assertThatThrownBy(() -> page.apply(token, Map.of("dbUserPw", "x"), "user2"))
                .isInstanceOf(BusinessException.class);

        assertOneBlockedToolLine("user2");
    }

    @Test
    void pressingAnExpiredCardIsTheToolLineBlocked() {
        String token = link();
        McpSecretCard later = pageAt(Clock.fixed(NOW.plusSeconds(86_400), ZoneOffset.UTC));

        assertThatThrownBy(() -> later.apply(token, Map.of("dbUserPw", "x"), "user1"))
                .isInstanceOf(BusinessException.class);

        assertOneBlockedToolLine("user1");
    }

    @Test
    void pressingAnAlreadyAnsweredCardIsTheToolLineBlocked() {
        String token = link();
        page.cancel(token, "user1");

        assertThatThrownBy(() -> page.apply(token, Map.of("dbUserPw", "x"), "user1"))
                .isInstanceOf(BusinessException.class);

        assertOneBlockedToolLine("user1");
    }

    @Test
    void anUnreadableLinkIsLeftToTheCommonEntrance() {
        String token = link();
        String tampered = token.substring(0, 10) + (token.charAt(10) == 'A' ? 'B' : 'A') + token.substring(11);

        assertThat(page.readable(tampered)).isFalse();
        assertThat(page.readable(" ")).isFalse();
        assertThatThrownBy(() -> page.apply(tampered, Map.of("dbUserPw", "x"), "user1"))
                .isInstanceOf(BusinessException.class);

        verify(auditLog, never()).recordAs(anyString(), anyString(), any(), anyBoolean(), any(), any());
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyMap(), anyString());
    }
}
