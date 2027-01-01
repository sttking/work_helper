package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — a screen tool that writes never writes on the call that names it: the call asks the person through
 * a form elicitation with the tool's own question and the choices approve and decline, and only an approving answer
 * from that same person, for that same call, runs it — once, however often the answer is sent again. A decline, a
 * cancelled form or another person's answer writes nothing, and every step leaves one Audit Log line under the person.
 * A client that cannot show a form is refused without asking, so the Audit Log never records a question nobody saw. A tool
 * the person's Tool Policy closed after the question is refused on the answer. Write tools are writes and read tools
 * reads to MCP Gateway.
 *
 * Rule: MSF-SC6, MSF-C8
 */
class McpScreenToolWriteDecisionTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String TOOL = McpSavedSqlTools.DELETE;
    private static final Map<String, Object> ARGS = Map.of("id", 42);

    private record AuditLine(String actor, String action, boolean allowed, String reason, String summary) {
    }

    private final List<AuditLine> audit = new ArrayList<>();
    private final List<String> written = new ArrayList<>();
    private RuntimeException failure;
    private ToolCallGate gate = ToolCallGate.ALLOW_ALL;
    private McpScreenToolService screenTools;
    private McpPersonDecision decision;

    @BeforeEach
    void setUp() {
        AuditLogService auditLog = mock(AuditLogService.class);
        doAnswer(i -> audit.add(new AuditLine(i.getArgument(0), i.getArgument(1), i.getArgument(3), i.getArgument(4),
                i.getArgument(5)))).when(auditLog).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn((user, tool) -> gate.check(user, tool));
        screenTools = new McpScreenToolService(List.of(writingTool()), policy, auditLog);
        decision = new McpPersonDecision(new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                RequestStateUses.inMemory(), mock(ConfirmCardApplyService.class), mock(SuggestionApplyService.class),
                mock(SlVersionController.class), mock(IssueController.class), mock(SettingService.class),
                mock(AuditLogService.class), mock(AuditTargetNamer.class),
                Clock.fixed(Instant.parse("2026-12-16T00:00:00Z"), ZoneOffset.UTC));
        decision.setScreenTools(screenTools);
    }

    // 지우는 도구 하나 — 돌면 무엇을 누구로 지웠는지 적는다. 42 밖의 id 는 서비스가 없는 것으로 거절하는 자리다.
    private McpScreenTool writingTool() {
        return new McpScreenTool() {
            @Override
            public String name() {
                return TOOL;
            }

            @Override
            public String description() {
                return "test";
            }

            @Override
            public ObjectNode inputSchema() {
                ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
                schema.putObject("properties").putObject("id").put("type", "integer");
                return schema;
            }

            @Override
            public boolean writes() {
                return true;
            }

            @Override
            public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
                if (!Integer.valueOf(42).equals(arguments.get("id"))) {
                    throw new BusinessException(ExceptionMessage.NOT_FOUND);
                }
                return McpCard.of(w, w.of("'Monthly sales' 항목을 삭제합니다.", "Deletes 'Monthly sales'."));
            }

            @Override
            public JsonNode call(String userId, Map<String, Object> arguments) {
                if (failure != null) {
                    throw failure;
                }
                written.add(userId + ":" + arguments.get("id"));
                return MAPPER.createObjectNode().put("deleted", true);
            }
        };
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

    /** The first call as the data surface makes it: the tool, then the decision on its result. */
    private JsonNode firstCall(McpPersonReach reach, String userId, Map<String, Object> args) {
        JsonNode result;
        try (McpPersonReach.Scope ignored = McpPersonReach.open(reach)) {
            result = screenTools.callTool(userId, TOOL, args, userId);
        }
        return decision.afterCall(request(reach == McpPersonReach.FORM), true, userId, TOOL, args, null, result);
    }

    private static ObjectNode answer(String state, String action, String choice, String reason) {
        ObjectNode params = MAPPER.createObjectNode().put("requestState", state);
        ObjectNode response = params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY)
                .put("action", action);
        ObjectNode content = response.putObject("content");
        if (choice != null) {
            content.put(McpPersonDecision.CHOICE, choice);
        }
        if (reason != null) {
            content.put(McpPersonDecision.TEXT, reason);
        }
        return params;
    }

    private JsonNode answered(ObjectNode params, String userId, Map<String, Object> args) {
        return decision.resume(params, userId, TOOL, args, () -> null);
    }

    private List<String> stages() {
        return audit.stream().map(l -> l.actor() + " " + l.action() + " " + l.allowed() + " "
                + (l.summary() == null ? "" : l.summary().split(" ")[0])).toList();
    }

    @Test
    void theCallAsksWithTheToolsQuestionAndWritesNothing() {
        JsonNode asked = firstCall(McpPersonReach.FORM, "user1", ARGS);

        assertThat(asked.path("resultType").asText()).isEqualTo("input_required");
        JsonNode params = asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params");
        assertThat(params.path("mode").asText()).isEqualTo("form");
        assertThat(params.path("message").asText()).startsWith("Deletes 'Monthly sales'.");
        assertThat(params.path("_meta").path("com.daquv.quring/card").path("lead").asText())
                .isEqualTo("Deletes 'Monthly sales'.");
        assertThat(params.path("requestedSchema").path("properties").path(McpPersonDecision.CHOICE).path("enum"))
                .extracting(JsonNode::asText).containsExactly("approve", "decline");
        assertThat(params.path("requestedSchema").path("properties").has(McpPersonDecision.TEXT)).isTrue();
        assertThat(written).isEmpty();
        assertThat(stages()).containsExactly("user1 tool." + TOOL + " true stage=asked");
    }

    @Test
    void theCardSpeaksTheLanguageOfTheScreenItIsAskedOn() {
        JsonNode asked;
        try (CardWords.Scope ignored = CardWords.speak(() -> UiLanguage.KO)) {
            asked = firstCall(McpPersonReach.FORM, "user1", ARGS);
        }

        assertThat(asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params").path("message").asText())
                .startsWith("'Monthly sales' 항목을 삭제합니다.");
    }

    @Test
    void anApprovalRunsItOnceAsThePersonWhoAnswered() {
        String state = firstCall(McpPersonReach.FORM, "user1", ARGS).path("requestState").asText();

        JsonNode done = answered(answer(state, "accept", "approve", null), "user1", ARGS);
        JsonNode again = answered(answer(state, "accept", "approve", null), "user1", ARGS);

        assertThat(done.path("isError").asBoolean()).isFalse();
        assertThat(done.toString()).contains("deleted");
        assertThat(again.path("isError").asBoolean()).isTrue();
        assertThat(written).containsExactly("user1:42");
        assertThat(stages()).containsExactly("user1 tool." + TOOL + " true stage=asked",
                "user1 tool." + TOOL + " true stage=approved");
    }

    @Test
    void anApprovedRunThatFailsUnexpectedlyIsABlockedLineUnderThePerson() {
        // 업무 예외가 아닌 실패는 resume 밖으로, 5xx 업무 예외는 resume 안에서 끝난다 — 두 길 모두 줄은 하나다.
        for (RuntimeException unexpected : List.of(new IllegalStateException("jdbc:internal-host refused"),
                new BusinessException(ExceptionMessage.INTERNAL_ERROR, "jdbc:internal-host refused"))) {
            audit.clear();
            failure = unexpected;
            String state = firstCall(McpPersonReach.FORM, "user1", ARGS).path("requestState").asText();

            JsonNode failed = McpToolCalls.contained(MAPPER, TOOL, "user1",
                    () -> answered(answer(state, "accept", "approve", null), "user1", ARGS));

            assertThat(failed.path("isError").asBoolean()).isTrue();
            assertThat(stages()).containsExactly("user1 tool." + TOOL + " true stage=asked",
                    "user1 tool." + TOOL + " false stage=approved");
            assertThat(audit.get(1).reason()).isNotBlank().doesNotContain("internal-host");
        }
    }

    @Test
    void aRefusalOfTheApprovedRunIsOneRefusedLineAndLeavesTheQuestionAnswerable() {
        String state = firstCall(McpPersonReach.FORM, "user1", ARGS).path("requestState").asText();
        failure = new BusinessException(ExceptionMessage.NOT_FOUND);

        JsonNode refused = answered(answer(state, "accept", "approve", null), "user1", ARGS);
        failure = null;
        JsonNode done = answered(answer(state, "accept", "approve", null), "user1", ARGS);

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(done.path("isError").asBoolean()).isFalse();
        assertThat(written).containsExactly("user1:42");
        assertThat(stages()).containsExactly("user1 tool." + TOOL + " true stage=asked",
                "user1 tool." + TOOL + " false id=42", "user1 tool." + TOOL + " true stage=approved");
    }

    @Test
    void aDeclineOrACancelledFormWritesNothingAndIsRecorded() {
        String state = firstCall(McpPersonReach.FORM, "user1", ARGS).path("requestState").asText();

        JsonNode cancelled = answered(answer(state, "cancel", null, null), "user1", ARGS);
        JsonNode declined = answered(answer(state, "accept", "decline", "wrong one"), "user1", ARGS);
        JsonNode approvedAfter = answered(answer(state, "accept", "approve", null), "user1", ARGS);

        assertThat(cancelled.toString()).contains("Nothing was written");
        assertThat(declined.toString()).contains("Nothing was written");
        assertThat(approvedAfter.path("isError").asBoolean()).as("a decline uses the question up").isTrue();
        assertThat(written).isEmpty();
        assertThat(audit).filteredOn(l -> l.summary() != null && l.summary().startsWith("stage=declined"))
                .extracting(AuditLine::summary)
                .containsExactly("stage=declined (cancel) id=42", "stage=declined (decline: wrong one) id=42");
    }

    @Test
    void anotherPersonOrAnotherCallCannotAnswerIt() {
        String state = firstCall(McpPersonReach.FORM, "user1", ARGS).path("requestState").asText();

        JsonNode otherPerson = answered(answer(state, "accept", "approve", null), "user2", ARGS);
        JsonNode otherCall = answered(answer(state, "accept", "approve", null), "user1", Map.of("id", 43));

        assertThat(otherPerson.path("isError").asBoolean()).isTrue();
        assertThat(otherCall.path("isError").asBoolean()).isTrue();
        assertThat(written).isEmpty();
    }

    @Test
    void aClientThatCannotAskIsRefusedWithoutAQuestionOnRecord() {
        for (McpPersonReach reach : List.of(McpPersonReach.NONE, McpPersonReach.CHAT_CARD)) {
            JsonNode result = firstCall(reach, "user1", ARGS);

            assertThat(result.path("resultType").isMissingNode()).isTrue();
            assertThat(result.path("isError").asBoolean()).isTrue();
            assertThat(result.toString()).contains("Nothing was written");
        }
        assertThat(written).isEmpty();
        assertThat(audit).allSatisfy(l -> assertThat(l.allowed()).isFalse())
                .noneMatch(l -> l.summary() != null && l.summary().startsWith("stage=asked"));
    }

    @Test
    void whatTheToolWouldRefuseIsRefusedBeforeAsking() {
        JsonNode result = firstCall(McpPersonReach.FORM, "user1", Map.of("id", 7));

        assertThat(result.path("resultType").isMissingNode()).isTrue();
        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(audit).singleElement().satisfies(l -> assertThat(l.allowed()).isFalse());
    }

    @Test
    void aToolClosedByToolPolicyAfterTheQuestionIsRefusedOnTheAnswer() {
        firstCall(McpPersonReach.FORM, "user1", ARGS);
        gate = (user, tool) -> ToolCallGate.Decision.deny("This tool is hidden.", "hidden by Tool Policy");

        JsonNode refused = screenTools.refusalByToolPolicy("user1", TOOL, ARGS);

        assertThat(refused).isNotNull();
        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(audit.get(audit.size() - 1).allowed()).isFalse();
        assertThat(written).isEmpty();
    }

    @Test
    void writingScreenToolsAreWritesAndReadingOnesReads() {
        assertThat(McpScreenToolCatalog.writes()).allSatisfy(name -> assertThat(McpDataPlaneService.isRead(name))
                .as(name).isFalse());
        assertThat(McpScreenToolCatalog.reads()).allSatisfy(name -> assertThat(McpDataPlaneService.isRead(name))
                .as(name).isTrue());
    }
}
