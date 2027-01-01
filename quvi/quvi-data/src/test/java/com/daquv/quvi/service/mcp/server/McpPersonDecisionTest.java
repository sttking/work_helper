package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditIssuesHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.issue.IssueCardPressRequest;
import com.daquv.quvi.dto.issue.IssueCloseRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueLinkDto;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.dto.sl.OpenPullRequestRequest;
import com.daquv.quvi.dto.sl.PartialMergeRequest;
import com.daquv.quvi.dto.sl.SlReviewRequest;
import com.daquv.quvi.dto.sl.UpdateBranchRequest;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthGrantStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static com.daquv.quvi.fixture.OutputSchemaConformance.whenCallSucceeds;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — on the MCP operator surface a person decides what a console card would ask, with no stream open:
 * a tool result that asks a person becomes an {@code input_required} elicitation for a client that declares one, and
 * the retry runs the card's [Apply] as that person only on an accepted answer with the requestState issued to that
 * person for that very call and not yet expired, and runs it once: the same requestState sent again — to any instance,
 * or as the question it was asked again with — is refused, unless the apply was refused and wrote nothing. The person is shown what the card shows — the values the press writes
 * and what goes with it — never the message written to the agent. A client that cannot ask is told nothing was written,
 * and the answer card's decision inputs, shown to the person, do not reach that client's agent. An accepted Issue edit
 * card writes the new values the card shows, skipping a field already at its new value. Applying a Suggestion whose
 * edit tool lists what else changes writes nothing and asks the person again with that list; only their second apply,
 * on the Branch the list was measured on, runs it confirmed. A person who cannot judge a Suggestion (an Auditor) is
 * not asked to apply or dismiss it; they are told it stays in the Suggestion queue. Suggestions one call left together
 * (one per Eval Case) are decided by one answer, each on its own: one refused is named in the result and does not undo
 * the others. The notice that a gone pin moved
 * to main, written at the head of the call's result, is not lost when that result turns into a question: it opens the
 * question the person is shown, and still does when the question is asked again. Nor is it lost when the pin moves as
 * the person's answer takes the Branch and that answer is asked again: it opens the new question. A Universe is
 * dissolved only under the name the person who confirms typed — a name the agent passed is neither offered nor used.
 * A bulk Column Label card changes only the rows it showed, and the question names the ids it leaves alone.
 *
 * Rule: CL-I8, MSF-A3, MSF-C8, DN-C4, ISS-C11, SG-I2, SG-I11, SG-I25, SV-I28, UNI-C14, AOP-I4
 */
class McpPersonDecisionTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Instant NOW = Instant.parse("2026-11-26T00:00:00Z");
    private static final Map<String, Object> ARGS = Map.of("name", "net_sales");

    private static final String AGENT_MESSAGE = "A card with this impact now stands in front of the operator — you "
            + "cannot. Do not call again to apply it.";

    private final ConfirmCardApplyService confirmCards = mock(ConfirmCardApplyService.class);
    private final SuggestionApplyService suggestions = mock(SuggestionApplyService.class);
    private final SlVersionController versions = mock(SlVersionController.class);
    private final IssueController issues = mock(IssueController.class);
    private final SettingService settings = mock(SettingService.class);
    private final McpOAuthSigningKey key = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null);
    // 인스턴스가 여럿이어도 기록은 하나다 — 시계가 다른 McpPersonDecision 들이 함께 쓴다
    private final McpOAuthGrantStore uses = RequestStateUses.inMemory();
    private final McpPersonDecision decision = at(NOW);

    McpPersonDecisionTest() {
        when(suggestions.mayJudge("user1")).thenReturn(true);
    }

    // 사람에게 물은 뒤와 사람이 정한 뒤의 결과마다 — 구조화된 결과를 켠 배포가 싣는 structuredContent 가 그 도구의 outputSchema 에
    // 맞는지도 잰다
    private McpPersonDecision at(Instant now) {
        return new McpPersonDecision(key, uses, confirmCards, suggestions, versions, issues, settings,
                mock(AuditLogService.class), mock(AuditTargetNamer.class), Clock.fixed(now, ZoneOffset.UTC)) {
            @Override
            public JsonNode resume(JsonNode params, String userId, String tool, Map<String, Object> arguments,
                                   DecisionBranch branch) {
                return whenCallSucceeds(tool, super.resume(params, userId, tool, arguments, branch));
            }

            @Override
            public JsonNode afterCall(JsonNode request, boolean inputRequiredAllowed, String userId, String tool,
                                      Map<String, Object> arguments, Long versionId, JsonNode result) {
                JsonNode after = super.afterCall(request, inputRequiredAllowed, userId, tool, arguments, versionId, result);
                // 그대로 지나간 결과는 이 시험이 지어 넣은 것이다 — 이 길이 만든 결과만 잰다
                return after == result ? after : whenCallSucceeds(tool, after);
            }
        };
    }

    private static JsonNode confirmResult() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true);
        data.putArray("targets").add("net_sales");
        return result(data);
    }

    private static JsonNode result(ObjectNode data) {
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw.toString());
        return result;
    }

    private static JsonNode cardResult(ObjectNode card) {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("message", AGENT_MESSAGE);
        data.set("suggestion", card);
        return result(data);
    }

    private static String message(JsonNode asked) {
        return asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params").path("message").asText();
    }

    private static JsonNode properties(JsonNode asked) {
        return asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params").path("requestedSchema")
                .path("properties");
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

    private static ObjectNode retry(String state, String action, String choice) {
        return retry(state, action, choice, Map.of());
    }

    private static ObjectNode retry(String state, String action, String choice, Map<String, String> fields) {
        ObjectNode params = MAPPER.createObjectNode().put("requestState", state);
        ObjectNode answer = params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY)
                .put("action", action);
        if (choice != null) {
            ObjectNode content = answer.putObject("content").put(McpPersonDecision.CHOICE, choice);
            fields.forEach(content::put);
        }
        return params;
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    @Test
    void aCardResultBecomesAnElicitationAndAnAcceptedRetryAppliesItAsThatPerson() {
        JsonNode asked = decision.afterCall(request(true), true, "user1", "DeleteExpression", ARGS, 7L,
                confirmResult());

        assertThat(asked.path("resultType").asText()).isEqualTo("input_required");
        JsonNode elicit = asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY);
        assertThat(elicit.path("method").asText()).isEqualTo("elicitation/create");
        assertThat(elicit.path("params").path("requestedSchema").path("properties").path("choice").path("enum"))
                .extracting(JsonNode::asText).containsExactly("apply", "cancel");

        AtomicInteger forks = new AtomicInteger();
        JsonNode done = decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1",
                "DeleteExpression", ARGS, () -> {
                    forks.incrementAndGet();
                    return 9L;
                });

        assertThat(done.path("isError").asBoolean()).isFalse();
        verify(confirmCards).apply(9L, "DeleteExpression", ARGS, "user1");
        assertThat(forks).hasValue(1);
    }

    @Test
    void theNoticeThatAGonePinMovedToMainOpensTheQuestionTheResultTurnsInto() {
        ObjectNode withNotice = confirmResult().deepCopy();
        ObjectNode notice = withNotice.withArray("content").insertObject(0).put("type", "text")
                .put("text", "Branch 'feature' that this connection was pinned to was merged into main.");
        notice.putObject("_meta").put(McpGonePin.NOTICE_META, true);

        JsonNode asked = decision.afterCall(request(true), true, "user1", "DeleteExpression", ARGS, 7L, withNotice);

        assertThat(message(asked)).contains("Branch 'feature' this connection used was merged into main.");
        JsonNode again = decision.resume(MAPPER.createObjectNode().put("requestState",
                asked.path("requestState").asText()), "user1", "DeleteExpression", ARGS, () -> 9L);
        assertThat(message(again)).isEqualTo(message(asked));
    }

    @Test
    void nothingRunsWithoutAnAcceptedApply() {
        String state = decision.afterCall(request(true), true, "user1", "DeleteExpression", ARGS, 7L, confirmResult())
                .path("requestState").asText();

        decision.resume(retry(state, "decline", null), "user1", "DeleteExpression", ARGS, () -> 9L);
        decision.resume(retry(state, "accept", "cancel"), "user1", "DeleteExpression", ARGS, () -> 9L);
        JsonNode again = decision.resume(MAPPER.createObjectNode().put("requestState", state), "user1",
                "DeleteExpression", ARGS, () -> 9L);

        assertThat(again.path("resultType").asText()).as("no answer: ask again").isEqualTo("input_required");
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyString());
    }

    @Test
    void aStateFromAnotherPersonCallOrTimeIsRefused() {
        String state = decision.afterCall(request(true), true, "user1", "DeleteExpression", ARGS, 7L, confirmResult())
                .path("requestState").asText();

        assertThat(decision.resume(retry(state, "accept", "apply"), "user2", "DeleteExpression", ARGS, () -> 9L)
                .path("isError").asBoolean()).isTrue();
        assertThat(decision.resume(retry(state, "accept", "apply"), "user1", "DeleteExpression",
                Map.of("name", "other"), () -> 9L).path("isError").asBoolean()).isTrue();
        assertThat(decision.resume(retry(state.substring(0, state.length() - 2) + "xx", "accept", "apply"), "user1",
                "DeleteExpression", ARGS, () -> 9L).path("isError").asBoolean()).isTrue();
        assertThat(at(NOW.plusSeconds(31 * 60)).resume(retry(state, "accept", "apply"), "user1", "DeleteExpression",
                ARGS, () -> 9L).path("isError").asBoolean()).isTrue();
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyString());
    }

    @Test
    void anAnsweredStateRunsOnceWhereverItIsSentAgain() {
        String state = decision.afterCall(request(true), true, "user1", "DeleteExpression", ARGS, 7L, confirmResult())
                .path("requestState").asText();
        String askedAgain = decision.resume(MAPPER.createObjectNode().put("requestState", state), "user1",
                "DeleteExpression", ARGS, () -> 9L).path("requestState").asText();

        assertThat(decision.resume(retry(state, "accept", "apply"), "user1", "DeleteExpression", ARGS, () -> 9L)
                .path("isError").asBoolean()).isFalse();
        for (McpPersonDecision instance : new McpPersonDecision[] {decision, at(NOW.plusSeconds(60))}) {
            for (String sent : new String[] {state, askedAgain}) {
                JsonNode replay = instance.resume(retry(sent, "accept", "apply"), "user1", "DeleteExpression", ARGS,
                        () -> 9L);
                assertThat(replay.path("isError").asBoolean()).isTrue();
                assertThat(replay.toString()).contains("already answered");
            }
        }
        verify(confirmCards).apply(9L, "DeleteExpression", ARGS, "user1");
    }

    @Test
    void aStateThatLostItsPrefixIsARetryThatFailsNotAFirstCall() {
        String state = decision.afterCall(request(true), true, "user1", "DeleteExpression", ARGS, 7L, confirmResult())
                .path("requestState").asText();
        ObjectNode tampered = retry(state.substring(3), "accept", "apply");

        assertThat(McpPersonDecision.isRetry(tampered)).as("asking again would rerun the tool").isTrue();
        assertThat(McpPersonDecision.isRetry(MAPPER.createObjectNode().put("requestState", 7))).isTrue();
        assertThat(McpPersonDecision.isRetry(MAPPER.createObjectNode())).isFalse();
        for (ObjectNode params : new ObjectNode[] {tampered, retry("", "accept", "apply")}) {
            JsonNode failed = decision.resume(params, "user1", "DeleteExpression", ARGS, () -> 9L);
            assertThat(failed.path("isError").asBoolean()).isTrue();
            assertThat(failed.has("resultType")).isFalse();
        }
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyString());
    }

    @Test
    void aClientThatCannotAskIsToldNothingWasWritten() {
        JsonNode noCapability = decision.afterCall(request(false), true, "user1", "DeleteExpression", ARGS, 7L,
                confirmResult());
        JsonNode sessionRevision = decision.afterCall(request(true), false, "user1", "DeleteExpression", ARGS, 7L,
                confirmResult());

        for (JsonNode result : new JsonNode[] {noCapability, sessionRevision}) {
            assertThat(result.has("resultType")).isFalse();
            assertThat(result.path("content").toString()).contains("Nothing was written");
        }
        JsonNode plain = MAPPER.createObjectNode().set("content", MAPPER.createArrayNode().add(
                MAPPER.createObjectNode().put("type", "text").put("text", "{\"success\":true,\"data\":{}}")));
        assertThat(decision.afterCall(request(true), true, "user1", "ListTables", Map.of(), 7L, plain))
                .isSameAs(plain);
        verify(confirmCards, never()).apply(eq(7L), anyString(), anyMap(), anyString());
    }

    @Test
    void theConfirmationShowsWhatThePressWritesAndNotTheAgentsMessage() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE).put("newName", "net_revenue")
                .put("lead", "Renames net_sales to net_revenue.");
        data.putArray("targets").add("net_sales");
        data.putObject("impact").putObject("deleted").putArray("expressions").add("margin_rate");

        String shown = message(decision.afterCall(request(true), true, "user1", "EditColumn", ARGS, 7L, result(data)));

        assertThat(shown).contains("Renames net_sales to net_revenue.").contains("Deleted with it").contains("margin_rate")
                .doesNotContain("Do not call again");
    }

    @Test
    void aPinThatRewordsAnOperatorSetLabelShowsThatRowApartFromTheLabelsItGoesAheadOf() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE).put("newLabel", "Balance");
        data.putArray("targets").add("bal_amt");
        data.putArray("changes").addObject().put("target", "bal_amt").put("from", "Bal.").put("to", "Balance");
        data.putObject("impact").putArray("columnLabels").addObject().put("id", 3).put("label", "2026 balance");

        String shown = message(decision.afterCall(request(true), true, "user1", "EditColumnLabel",
                Map.of("column", "bal_amt", "label", "Balance"), 7L, result(data)));

        assertThat(shown).containsSubsequence("Bal. → Balance",
                        "Labels the new one takes precedence over", "2026 balance")
                .doesNotContain("Column Labels that change");
    }

    @Test
    void aBulkLabelQuestionNamesTheRowsItLeavesAloneAndWhy() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        data.putArray("targets").add("cus_cnt");
        data.putArray("changes").addObject().put("target", "cus_cnt · Customers").put("from", "PENDING")
                .put("to", "ACTIVE");
        data.putArray("leftOut").add(MAPPER.createObjectNode().put("id", 12).put("target", "bal_amt · Balance")
                .put("status", "ACTIVE")).add(MAPPER.createObjectNode().put("id", 987));

        String shown = message(decision.afterCall(request(true), true, "user1", "EditColumnLabel",
                Map.of("ids", List.of(11, 12, 987), "action", "APPROVE"), 7L, result(data)));

        assertThat(shown).containsSubsequence("cus_cnt · Customers: PENDING → ACTIVE", "Left as they are",
                "#12 bal_amt · Balance: ACTIVE — a state this action does not take",
                "#987: not a Column Label of this Universe");
    }

    @Test
    void anAcceptedColumnLabelCardRunsOnTheRowsItShowedNotOnTheFirstCallsArguments() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        data.putArray("targets").add("bal_amt");
        data.putObject("impact").putArray("columnLabels").addObject().put("id", 3).put("label", "2026 balance");
        ObjectNode card = data.putObject("card").put("tool", "EditColumnLabel");
        card.putObject("arguments").put("column", "bal_amt").put("remove", true).putArray("shownIds").add(3);
        Map<String, Object> args = Map.of("column", "bal_amt", "remove", true);

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditColumnLabel", args, 7L, result(data));
        decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1", "EditColumnLabel",
                args, () -> 9L);

        verify(confirmCards).apply(eq(7L), eq("EditColumnLabel"),
                argThat(a -> List.of(3).equals(a.get("shownIds")) && "bal_amt".equals(a.get("column"))),
                eq("user1"));
    }

    @Test
    void anAcceptedBulkColumnLabelCardRunsOnTheRowsItShowedAndTheQuestionNamesTheOthers() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        data.putArray("targets").add("bal_amt");
        data.putArray("changes").addObject().put("target", "bal_amt · 2026 balance").put("from", "ACTIVE")
                .put("to", "DEACTIVE");
        ObjectNode card = data.putObject("card").put("tool", "EditColumnLabel");
        card.putObject("arguments").put("action", "DEACTIVATE").putArray("ids").add(3);
        // 41 is PENDING now: the card leaves it out, and it may turn ACTIVE before the person answers
        Map<String, Object> args = Map.of("ids", List.of(3, 41), "action", "DEACTIVATE");

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditColumnLabel", args, 7L, result(data));
        decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1", "EditColumnLabel",
                args, () -> 9L);

        assertThat(message(asked)).containsSubsequence("bal_amt · 2026 balance", "Ids left alone", "41");
        verify(confirmCards).apply(eq(7L), eq("EditColumnLabel"),
                argThat(a -> List.of(3).equals(a.get("ids")) && "DEACTIVATE".equals(a.get("action"))),
                eq("user1"));
    }

    @Test
    void anAcceptedSettingAreaCardRunsWithTheDefinitionRevisionItShowed() {
        // 2026-12-13: an MCP update of a Pipeline was always refused — the accepted call lost the card's values._card
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        data.putArray("targets").add("monthly_sales");
        ObjectNode values = data.putObject("card").put("tool", "EditPipelines").putObject("arguments")
                .put("area", "pipelines").put("op", "update").put("id", "1").putObject("values");
        values.put("schedule", "0 3 * * *");
        values.putObject("_card").put("definitionRevision", 4);
        Map<String, Object> args = Map.of("area", "pipelines", "op", "update", "id", "1",
                "values", Map.of("schedule", "0 3 * * *"));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditPipelines", args, 7L, result(data));
        decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1", "EditPipelines",
                args, () -> 9L);

        verify(confirmCards).apply(any(), eq("EditPipelines"), argThat(a -> a.get("values") instanceof Map<?, ?> v
                && "0 3 * * *".equals(v.get("schedule"))
                && Map.of("definitionRevision", 4).equals(v.get("_card"))), eq("user1"));
    }

    @Test
    void aMergeShowsItsEntriesConflictsAndAffectedTestsAndAppliesOnlyThoseEntries() {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "pull-request").put("act", "merge")
                .put("versionId", 5).put("title", "Revenue fix").put("branchName", "fix-revenue")
                .put("approvals", 1).put("requiredApprovals", 1);
        card.putArray("entries").add("EXPRESSION:net_sales");
        card.putArray("conflicts").add("EXPRESSION:net_sales");
        card.putArray("affectedTests").add("#12 monthly sales — references net_sales");
        when(versions.partialMergePullRequest(eq(5L), any())).thenReturn(ok(null));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditVersions", ARGS, 7L,
                cardResult(card));
        assertThat(message(asked)).contains("Merges only these entries").contains("Entries in conflict with main")
                .contains("#12 monthly sales").doesNotContain("Do not call again");

        decision.resume(retry(asked.path("requestState").asText(), "accept", "merge"), "user1", "EditVersions",
                ARGS, () -> 9L);

        ArgumentCaptor<PartialMergeRequest> partial = ArgumentCaptor.forClass(PartialMergeRequest.class);
        verify(versions).partialMergePullRequest(eq(5L), partial.capture());
        assertThat(partial.getValue().getSelectedEntries()).containsExactly("EXPRESSION:net_sales");
        verify(versions, never()).mergePullRequest(any());
    }

    @Test
    void aWholeMergeAndAReviewRunTheVersionScreensPathWithThePersonsComment() {
        ObjectNode merge = MAPPER.createObjectNode().put("kind", "pull-request").put("act", "merge")
                .put("versionId", 5).put("title", "t").put("branchName", "b");
        when(versions.mergePullRequest(5L)).thenReturn(ok(null));
        JsonNode askedMerge = decision.afterCall(request(true), true, "user1", "EditVersions", ARGS, 7L,
                cardResult(merge));
        assertThat(message(askedMerge)).contains("Merges every change the Pull Request carries.");
        decision.resume(retry(askedMerge.path("requestState").asText(), "accept", "merge"), "user1",
                "EditVersions", ARGS, () -> 9L);
        verify(versions).mergePullRequest(5L);

        ObjectNode review = MAPPER.createObjectNode().put("kind", "pull-request").put("act", "review")
                .put("versionId", 5).put("verdict", "CHANGES_REQUESTED").put("comment", "agent's words");
        when(versions.review(eq(5L), any())).thenReturn(ok(null));
        JsonNode askedReview = decision.afterCall(request(true), true, "user1", "EditVersions", ARGS, 7L,
                cardResult(review));
        assertThat(properties(askedReview).path(McpPersonDecision.TEXT).path("default").asText())
                .isEqualTo("agent's words");
        decision.resume(retry(askedReview.path("requestState").asText(), "accept", "review",
                Map.of(McpPersonDecision.TEXT, "my words")), "user1", "EditVersions", ARGS, () -> 9L);
        verify(versions).review(eq(5L), argThat((SlReviewRequest r) ->
                r.verdict() == SlReviewVerdict.CHANGES_REQUESTED && "my words".equals(r.comment())));
    }

    @Test
    void aChangeRequestWhoseCommentThePersonClearedIsNotSent() {
        ObjectNode review = MAPPER.createObjectNode().put("kind", "pull-request").put("act", "review")
                .put("versionId", 5).put("verdict", "CHANGES_REQUESTED").put("comment", "agent's words");
        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditVersions", ARGS, 7L,
                cardResult(review));

        JsonNode done = decision.resume(retry(asked.path("requestState").asText(), "accept", "review",
                Map.of(McpPersonDecision.TEXT, "  ")), "user1", "EditVersions", ARGS, () -> 9L);

        assertThat(done.path("isError").asBoolean()).isTrue();
        assertThat(done.path("content").toString()).contains("comment is required");
        verify(versions, never()).review(any(), any());
    }

    @Test
    void aBranchCardAsksWithItsEditableTextAndRunsTheVersionScreensPathForItsAct() {
        ObjectNode open = MAPPER.createObjectNode().put("kind", "branch").put("act", "open-pr").put("versionId", 5)
                .put("branchName", "fix-revenue").put("status", "ACTIVE").put("title", "agent's title");
        open.putArray("entries").add("expression:net_sales");
        when(versions.openPullRequest(eq(5L), any())).thenReturn(ok(null));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditVersions", ARGS, 7L,
                cardResult(open));
        assertThat(message(asked)).startsWith("Opens a Pull Request from Branch fix-revenue")
                .contains("expression:net_sales").doesNotContain("Do not call again");
        assertThat(properties(asked).path(McpPersonDecision.CHOICE).path("enum").toString())
                .isEqualTo("[\"open-pr\",\"cancel\"]");
        assertThat(properties(asked).path(McpPersonDecision.TEXT).path("default").asText()).isEqualTo("agent's title");
        decision.resume(retry(asked.path("requestState").asText(), "accept", "open-pr",
                Map.of(McpPersonDecision.TEXT, "my title")), "user1", "EditVersions", ARGS, () -> 9L);
        verify(versions).openPullRequest(eq(5L), argThat((OpenPullRequestRequest r) ->
                "my title".equals(r.getTitle()) && List.of("expression:net_sales").equals(r.getSelectedEntries())));

        ObjectNode merge = MAPPER.createObjectNode().put("kind", "branch").put("act", "merge").put("versionId", 5)
                .put("branchName", "fix-revenue").put("mode", "first-import");
        when(versions.mergeFirstImport(5L)).thenReturn(ok(null));
        JsonNode askedMerge = decision.afterCall(request(true), true, "user1", "EditVersions", ARGS, 7L,
                cardResult(merge));
        assertThat(message(askedMerge)).contains("First import into an empty main");
        decision.resume(retry(askedMerge.path("requestState").asText(), "accept", "merge"), "user1", "EditVersions",
                ARGS, () -> 9L);
        verify(versions).mergeFirstImport(5L);
        verify(versions, never()).mergeBranch(any());
        verify(versions, never()).partialMerge(any(), any());
    }

    @Test
    void aRenameKeepsTheBranchMessageAndACancelledBranchCardWritesNothing() {
        ObjectNode edit = MAPPER.createObjectNode().put("kind", "branch").put("act", "edit").put("versionId", 5)
                .put("branchName", "fix-revenue").put("newBranchName", "fix-net-sales")
                .put("message", "fix revenue").put("currentMessage", "fix revenue");
        when(versions.updateBranch(eq(5L), any())).thenReturn(ok(null));
        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditVersions", ARGS, 7L, cardResult(edit));
        assertThat(properties(asked).path(McpPersonDecision.TEXT).path("default").asText()).isEqualTo("fix-net-sales");

        decision.resume(retry(asked.path("requestState").asText(), "accept", "edit",
                Map.of(McpPersonDecision.TEXT, "net-sales")), "user1", "EditVersions", ARGS, () -> 9L);

        verify(versions).updateBranch(eq(5L), argThat((UpdateBranchRequest r) ->
                "net-sales".equals(r.getBranchName()) && "fix revenue".equals(r.getMessage())));

        ObjectNode close = MAPPER.createObjectNode().put("kind", "branch").put("act", "close").put("versionId", 6)
                .put("branchName", "old");
        JsonNode askedClose = decision.afterCall(request(true), true, "user1", "EditVersions", ARGS, 7L,
                cardResult(close));
        JsonNode done = decision.resume(retry(askedClose.path("requestState").asText(), "accept", "cancel"), "user1",
                "EditVersions", ARGS, () -> 9L);
        assertThat(done.path("content").toString()).contains("Nothing was written");
        verify(versions, never()).closeBranch(any());
    }

    // Issue 를 바꾸는 카드는 그 역할을 가진 사람에게만 선다 — 핸들러가 부르는 사람의 역할을 잰다.
    private String editCard(IssueService issueService) throws Exception {
        QuviUserDetails editor = new QuviUserDetails(User.builder().userId("user1").build(),
                QuviRole.expand(Set.of(QuviRole.SL_EDITOR)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(editor, null, editor.getAuthorities()));
        try {
            AgentState state = new AgentState();
            state.setUserId("user1");
            return new EditIssuesHandler(issueService, settings, 10).execute(state, "EditIssues",
                    Map.of("op", "edit", "id", 3));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void anIssueEditWritesNothingWhenSomeoneChangedTheFieldAfterTheProposal() {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "issue-edit").put("issueId", 3);
        card.putArray("changes").addObject().put("field", "title").put("current", "Old").put("suggested", "New");
        when(issues.get(3L)).thenReturn(ok(new IssueDto(3L, null, "Changed by someone", null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null)));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditIssues", ARGS, 7L, cardResult(card));
        assertThat(message(asked)).contains("Title: Old → New");
        JsonNode done = decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1",
                "EditIssues", ARGS, () -> 9L);

        assertThat(done.path("isError").asBoolean()).isTrue();
        assertThat(done.path("content").toString()).contains("changed after the proposal");
        verify(issues, never()).update(any(), any());
    }

    @Test
    void anAcceptedIssueEditWritesTheCardsNewValuesAndSkipsAFieldAlreadyThere() throws Exception {
        IssueService issueService = mock(IssueService.class);
        when(settings.universeIdOf("user1")).thenReturn(4L);
        when(issueService.editDraft(any(), eq(3L), any(), any(), any())).thenReturn(new IssueService.EditDraft(3L,
                "Monthly sales", List.of(new IssueService.EditChange("title", "Monthly sales", "Monthly revenue"),
                new IssueService.EditChange("kind", "GOLD_SQL", "SEMANTIC_LAYER"),
                new IssueService.EditChange("assigneeId", null, "user2"),
                new IssueService.EditChange("dueDate", null, "2026-12-01")), List.of()));
        String edited = editCard(issueService);
        JsonNode toolResult = MAPPER.createObjectNode().set("content", MAPPER.createArrayNode().add(
                MAPPER.createObjectNode().put("type", "text").put("text", edited)));
        LocalDateTime created = LocalDateTime.of(2026, 11, 20, 9, 0);
        // someone already set the due date to the card's value — that field is skipped, not a conflict
        when(issues.get(3L)).thenReturn(ok(new IssueDto(3L, 4L, "Monthly sales", "GOLD_SQL", "OPEN", null, null,
                null, LocalDate.of(2026, 12, 1), "user1", "user1", created, created, null, List.of(), null, null,
                null, null, null)));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditIssues", ARGS, 7L, toolResult);
        JsonNode done = decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1",
                "EditIssues", ARGS, () -> 9L);

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        ArgumentCaptor<IssueUpdateRequest> update = ArgumentCaptor.forClass(IssueUpdateRequest.class);
        verify(issues).update(eq(3L), update.capture());
        assertThat(update.getValue()).isEqualTo(new IssueUpdateRequest("Monthly revenue", "SEMANTIC_LAYER", "user2",
                null, null, null, true));
    }

    @Test
    void anAcceptedIssueEditRemovesTheCardsLinksAndClosesLastViaTheAgent() throws Exception {
        IssueService issueService = mock(IssueService.class);
        when(settings.universeIdOf("user1")).thenReturn(4L);
        when(issueService.editDraft(any(), eq(3L), any(), any(), any())).thenReturn(new IssueService.EditDraft(3L,
                "Monthly sales", List.of(new IssueService.EditChange("state", "OPEN", "CLOSED")), List.of(),
                "NOT_PLANNED", List.of(new IssueLinkDto(51L, "TRACE", "wf-1", null),
                        new IssueLinkDto(52L, "TRACE", "wf-2", null))));
        String edited = editCard(issueService);
        JsonNode toolResult = MAPPER.createObjectNode().set("content", MAPPER.createArrayNode().add(
                MAPPER.createObjectNode().put("type", "text").put("text", edited)));
        LocalDateTime created = LocalDateTime.of(2026, 11, 20, 9, 0);
        // link 52 was already removed by someone else — skipped, not a conflict
        when(issues.get(3L)).thenReturn(ok(new IssueDto(3L, 4L, "Monthly sales", "GOLD_SQL", "OPEN", null, null,
                null, null, "user1", "user1", created, created, null,
                List.of(new IssueLinkDto(51L, "TRACE", "wf-1", null)), null, null, null, null, null)));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditIssues", ARGS, 7L, toolResult);
        assertThat(message(asked)).contains("Links removed").contains("NOT_PLANNED");
        JsonNode done = decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1",
                "EditIssues", ARGS, () -> 9L);

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        InOrder order = inOrder(issues);
        order.verify(issues).unlink(eq(3L), eq(51L), eq(new IssueCardPressRequest(true)));
        order.verify(issues).close(eq(3L), eq(new IssueCloseRequest("NOT_PLANNED", null, true)));
        verify(issues, never()).unlink(eq(3L), eq(52L), any());
        verify(issues, never()).update(any(), any());
    }

    @Test
    void anAcceptedIssueEditSkipsARemovalItsOwnNewLinkAlreadyMadeAndStillCloses() {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "issue-edit").put("issueId", 3)
                .put("closeReason", "COMPLETED");
        card.putArray("changes").addObject().put("field", "state").put("current", "OPEN").put("suggested", "CLOSED");
        card.putArray("links").addObject().put("type", "PULL_REQUEST").put("refId", "12").put("label", "Sales");
        ArrayNode unlinks = card.putArray("unlinks");
        unlinks.addObject().put("id", 51).put("type", "PULL_REQUEST_REF").put("refId", "12");
        unlinks.addObject().put("id", 52).put("type", "TRACE").put("refId", "wf-1");
        // linking the Pull Request as closing takes its ref link 51 off
        List<IssueLinkDto> links = new ArrayList<>(List.of(new IssueLinkDto(51L, "PULL_REQUEST_REF", "12", "Sales"),
                new IssueLinkDto(52L, "TRACE", "wf-1", null)));
        when(issues.get(3L)).thenAnswer(call -> ok(new IssueDto(3L, 4L, "Monthly sales", "GOLD_SQL", "OPEN", null,
                null, null, null, "user1", "user1", null, null, null, List.copyOf(links), null, null, null, null,
                null)));
        when(issues.link(eq(3L), any())).thenAnswer(call -> {
            links.set(0, new IssueLinkDto(53L, "PULL_REQUEST", "12", "Sales"));
            return null;
        });
        when(issues.unlink(eq(3L), any(), any())).thenAnswer(call -> {
            Long linkId = call.getArgument(1);
            if (!links.removeIf(l -> l.id().equals(linkId))) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND, "no link " + linkId);
            }
            return null;
        });

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditIssues", ARGS, 7L, cardResult(card));
        JsonNode done = decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1",
                "EditIssues", ARGS, () -> 9L);

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        assertThat(links).extracting(IssueLinkDto::id).containsExactly(53L);
        verify(issues).close(eq(3L), eq(new IssueCloseRequest("COMPLETED", null, true)));
    }

    @Test
    void aQueuedSuggestionShowsItsValuesAndIsAppliedOrDismissedAsThatPerson() {
        Map<String, Object> args = Map.of("question", "monthly sales", "goldSql", "SELECT 1");
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("id", "s1")
                .put("message", "Nothing was added. Do not say the case was added.");
        when(settings.universeIdOf("user1")).thenReturn(4L);
        when(suggestions.apply(any(), anyString(), any(), any(), anyBoolean(), anyString()))
                .thenReturn(new SuggestionApplyService.Applied(suggestion("SuggestAddEvalCase"), Map.of(), false));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "SuggestAddEvalCase", args, 7L,
                result(data));
        assertThat(message(asked)).contains("monthly sales").contains("SELECT 1").doesNotContain("Do not say");

        decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1", "SuggestAddEvalCase",
                args, () -> 9L);
        verify(suggestions).apply(4L, "s1", 9L, null, false, "user1");
        String state = decision.afterCall(request(true), true, "user1", "SuggestAddEvalCase", args, 7L, result(data))
                .path("requestState").asText();
        decision.resume(retry(state, "accept", "dismiss", Map.of(McpPersonDecision.TEXT, "duplicate")), "user1",
                "SuggestAddEvalCase", args, () -> 9L);
        verify(suggestions).dismiss(4L, "s1", "duplicate", "user1");
    }

    @Test
    void suggestionsOneCallLeftTogetherAreDecidedByOneAnswer_andOneRefusedIsNamedWithoutUndoingTheOthers() {
        Map<String, Object> args = Map.of("evalCaseIds", List.of(2, 3), "reason", "duplicates");
        ObjectNode data = MAPPER.createObjectNode().put("applied", false);
        data.putArray("ids").add("s1").add("s2");
        when(settings.universeIdOf("user1")).thenReturn(4L);
        when(suggestions.apply(eq(4L), eq("s1"), any(), any(), anyBoolean(), anyString()))
                .thenReturn(new SuggestionApplyService.Applied(suggestion("SuggestDeleteEvalCase"), Map.of(), false));
        when(suggestions.apply(eq(4L), eq("s2"), any(), any(), anyBoolean(), anyString()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "case gone"));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "SuggestDeleteEvalCase", args, 7L,
                result(data));
        assertThat(message(asked)).contains("2 Suggestions");

        JsonNode done = decision.resume(retry(asked.path("requestState").asText(), "accept", "apply"), "user1",
                "SuggestDeleteEvalCase", args, () -> 9L);

        verify(suggestions).apply(4L, "s1", 9L, null, false, "user1");
        verify(suggestions).apply(4L, "s2", 9L, null, false, "user1");
        assertThat(done.path("isError").asBoolean()).isFalse();
        assertThat(done.toString()).contains("case gone");

        String state = decision.afterCall(request(true), true, "user1", "SuggestDeleteEvalCase", args, 7L,
                result(data)).path("requestState").asText();
        decision.resume(retry(state, "accept", "dismiss"), "user1", "SuggestDeleteEvalCase", args, () -> 9L);
        verify(suggestions).dismiss(4L, "s1", null, "user1");
        verify(suggestions).dismiss(4L, "s2", null, "user1");
    }

    @Test
    void aPersonWhoCannotJudgeIsNotAskedToApplyOrDismissASuggestion() {
        ObjectNode queued = MAPPER.createObjectNode().put("applied", false).put("id", "s1");
        ObjectNode card = MAPPER.createObjectNode().put("kind", "sl").put("suggestionId", "s2").put("reason", "unused");

        JsonNode suggested = decision.afterCall(request(true), true, "auditor1", "SuggestAddEvalCase",
                Map.of("question", "monthly sales"), 7L, result(queued));
        JsonNode reviewed = decision.afterCall(request(true), true, "auditor1", "ReviewSuggestion", ARGS, 7L,
                cardResult(card));

        for (JsonNode result : new JsonNode[] {suggested, reviewed}) {
            assertThat(result.has("resultType")).as(result.toString()).isFalse();
            assertThat(result.has("requestState")).isFalse();
            assertThat(result.path("content").toString()).contains("stays in the Suggestion queue")
                    .contains("Nothing was written");
        }
        assertThat(reviewed.path("content").toString()).doesNotContain("Do not call again");
        assertThat(suggested.path("isError").asBoolean()).as("the Suggestion was left").isFalse();
        assertThat(reviewed.path("isError").asBoolean()).as("nothing was decided").isTrue();
    }

    @Test
    void aQueuedSuggestionsQuestionSaysApplyingReachesEveryoneOnlyOnceMerged() {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "sl").put("suggestionId", "s2").put("reason", "unused");

        JsonNode asked = decision.afterCall(request(true), true, "user1", "ReviewSuggestion", ARGS, 7L, cardResult(card));

        assertThat(message(asked)).contains("Applying writes to a Branch").contains("merged into main");
    }

    @Test
    void anApplyWhoseEditToolListsWhatElseChangesWritesNothingAndAsksAgainWithThatList() {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "sl").put("suggestionId", "s2").put("reason", "unused");
        when(settings.universeIdOf("user1")).thenReturn(4L);
        ObjectNode preview = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true);
        preview.putArray("targets").add("net_sales");
        preview.putObject("impact").putObject("deleted").putArray("expressions").add("gross_margin");
        SuggestionApplyService.Applied listed = new SuggestionApplyService.Applied(suggestion("DeleteExpression"),
                MAPPER.convertValue(preview, Object.class), true);
        when(suggestions.apply(eq(4L), eq("s2"), any(), any(), eq(false), eq("user1"))).thenReturn(listed);
        when(suggestions.apply(eq(4L), eq("s2"), any(), any(), eq(true), eq("user1"))).thenReturn(
                new SuggestionApplyService.Applied(suggestion("DeleteExpression"), Map.of(), false));

        JsonNode again = listed(card);

        assertThat(again.path("resultType").asText()).isEqualTo("input_required");
        assertThat(message(again)).contains("gross_margin");
        assertThat(properties(again).path(McpPersonDecision.CHOICE).path("enum"))
                .extracting(JsonNode::asText).containsExactly("apply", "cancel");
        verify(suggestions, never()).apply(any(), anyString(), any(), any(), eq(true), anyString());

        decision.resume(retry(again.path("requestState").asText(), "accept", "cancel"), "user1", "ReviewSuggestion",
                ARGS, () -> 9L);
        verify(suggestions, never()).apply(any(), anyString(), any(), any(), eq(true), anyString());

        JsonNode moved = decision.resume(retry(listed(card).path("requestState").asText(), "accept", "apply"),
                "user1", "ReviewSuggestion", ARGS, () -> 10L);
        assertThat(moved.path("resultType").asText()).as("the list was measured on another Branch")
                .isEqualTo("input_required");
        verify(suggestions, never()).apply(any(), anyString(), any(), any(), eq(true), anyString());

        JsonNode done = decision.resume(retry(moved.path("requestState").asText(), "accept", "apply"), "user1",
                "ReviewSuggestion", ARGS, () -> 10L);
        assertThat(done.path("isError").asBoolean()).isFalse();
        verify(suggestions).apply(4L, "s2", 10L, null, true, "user1");
    }

    private JsonNode listed(ObjectNode card) {
        String first = decision.afterCall(request(true), true, "user1", "ReviewSuggestion", ARGS, 7L, cardResult(card))
                .path("requestState").asText();
        return decision.resume(retry(first, "accept", "apply"), "user1", "ReviewSuggestion", ARGS, () -> 9L);
    }

    @Test
    void theNoticeOfAPinMovedAsTheAnswerTookTheBranchOpensTheQuestionAskedAgain() {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "sl").put("suggestionId", "s2").put("reason", "unused");
        when(settings.universeIdOf("user1")).thenReturn(4L);
        ObjectNode preview = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true);
        preview.putObject("impact").putObject("deleted").putArray("expressions").add("gross_margin");
        when(suggestions.apply(eq(4L), eq("s2"), any(), any(), eq(false), eq("user1"))).thenReturn(
                new SuggestionApplyService.Applied(suggestion("DeleteExpression"),
                        MAPPER.convertValue(preview, Object.class), true));
        String gone = "Branch 'feature' that this connection was pinned to was merged into main.";
        McpPersonDecision.DecisionBranch moved = new McpPersonDecision.DecisionBranch() {
            @Override
            public Long get() {
                return 9L;
            }

            @Override
            public String notice() {
                return gone;
            }
        };

        String first = decision.afterCall(request(true), true, "user1", "ReviewSuggestion", ARGS, 7L, cardResult(card))
                .path("requestState").asText();
        JsonNode again = decision.resume(retry(first, "accept", "apply"), "user1", "ReviewSuggestion", ARGS, moved);

        assertThat(again.path("resultType").asText()).isEqualTo("input_required");
        assertThat(message(again)).contains("Branch 'feature' this connection used was merged into main.", "gross_margin");
        JsonNode unanswered = decision.resume(MAPPER.createObjectNode().put("requestState",
                again.path("requestState").asText()), "user1", "ReviewSuggestion", ARGS, () -> 9L);
        assertThat(message(unanswered)).isEqualTo(message(again));
    }

    private static Suggestion suggestion(String tool) {
        return new Suggestion(Suggestion.Source.MCP, 0, 4L, "wf-1", "user1", tool, Map.of(), "net_sales", "unused",
                null, List.of(), Suggestion.Status.PENDING, null, null, null, null, null);
    }

    @Test
    void aTurnsAnswerCardAsksEveryCandidateAndSendsThemAll() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        data.putArray("targets").add("wf-9");
        ObjectNode picks = data.putObject("picks").put("node", "SCHEMA_LINKING").put("turn", "wf-9");
        picks.putArray("choices").add("true").add("false");
        picks.putArray("rows").add(MAPPER.createObjectNode().put("id", 11).put("itemName", "T11").put("proposed", "true"))
                .add(MAPPER.createObjectNode().put("id", 12).put("itemName", "T12").put("current", "true"))
                .add(MAPPER.createObjectNode().put("id", 13).put("itemName", "T13"));
        Map<String, Object> args = Map.of("op", "pickAnswers", "node", "SCHEMA_LINKING", "turn", "wf-9",
                "items", List.of(Map.of("id", 11, "answer", "true")));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditTraining", args, 7L,
                result(data));
        JsonNode props = properties(asked);
        assertThat(props.path("pick_12").path("enum")).as("a candidate of a turn is not cleared alone")
                .extracting(JsonNode::asText).containsExactly("true", "false");
        assertThat(props.path("pick_11").path("default").asText()).isEqualTo("true");
        assertThat(props.path("pick_12").path("default").asText()).isEqualTo("true");
        assertThat(props.path("pick_13").path("default").asText()).isEqualTo("false");

        decision.resume(retry(asked.path("requestState").asText(), "accept", "apply", Map.of("pick_12", "false")),
                "user1", "EditTraining", args, () -> 9L);
        verify(confirmCards).apply(eq(9L), eq("EditTraining"), argThat(a -> List.of(
                Map.of("id", 11L, "answer", "true"), Map.of("id", 12L, "answer", "false"),
                Map.of("id", 13L, "answer", "false")).equals(a.get("items"))), eq("user1"));
    }

    @Test
    void anAnswerCardAsksEachRowAndWritesOnlyTheRowsThePersonPicked() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        data.putArray("targets").add("#11").add("#12");
        ObjectNode picks = data.putObject("picks").put("node", "SCOPE_CHECK");
        picks.putArray("choices").add("IN").add("OUT");
        picks.putArray("rows").add(MAPPER.createObjectNode().put("id", 11).put("itemName", "q11")
                        .put("current", "IN").put("proposed", "OUT"))
                .add(MAPPER.createObjectNode().put("id", 12).put("itemName", "q12"));
        Map<String, Object> args = Map.of("op", "pickAnswers", "node", "SCOPE_CHECK",
                "items", List.of(Map.of("id", 11, "answer", "OUT"),
                Map.of("id", 12)));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditTraining", args, 7L,
                result(data));
        JsonNode props = properties(asked);
        assertThat(props.path("pick_11").path("enum")).extracting(JsonNode::asText).containsExactly("IN", "OUT", "none");
        assertThat(props.path("pick_11").path("default").asText()).isEqualTo("OUT");
        assertThat(props.path("pick_12").path("enum")).extracting(JsonNode::asText).containsExactly("IN", "OUT");
        assertThat(props.path("pick_12").has("default")).isFalse();
        assertThat(message(asked)).contains("#12 q12").doesNotContain("Do not call again");

        String state = asked.path("requestState").asText();
        JsonNode none = decision.resume(retry(state, "accept", "apply"), "user1", "EditTraining", args,
                () -> 9L);
        assertThat(none.path("isError").asBoolean()).as("nothing picked: nothing written").isTrue();
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyString());

        decision.resume(retry(state, "accept", "apply", Map.of("pick_12", "IN")), "user1",
                "EditTraining", args, () -> 9L);
        verify(confirmCards).apply(eq(9L), eq("EditTraining"),
                argThat(a -> List.of(Map.of("id", 12L, "answer", "IN")).equals(a.get("items"))), eq("user1"));
    }

    @Test
    void aUniverseIsDissolvedOnlyUnderTheNameThePersonTypedNotTheAgents() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        data.putArray("targets").add("Sales");
        data.putArray("changes").addObject().put("field", "Universe").put("from", "Sales");
        Map<String, Object> args = Map.of("op", "dissolve", "universeId", 3, "name", "Sales");

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditUniverses", args, 7L, result(data));
        JsonNode name = properties(asked).path(McpPersonDecision.TEXT);
        assertThat(name.isObject()).as("the person is asked for the name").isTrue();
        assertThat(name.has("default")).as("the agent's name is not offered").isFalse();

        String state = asked.path("requestState").asText();
        JsonNode untyped = decision.resume(retry(state, "accept", "apply"), "user1", "EditUniverses", args, () -> 9L);
        assertThat(untyped.path("isError").asBoolean()).as("no name typed: nothing written").isTrue();
        verify(confirmCards, never()).apply(any(), anyString(), anyMap(), anyString());

        decision.resume(retry(state, "accept", "apply", Map.of(McpPersonDecision.TEXT, " Sales-2 ")), "user1",
                "EditUniverses", args, () -> 9L);
        verify(confirmCards).apply(eq(7L), eq("EditUniverses"), argThat(a -> "Sales-2".equals(a.get("name"))
                && "dissolve".equals(a.get("op"))), eq("user1"));
    }

    @Test
    void aClientThatCannotAskDoesNotReadTheCardsMessage() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        JsonNode confirm = decision.afterCall(request(false), true, "user1", "DeleteExpression", ARGS, 7L,
                result(data));
        assertThat(confirm.path("content").toString()).doesNotContain("Do not call again")
                .contains("Nothing was written");

        ObjectNode queued = MAPPER.createObjectNode().put("applied", false).put("id", "s1")
                .put("message", "The Suggestion waits in the operator's Suggestion queue.");
        JsonNode suggestion = decision.afterCall(request(false), true, "user1", "SuggestAddEvalCase", ARGS, 7L,
                result(queued));
        assertThat(suggestion.path("content").toString()).contains("waits in the operator's Suggestion queue")
                .contains("stays in the Suggestion queue").doesNotContain("Nothing was written");
    }

    @Test
    void anAnswerCardsDecisionInputsAreAskedOfThePersonButNotHandedToTheAgent() {
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("confirmRequired", true)
                .put("message", AGENT_MESSAGE);
        ObjectNode picks = data.putObject("picks").put("node", "SCOPE_CHECK");
        picks.putArray("choices").add("IN").add("OUT");
        ObjectNode row = picks.putArray("rows").addObject().put("id", 11).put("itemName", "q11");
        row.putObject("input").put("question", "monthly sales by branch");
        Map<String, Object> args = Map.of("op", "pickAnswers", "node", "SCOPE_CHECK",
                "items", List.of(Map.of("id", 11)));

        JsonNode asked = decision.afterCall(request(true), true, "user1", "EditTraining", args, 7L,
                result(data));
        assertThat(message(asked)).contains("monthly sales by branch");

        JsonNode cannotAsk = decision.afterCall(request(false), true, "user1", "EditTraining", args, 7L,
                result(data));
        assertThat(cannotAsk.path("content").toString()).doesNotContain("monthly sales by branch")
                .contains("q11").contains("Nothing was written");
    }
}
