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
import com.daquv.quvi.exception.ExceptionMessage;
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
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — on the MCP operator surface a card that takes a secret the person types, or issues one shown to
 * the person, is never asked as a form whose answer passes through the client: it opens as a link to a QUVI page, the
 * page applies it as the signed-in person it was raised for, and the client's retry reads only whether it was applied,
 * cancelled or not finished, never a secret. The link opens for no one else, the page and the retry answer it once
 * between them, a refused press can be pressed again, and declining the link closes the page. A client that cannot
 * open a link is told nothing was written.
 *
 * Rule: MSF-C9, SEC-I8, SEC-I9
 */
class McpSecretCardTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");
    private static final String TOOL = "EditResources";
    private static final Map<String, Object> ARGS = Map.of("area", "dbSources", "op", "add",
            "values", Map.of("dbType", "POSTGRESQL", "dbUserPw", Map.of("secret", true)));
    private static final String TYPED = "typed-pw-9f2c";
    private static final String AGENT_MESSAGE = "Not applied — the card also asks the person to type dbUserPw.";

    private final ConfirmCardApplyService confirmCards = mock(ConfirmCardApplyService.class);
    private final McpOAuthSigningKey key = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null);
    private final McpOAuthGrantStore uses = RequestStateUses.inMemory();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final McpSecretCard page = new McpSecretCard(key, uses, confirmCards, mock(AuditLogService.class),
            new PublicBaseUrl("https://quvi.example.com/"), clock);
    private final McpPersonDecision decision = new McpPersonDecision(key, uses, confirmCards,
            mock(SuggestionApplyService.class), mock(SlVersionController.class), mock(IssueController.class),
            mock(SettingService.class), mock(AuditLogService.class), mock(AuditTargetNamer.class), clock);

    McpSecretCardTest() {
        decision.setSecretCards(page);
        when(confirmCards.apply(any(), anyString(), anyMap(), anyMap(), anyString()))
                .thenReturn(new ConfirmCardApplied(Map.of("id", "12"), List.of()));
    }

    private static JsonNode request(String... modes) {
        ObjectNode request = MAPPER.createObjectNode();
        ObjectNode meta = request.putObject("params").putObject("_meta");
        meta.put(McpServer.META_PROTOCOL_VERSION, "2026-07-28");
        ObjectNode elicitation = meta.putObject(McpServer.META_CLIENT_CAPABILITIES).putObject("elicitation");
        for (String mode : modes) {
            elicitation.putObject(mode);
        }
        return request;
    }

    private static JsonNode secretCardResult() {
        ObjectNode data = MAPPER.createObjectNode().put("message", AGENT_MESSAGE).put("applied", false)
                .put("confirmRequired", true);
        data.putArray("targets").add("postgresql://db.example.com/sales");
        data.putArray("changes").addObject().put("target", "dbType").put("from", "").put("to", "POSTGRESQL");
        data.putArray("secretFields").add("dbUserPw");
        ObjectNode card = data.putObject("card").put("tool", TOOL).put("versionId", 7);
        card.set("arguments", MAPPER.valueToTree(ARGS));
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw.toString());
        return result;
    }

    private JsonNode ask() {
        return decision.afterCall(request("form", "url"), true, "user1", TOOL, ARGS, 7L, secretCardResult());
    }

    private static JsonNode params(JsonNode asked) {
        return asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params");
    }

    private static String token(JsonNode asked) {
        String url = params(asked).path("url").asText();
        String query = "?" + McpSecretCard.CARD_PARAM + "=";
        return url.substring(url.indexOf(query) + query.length());
    }

    private JsonNode retry(JsonNode asked, String action) {
        ObjectNode params = MAPPER.createObjectNode().put("requestState", asked.path("requestState").asText());
        params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY).put("action", action);
        return decision.resume(params, "user1", TOOL, ARGS, () -> 7L);
    }

    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asText();
    }

    @Test
    void aSecretCardIsALinkToTheConsoleCardNeverAForm() {
        JsonNode asked = ask();

        assertThat(asked.path("resultType").asText()).isEqualTo("input_required");
        assertThat(params(asked).path("mode").asText()).isEqualTo("url");
        assertThat(params(asked).has("requestedSchema")).isFalse();
        assertThat(params(asked).path("url").asText()).startsWith("https://quvi.example.com/quvi-bot/secret-card?card=");
        assertThat(params(asked).path("message").asText()).contains("dbType").doesNotContain(AGENT_MESSAGE);

        Map<String, Object> view = page.view(token(asked), "user1");
        JsonNode card = MAPPER.valueToTree(view.get("card"));
        assertThat(card.path("secretFields")).extracting(JsonNode::asText).containsExactly("dbUserPw");
        assertThat(card.path("card").path("tool").asText()).isEqualTo(TOOL);
        assertThat(card.has("message")).isFalse();
    }

    @Test
    void aClientThatCannotOpenALinkIsToldNothingWasWritten() {
        JsonNode result = decision.afterCall(request("form"), true, "user1", TOOL, ARGS, 7L, secretCardResult());

        assertThat(result.path("resultType").isMissingNode()).isTrue();
        assertThat(result.toString()).contains("Nothing was written").contains("URL-mode elicitation")
                .doesNotContain(AGENT_MESSAGE);
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyMap(), anyString());
    }

    @Test
    void thePageAppliesAsThePersonAndTheRetryReadsOnlyThatItWasApplied() {
        JsonNode asked = ask();

        page.apply(token(asked), Map.of("dbUserPw", TYPED), "user1");
        JsonNode read = retry(asked, "accept");

        verify(confirmCards).apply(eq(7L), eq(TOOL), eq(ARGS), eq(Map.of("dbUserPw", TYPED)), eq("user1"));
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyString());
        assertThat(text(read)).contains("Applied by the person on the card page").doesNotContain(TYPED);
        assertThat(read.path("isError").asBoolean()).isFalse();
        assertThatThrownBy(() -> page.apply(token(asked), Map.of("dbUserPw", TYPED), "user1"))
                .isInstanceOf(BusinessException.class);
        verify(confirmCards, times(1)).apply(any(), anyString(), anyMap(), anyMap(), anyString());
    }

    @Test
    void theLinkOpensForNoOneElseAndATamperedLinkForNoOne() {
        String token = token(ask());
        String tampered = token.substring(0, 10) + (token.charAt(10) == 'A' ? 'B' : 'A') + token.substring(11);

        assertThatThrownBy(() -> page.view(token, "user2")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> page.apply(token, Map.of("dbUserPw", TYPED), "user2"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> page.view(tampered, "user1")).isInstanceOf(BusinessException.class);
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyMap(), anyString());
    }

    @Test
    void aRefusedPressWritesNothingAndCanBePressedAgain() {
        JsonNode asked = ask();
        when(confirmCards.apply(any(), anyString(), anyMap(), eq(Map.of("dbUserPw", "short")), anyString()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "refused"));

        assertThatThrownBy(() -> page.apply(token(asked), Map.of("dbUserPw", "short"), "user1"))
                .isInstanceOf(BusinessException.class);
        page.apply(token(asked), Map.of("dbUserPw", TYPED), "user1");

        assertThat(text(retry(asked, "accept"))).contains("Applied by the person on the card page");
    }

    @Test
    void decliningTheLinkClosesThePage() {
        JsonNode asked = ask();

        JsonNode read = retry(asked, "decline");

        assertThat(text(read)).contains("did not open the card page").contains("Nothing was written");
        // Neither a page already open nor one opened now calls it answered: nobody answered it, and nothing was saved.
        assertThatThrownBy(() -> page.apply(token(asked), Map.of("dbUserPw", TYPED), "user1"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("닫힌 카드");
        assertThatThrownBy(() -> page.cancel(token(asked), "user1"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("닫힌 카드");
        assertThatThrownBy(() -> page.view(token(asked), "user1"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("닫힌 카드");
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyMap(), anyString());
    }

    @Test
    void anUnansweredPageIsAskedAgainWithTheSameLinkUntilThePersonCancels() {
        JsonNode asked = ask();

        JsonNode again = retry(asked, "accept");
        assertThat(again.path("resultType").asText()).isEqualTo("input_required");
        assertThat(params(again).path("url").asText()).isEqualTo(params(asked).path("url").asText());

        page.cancel(token(again), "user1");
        assertThat(text(retry(again, "accept"))).contains("cancelled").contains("Nothing was written");
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyMap(), anyString());
    }
}
