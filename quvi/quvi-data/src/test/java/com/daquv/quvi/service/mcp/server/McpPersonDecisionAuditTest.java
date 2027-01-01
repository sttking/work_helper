package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.issue.IssueDto;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a decision a person makes through an MCP elicitation (a Pull Request merge, review or decline,
 * an Issue created or edited, a Suggestion applied or dismissed) leaves, as that person, the Audit Log line the screen's own path
 * would leave at the common entrance — the same Action and Target — and a refused one leaves that line blocked with
 * its reason. The common entrance skips the MCP path, so without it such a decision is in no line. A decision the
 * person did not take leaves no line.
 *
 * Rule: AU-I3
 */
class McpPersonDecisionAuditTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Map<String, Object> ARGS = Map.of("id", 5);

    private final SuggestionApplyService suggestions = mock(SuggestionApplyService.class);
    private final SlVersionController versions = mock(SlVersionController.class);
    private final IssueController issues = mock(IssueController.class);
    private final SettingService settings = mock(SettingService.class);
    private final AuditLogService auditLog = mock(AuditLogService.class);
    private final AuditTargetNamer targetNamer = mock(AuditTargetNamer.class);
    private final McpPersonDecision decision = new McpPersonDecision(
            new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
            RequestStateUses.inMemory(), mock(ConfirmCardApplyService.class), suggestions, versions, issues, settings, auditLog, targetNamer,
            Clock.fixed(Instant.parse("2026-11-26T00:00:00Z"), ZoneOffset.UTC));

    McpPersonDecisionAuditTest() {
        when(suggestions.mayJudge("user1")).thenReturn(true);
        when(settings.universeIdOf("user1")).thenReturn(4L);
        when(targetNamer.nameOf(anyString(), any())).thenReturn(Optional.empty());
        when(targetNamer.nameOf(eq("/semantic-layer/versions/5/pr/merge"), isNull()))
                .thenReturn(Optional.of("Branch fix-revenue · Pull Request Revenue fix"));
        when(targetNamer.nameOf(eq("/semantic-layer/versions/5/reviews"), isNull()))
                .thenReturn(Optional.of("Branch fix-revenue · Pull Request Revenue fix"));
    }

    private JsonNode decide(String tool, ObjectNode card, String choice, Map<String, String> fields) {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false);
        data.set("suggestion", card);
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode toolResult = MAPPER.createObjectNode();
        toolResult.putArray("content").addObject().put("type", "text").put("text", raw.toString());
        ObjectNode request = MAPPER.createObjectNode();
        ObjectNode meta = request.putObject("params").putObject("_meta");
        meta.put(McpServer.META_PROTOCOL_VERSION, "2026-07-28");
        meta.putObject(McpServer.META_CLIENT_CAPABILITIES).putObject("elicitation").putObject("form");

        String state = decision.afterCall(request, true, "user1", tool, ARGS, 7L, toolResult)
                .path("requestState").asText();
        ObjectNode params = MAPPER.createObjectNode().put("requestState", state);
        ObjectNode content = params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY)
                .put("action", "accept").putObject("content").put(McpPersonDecision.CHOICE, choice);
        fields.forEach(content::put);
        return decision.resume(params, "user1", tool, ARGS, () -> 9L);
    }

    private static ObjectNode pullRequest(String act) {
        return MAPPER.createObjectNode().put("kind", "pull-request").put("act", act).put("versionId", 5)
                .put("title", "Revenue fix").put("branchName", "fix-revenue").put("verdict", "APPROVED");
    }

    @Test
    void aMergeIsRecordedAsTheVersionScreensMergeOfThatPullRequest() {
        when(versions.mergePullRequest(5L)).thenReturn(ResponseEntity.ok(SuccessResponse.success(null)));

        decide("EditVersions", pullRequest("merge"), "merge", Map.of());

        verify(auditLog).recordAs("user1", "POST /semantic-layer/versions/{id}/pr/merge",
                "Branch fix-revenue · Pull Request Revenue fix", true, null, null);
    }

    @Test
    void aRefusedReviewIsRecordedBlockedWithItsReason() {
        when(versions.review(eq(5L), any())).thenThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                "the proposer cannot review their own Pull Request"));

        JsonNode done = decide("EditVersions", pullRequest("review"), "review", Map.of(McpPersonDecision.TEXT,
                "looks fine"));

        assertThat(done.path("isError").asBoolean()).isTrue();
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLog).recordAs(eq("user1"), eq("POST /semantic-layer/versions/{id}/reviews"),
                eq("Branch fix-revenue · Pull Request Revenue fix"), eq(false), reason.capture(), summary.capture());
        assertThat(reason.getValue()).contains("cannot review their own Pull Request");
        assertThat(summary.getValue()).contains("APPROVED").contains("looks fine");
    }

    @Test
    void anIssueCreatedAndASuggestionDismissedAreRecordedAsTheirScreenPaths() {
        ObjectNode issue = MAPPER.createObjectNode().put("kind", "issue").put("title", "Monthly sales is off")
                .put("issueKind", "GOLD_SQL").put("draftId", "d1");
        issue.putArray("links");
        when(issues.create(any())).thenReturn(ResponseEntity.ok(SuccessResponse.success(null)));
        decide("EditIssues", issue, "create", Map.of());

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLog).recordAs(eq("user1"), eq("POST /issues"), eq("/issues"), eq(true), isNull(),
                summary.capture());
        assertThat(summary.getValue()).contains("Monthly sales is off");

        ObjectNode queued = MAPPER.createObjectNode().put("suggestionId", "s1").put("reason", "unused");
        decide("ReviewSuggestion", queued, "dismiss", Map.of(McpPersonDecision.TEXT, "duplicate"));

        verify(suggestions).dismiss(4L, "s1", "duplicate", "user1");
        verify(auditLog).recordAs(eq("user1"), eq("POST /suggestions/{id}/dismiss"), eq("/suggestions/s1/dismiss"),
                eq(true), isNull(), eq("{\"note\":\"duplicate\"}"));
    }

    @Test
    void aSuggestionAppliedIsRecordedAsTheScreensApplyAndARefusedOneBlocked() {
        ObjectNode queued = MAPPER.createObjectNode().put("suggestionId", "s1").put("reason", "missing case");
        when(suggestions.apply(4L, "s1", 9L, null, false, "user1"))
                .thenReturn(new SuggestionApplyService.Applied(null, null, false));
        decide("ReviewSuggestion", queued, "apply", Map.of());

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLog).recordAs(eq("user1"), eq("POST /suggestions/{id}/apply"), eq("/suggestions/s1/apply"),
                eq(true), isNull(), summary.capture());
        assertThat(summary.getValue()).contains("\"versionId\":9");

        ObjectNode taken = MAPPER.createObjectNode().put("suggestionId", "s2").put("reason", "missing case");
        when(suggestions.apply(4L, "s2", 9L, null, false, "user1")).thenThrow(new BusinessException(
                ExceptionMessage.INVALID_INPUT, "this Suggestion was already decided"));
        JsonNode done = decide("ReviewSuggestion", taken, "apply", Map.of());

        assertThat(done.path("isError").asBoolean()).isTrue();
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(auditLog).recordAs(eq("user1"), eq("POST /suggestions/{id}/apply"), eq("/suggestions/s2/apply"),
                eq(false), reason.capture(), any());
        assertThat(reason.getValue()).contains("already decided");
    }

    @Test
    void anIssueEditRefusedForAChangedFieldIsRecordedBlocked() {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "issue-edit").put("issueId", 3);
        card.putArray("changes").addObject().put("field", "title").put("current", "Old").put("suggested", "New");
        when(issues.get(3L)).thenReturn(ResponseEntity.ok(SuccessResponse.success(new IssueDto(3L, null,
                "Changed by someone", null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null))));

        decide("EditIssues", card, "apply", Map.of());

        verify(issues, never()).update(any(), any());
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(auditLog).recordAs(eq("user1"), eq("POST /issues/{id}"), eq("/issues/3"), eq(false), reason.capture(),
                isNull());
        assertThat(reason.getValue()).contains("changed after the proposal");
    }

    @Test
    void aDecisionThePersonDidNotTakeLeavesNoLine() {
        decide("EditVersions", pullRequest("merge"), "cancel", Map.of());

        verify(auditLog, never()).recordAs(anyString(), anyString(), any(), anyBoolean(), any(), any());
    }
}
