package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.i18n.PersonUiLanguage;
import com.daquv.quvi.i18n.UiLanguage;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the question and the field titles an approval card puts to a person follow that person's screen
 * language, product vocabulary stays as written, and the values the server takes back as the answer do not change with it.
 *
 * Rule: MSF-C8
 */
class McpPersonDecisionLanguageTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final PersonUiLanguage languages = mock(PersonUiLanguage.class);
    private final McpPersonDecision decision = new McpPersonDecision(
            new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null), RequestStateUses.inMemory(),
            mock(ConfirmCardApplyService.class), mock(SuggestionApplyService.class), mock(SlVersionController.class),
            mock(IssueController.class), mock(SettingService.class), mock(AuditLogService.class),
            mock(AuditTargetNamer.class), Clock.fixed(Instant.parse("2026-12-07T00:00:00Z"), ZoneOffset.UTC));

    McpPersonDecisionLanguageTest() {
        when(languages.of("ko-user")).thenReturn(UiLanguage.KO);
        when(languages.of("en-user")).thenReturn(UiLanguage.EN);
        decision.setPersonUiLanguage(languages);
    }

    private static JsonNode mergeCard() {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "branch").put("act", "merge")
                .put("versionId", 5).put("branchName", "feature-x").put("mode", "direct");
        ObjectNode data = MAPPER.createObjectNode().put("applied", false);
        data.set("suggestion", card);
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw.toString());
        return result;
    }

    private static JsonNode request() {
        ObjectNode request = MAPPER.createObjectNode();
        ObjectNode meta = request.putObject("params").putObject("_meta");
        meta.put(McpServer.META_PROTOCOL_VERSION, "2026-07-28");
        meta.putObject(McpServer.META_CLIENT_CAPABILITIES).putObject("elicitation").putObject("form");
        return request;
    }

    private JsonNode ask(String userId) {
        return decision.afterCall(request(), true, userId, "EditVersions", Map.of("op", "merge"), 5L, mergeCard())
                .path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params");
    }

    @Test
    void aKoreanPersonIsAskedInKoreanWithTheProductVocabularyUntranslated() {
        JsonNode params = ask("ko-user");

        assertThat(params.path("message").asText()).contains("Branch feature-x", "main", "Universe")
                .containsPattern("[\\uAC00-\\uD7A3]").doesNotContain("proposes to");
        assertThat(params.path("requestedSchema").path("properties").path("choice").path("title").asText())
                .isEqualTo("결정");
    }

    @Test
    void anEnglishPersonIsAskedInEnglish() {
        JsonNode params = ask("en-user");

        assertThat(params.path("message").asText()).startsWith("Merges Branch feature-x into main.")
                .doesNotContainPattern("[\\uAC00-\\uD7A3]");
        assertThat(params.path("requestedSchema").path("properties").path("choice").path("title").asText())
                .isEqualTo("Decision");
    }

    @Test
    void theChoiceValuesTheServerTakesBackAreTheSameInEveryLanguage() {
        JsonNode values = ask("ko-user").path("requestedSchema").path("properties").path("choice").path("enum");

        assertThat(values).extracting(JsonNode::asText).containsExactly("merge", "cancel");
        assertThat(ask("en-user").path("requestedSchema").path("properties").path("choice").path("enum"))
                .isEqualTo(values);
    }

    @Test
    void aQuestionRetriedWithoutAnAnswerKeepsTheLanguageItWasAskedIn() {
        JsonNode first = decision.afterCall(request(), true, "ko-user", "EditVersions", Map.of("op", "merge"), 5L,
                mergeCard());
        // 언어가 그새 바뀌어도 서명한 state 에 실린 글이 그대로 다시 나간다
        when(languages.of("ko-user")).thenReturn(UiLanguage.EN);
        JsonNode again = decision.resume(retryWithoutAnswer(first), "ko-user", "EditVersions", Map.of("op", "merge"),
                () -> 5L);

        JsonNode askedParams = first.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params");
        JsonNode againParams = again.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params");
        assertThat(againParams.path("message").asText()).isEqualTo(askedParams.path("message").asText());
        assertThat(againParams.path("requestedSchema")).isEqualTo(askedParams.path("requestedSchema"));
        assertThat(againParams.path("requestedSchema").path("properties").path("choice").path("title").asText())
                .isEqualTo("결정");
    }

    private static JsonNode retryWithoutAnswer(JsonNode asked) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("requestState", asked.path("requestState").asText());
        return params;
    }
}
