package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.service.ChatVocService;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.PersonUiLanguage;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a VOC is left from an MCP client only after the person confirms it in a form: the call itself
 * writes nothing and shows the person the text the agent wrote, editable, as a one-line title and its details (a
 * form field is drawn on one line), and only the question the answer was about, with no reason list; a client that cannot
 * show a form is told nothing was written; a form the person does not accept writes nothing; a confirmed form registers
 * the VOC as the token's person on the answer's own session through the screen's register path, once, with the title and
 * details the person confirmed joined back into one text; an empty or over-long text is refused before anything is stored and leaves the question answerable; an answer that is not the caller's own finished AskData answer is never offered;
 * a call Tool Policy blocks, on the first call or when the approval answer comes back, does not run and leaves a refused
 * Audit Log line under the call's actor with the policy's reason.
 *
 * Rule: MSF-C8, VOC-C12, AR-I13
 */
class McpRegisterVocDecisionTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String WORKFLOW = "wf-1";
    private static final Map<String, Object> ARGS = Map.of("workflowId", WORKFLOW);

    private final McpVocToolService vocs = mock(McpVocToolService.class);
    private final McpPersonDecision decision = new McpPersonDecision(
            new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
            RequestStateUses.inMemory(), mock(ConfirmCardApplyService.class), mock(SuggestionApplyService.class),
            mock(SlVersionController.class), mock(IssueController.class), mock(SettingService.class),
            mock(AuditLogService.class), mock(AuditTargetNamer.class),
            Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));

    McpRegisterVocDecisionTest() {
        decision.setVocs(vocs);
    }

    private static JsonNode vocAsked() {
        ObjectNode data = MAPPER.createObjectNode().put("vocRequired", true).put("workflowId", WORKFLOW)
                .put("summary", "Question: total sales?").put("message", "for the agent")
                .put("draft", "Sales look too high\nReturns seem missing.\nThe user expected net sales.");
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

    private static ObjectNode answer(String state, String text) {
        ObjectNode params = MAPPER.createObjectNode().put("requestState", state);
        ObjectNode content = params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY)
                .put("action", "accept").putObject("content");
        if (text != null) {
            content.put(McpPersonDecision.TEXT, text);
        }
        return params;
    }

    private String asked() {
        return decision.afterCall(request(true), true, "user1", "RegisterVoc", ARGS, null, vocAsked())
                .path("requestState").asText();
    }

    private static ChatVocDto registered() {
        return new ChatVocDto(7L, "user1", 1L, "U", "u", WORKFLOW, "s1", "c", null, null, null, null, false, false,
                null, 55L, false);
    }

    @Test
    void theCallShowsTheAgentsTextEditableWithNoReasonList() {
        JsonNode result = decision.afterCall(request(true), true, "user1", "RegisterVoc", ARGS, null, vocAsked());

        assertThat(result.path("resultType").asText()).isEqualTo("input_required");
        JsonNode params = result.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params");
        JsonNode properties = params.path("requestedSchema").path("properties");
        assertThat(properties.has(McpPersonDecision.CHOICE)).isFalse();
        assertThat(params.path("requestedSchema").has("required")).isFalse();
        assertThat(properties.path(McpPersonDecision.TEXT).path("default").asText()).isEqualTo("Sales look too high");
        assertThat(properties.path(McpPersonDecision.DETAIL).path("default").asText())
                .isEqualTo("Returns seem missing. The user expected net sales.");
        assertThat(params.path("message").asText()).contains("Question: total sales?").doesNotContain("for the agent")
                .doesNotContain("\n\n[");
        verify(vocs, never()).register(anyString(), anyBoolean(), anyString(), any());
    }

    @Test
    void aClientThatCannotShowAFormIsToldNothingWasWritten() {
        JsonNode result = decision.afterCall(request(false), true, "user1", "RegisterVoc", ARGS, null, vocAsked());

        assertThat(result.path("resultType").isMissingNode()).isTrue();
        assertThat(result.toString()).contains("Nothing was written");
    }

    @Test
    void aFormThePersonDeclinesWritesNothing() {
        String state = asked();
        ObjectNode params = MAPPER.createObjectNode().put("requestState", state);
        params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY).put("action", "decline");

        JsonNode done = decision.resume(params, "user1", "RegisterVoc", ARGS, () -> null);

        assertThat(done.toString()).contains("Nothing was written");
        verify(vocs, never()).register(anyString(), anyBoolean(), anyString(), any());
    }

    @Test
    void aConfirmedFormRegistersTheTextThePersonConfirmedOnce() {
        when(vocs.register(eq("user1"), anyBoolean(), eq(WORKFLOW), eq("edited by the person")))
                .thenReturn(registered());
        String state = asked();

        JsonNode first = decision.resume(answer(state, "edited by the person"), "user1", "RegisterVoc", ARGS,
                () -> null);
        JsonNode again = decision.resume(answer(state, "edited by the person"), "user1", "RegisterVoc", ARGS,
                () -> null);

        assertThat(first.path("isError").asBoolean()).isFalse();
        assertThat(first.toString()).contains("Registered").contains("55");
        assertThat(again.path("isError").asBoolean()).isTrue();
        verify(vocs).register(eq("user1"), anyBoolean(), eq(WORKFLOW), eq("edited by the person"));
    }

    @Test
    void theConfirmedTitleAndDetailsAreJoinedIntoOneText() {
        when(vocs.register(anyString(), anyBoolean(), anyString(), any())).thenReturn(registered());
        ObjectNode params = answer(asked(), "Sales too high");
        ((ObjectNode) params.path("inputResponses").path(McpPersonDecision.INPUT_KEY).path("content"))
                .put(McpPersonDecision.DETAIL, " Returns are missing ");

        decision.resume(params, "user1", "RegisterVoc", ARGS, () -> null);

        verify(vocs).register(eq("user1"), anyBoolean(), eq(WORKFLOW), eq("Sales too high\n\nReturns are missing"));
    }

    @Test
    void aRefusalBeforeAnythingIsStoredLeavesTheQuestionAnswerable() {
        when(vocs.register(anyString(), anyBoolean(), anyString(), any()))
                .thenThrow(new BusinessException(com.daquv.quvi.exception.ExceptionMessage.INVALID_INPUT, "empty"))
                .thenReturn(registered());
        String state = asked();

        JsonNode refused = decision.resume(answer(state, ""), "user1", "RegisterVoc", ARGS, () -> null);
        JsonNode retried = decision.resume(answer(state, "now filled"), "user1", "RegisterVoc", ARGS, () -> null);

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(retried.path("isError").asBoolean()).isFalse();
    }

    @Test
    void aRequestStateIssuedForAnotherAnswerRegistersNothing() {
        String state = asked();

        JsonNode done = decision.resume(answer(state, "x"), "user1", "RegisterVoc",
                Map.of("workflowId", "wf-other"), () -> null);

        assertThat(done.path("isError").asBoolean()).isTrue();
        verify(vocs, never()).register(anyString(), anyBoolean(), anyString(), any());
    }

    @Test
    void theOfferTheDeclineAndTheRegistrationLeaveOneAuditLineEach() {
        McpVocToolService audited = mock(McpVocToolService.class);
        decision.setVocs(audited);
        when(audited.register(anyString(), anyBoolean(), anyString(), any())).thenReturn(registered());
        String declined = asked();
        ObjectNode params = MAPPER.createObjectNode().put("requestState", declined);
        params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY).put("action", "decline");
        decision.resume(params, "user1", "RegisterVoc", ARGS, () -> null);
        decision.resume(answer(asked(), "text"), "user1", "RegisterVoc", ARGS, () -> null);

        verify(audited).audit("user1", WORKFLOW, "declined", "decline");
        verify(audited).audit("user1", WORKFLOW, "registered", null);
    }

    // ── the tool service ─────────────────────────────────────────────────────

    private final AskDataStore plane = mock(AskDataStore.class);
    private final ChatVocService chatVocs = mock(ChatVocService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ChatVocService> provider = mock(ObjectProvider.class);
    private final WorkflowTraceReader trace = mock(WorkflowTraceReader.class);
    private final SettingService settings = mock(SettingService.class);

    private McpVocToolService service() {
        return service(ToolCallGate.ALLOW_ALL);
    }

    private McpVocToolService service(ToolCallGate gate) {
        when(provider.getIfAvailable()).thenReturn(chatVocs);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(gate);
        PersonUiLanguage language = mock(PersonUiLanguage.class);
        when(language.of(anyString())).thenReturn(UiLanguage.EN);
        when(settings.universeIdOf("user1")).thenReturn(3L);
        return new McpVocToolService(plane, provider, trace, settings, language, policy);
    }

    @Test
    void anAnswerThatIsNotTheCallersOwnFinishedAnswerIsNeverOffered() {
        when(plane.finishedAnswerOf("user1", false, WORKFLOW)).thenReturn(null);

        JsonNode result = service().callTool("user1", false, Map.of("workflowId", WORKFLOW, "content", "text"),
                "user1");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.toString()).contains("Nothing was written");
    }

    @Test
    void anOfferedCallLeavesAnOfferedAuditLineAndARefusedOneLeavesNone() {
        AuditLogService auditLog = mock(AuditLogService.class);
        ObjectNode wire = MAPPER.createObjectNode().put("text", "10");
        when(plane.finishedAnswerOf("user1", false, WORKFLOW)).thenReturn(wire);
        McpVocToolService service = service();
        service.setAuditLog(auditLog);

        service.callTool("user1", false, Map.of("workflowId", WORKFLOW, "content", "text"), "user1");
        service.callTool("user1", false, ARGS, "user1");

        verify(auditLog, times(1)).recordAs(eq("user1"), eq("tool.RegisterVoc"),
                eq("answer " + WORKFLOW), eq(true), any(), eq("stage=offered"));
    }

    @Test
    void aToolPolicyRefusalOnTheCallAndOnTheApprovalAnswerLeavesARefusedAuditLineEach() {
        AuditLogService auditLog = mock(AuditLogService.class);
        McpVocToolService service = service((actor, tool) -> ToolCallGate.Decision.deny("blocked", "policy reason"));
        service.setAuditLog(auditLog);
        Map<String, Object> args = Map.of("workflowId", WORKFLOW, "content", "text");

        JsonNode first = service.callTool("user1", false, args, "user1");
        JsonNode recheck = service.refusalByToolPolicy("user2", args);

        assertThat(first.path("isError").asBoolean()).isTrue();
        assertThat(recheck.path("isError").asBoolean()).isTrue();
        verify(auditLog).recordAs("user1", "tool.RegisterVoc", "answer " + WORKFLOW, false, "policy reason", null);
        verify(auditLog).recordAs("user2", "tool.RegisterVoc", "answer " + WORKFLOW, false, "policy reason", null);
        verify(plane, never()).finishedAnswerOf(anyString(), anyBoolean(), anyString());
    }

    @Test
    void theCallWithNoTextIsRefusedAndWritesNothing() {
        ObjectNode wire = MAPPER.createObjectNode().put("text", "10");
        when(plane.finishedAnswerOf("user1", false, WORKFLOW)).thenReturn(wire);

        JsonNode result = service().callTool("user1", false, ARGS, "user1");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.toString()).contains("content", "Nothing was written");
    }

    @Test
    void theRegistrationIsTheTokensPersonOnTheAnswersSessionThroughTheScreensPath() {
        ObjectNode wire = MAPPER.createObjectNode().put("text", "10").put("sessionId", "s1");
        wire.putArray("sqls").addObject().put("sql", "SELECT 1");
        when(plane.finishedAnswerOf("user1", false, WORKFLOW)).thenReturn(wire);
        when(trace.workflowText(eq(WORKFLOW), anyString())).thenReturn("total sales?");
        when(chatVocs.create(any())).thenReturn(registered());

        service().register("user1", false, WORKFLOW, " Sales too high\nReturns missing ");

        org.mockito.ArgumentCaptor<ChatVocCreateRequest> sent = org.mockito.ArgumentCaptor
                .forClass(ChatVocCreateRequest.class);
        verify(chatVocs).create(sent.capture());
        assertThat(sent.getValue().userId()).isEqualTo("user1");
        assertThat(sent.getValue().universeId()).isEqualTo(3L);
        assertThat(sent.getValue().sessionId()).isEqualTo("s1");
        assertThat(sent.getValue().content()).isEqualTo("Sales too high\nReturns missing");
        assertThat(sent.getValue().utteranceContents()).contains("[Question] total sales?", "[Answer] 10",
                "SELECT 1");
    }

    @Test
    void anEmptyOrOverLongTextIsRefusedBeforeAnythingIsStored() {
        McpVocToolService service = service();

        assertThatThrownBy(() -> service.register("user1", false, WORKFLOW, "  "))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.register("user1", false, WORKFLOW, "x".repeat(McpVocCatalog.CONTENT_MAX + 1)))
                .isInstanceOf(BusinessException.class);
        verify(chatVocs, never()).create(any());
    }
}
