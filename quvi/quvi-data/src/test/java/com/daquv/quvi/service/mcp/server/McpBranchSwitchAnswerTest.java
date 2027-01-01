package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — on the operator surface the Versions card's switchBranch moves the connection's Branch once the
 * person accepts it: the accepted answer moves the pin and the channel pointer together (to main it clears the
 * pointer), and a Branch closed since the question moves nothing.
 */
class McpBranchSwitchAnswerTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String USER = "user1";
    private static final Long UNIVERSE = 901L;
    private static final Long MAIN_ID = 100L;
    private static final Long BRANCH_ID = 7L;
    private static final Map<String, Object> ARGS = Map.of("op", "switchBranch", "versionId", BRANCH_ID);

    private final SlVersionService versions = mock(SlVersionService.class);
    private final BranchContextService branches = mock(BranchContextService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final McpPersonDecision decision = new McpPersonDecision(
            new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null), RequestStateUses.inMemory(),
            mock(ConfirmCardApplyService.class), mock(SuggestionApplyService.class), mock(SlVersionController.class),
            mock(IssueController.class), mock(SettingService.class), mock(AuditLogService.class),
            mock(AuditTargetNamer.class), Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC));
    private final McpServerToolService tools = new McpServerToolService(mock(QuviRuntimeConfigurationProvider.class),
            mock(ComponentFactory.class), branches, versions, mock(ToolPolicyService.class), audit,
            mock(SettingService.class), mock(McpToolRegistry.class), mock(DbSourceService.class));
    private final McpSession session = new McpSession("req-1", McpSurface.BOT, USER, UNIVERSE, System.currentTimeMillis());

    McpBranchSwitchAnswerTest() {
        session.pinBranch(MAIN_ID, LayerVersion.MAIN_BRANCH_NAME, true);
        when(versions.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(version(MAIN_ID,
                LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)));
    }

    @Test
    void anAcceptedAnswerMovesThePinAndTheChannelPointerToTheBranch() {
        when(versions.findVersionById(BRANCH_ID)).thenReturn(Optional.of(version(BRANCH_ID, "fix-revenue",
                LayerVersionStatus.ACTIVE)));
        JsonNode asked = ask(BRANCH_ID, "fix-revenue");
        assertThat(asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params").path("message").asText())
                .contains("Moves to Branch fix-revenue").contains("other MCP connections");

        JsonNode done = answer(asked);

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        assertThat(done.toString()).contains("Switched to Branch fix-revenue").contains("\\\"versionId\\\":7");
        assertThat(session.getPinnedVersionId()).isEqualTo(BRANCH_ID);
        assertThat(session.isPinnedMain()).isFalse();
        verify(branches).rememberMcpBranch(USER, UNIVERSE, BRANCH_ID);
        verify(audit).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_SWITCH), eq("Branch fix-revenue"), eq(true),
                eq(null), anyString());
    }

    @Test
    void anAcceptedAnswerToMainReadsMainAndClearsThePointer() {
        session.pinBranch(BRANCH_ID, "fix-revenue", false);
        when(versions.findVersionById(MAIN_ID)).thenReturn(Optional.of(version(MAIN_ID, LayerVersion.MAIN_BRANCH_NAME,
                LayerVersionStatus.ACTIVE)));

        JsonNode done = answer(ask(MAIN_ID, LayerVersion.MAIN_BRANCH_NAME));

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        assertThat(session.isPinnedMain()).isTrue();
        assertThat(session.getPinnedVersionId()).isEqualTo(MAIN_ID);
        verify(branches).forgetMcpBranch(USER, UNIVERSE);
        verify(branches, never()).rememberMcpBranch(anyString(), anyLong(), anyLong());
    }

    @Test
    void aBranchClosedSinceTheQuestionMovesNothing() {
        when(versions.findVersionById(BRANCH_ID)).thenReturn(Optional.of(version(BRANCH_ID, "fix-revenue",
                LayerVersionStatus.CLOSED)));

        JsonNode done = answer(ask(BRANCH_ID, "fix-revenue"));

        assertThat(done.path("isError").asBoolean()).isTrue();
        assertThat(done.toString()).contains("no longer open");
        assertThat(session.isPinnedMain()).isTrue();
        verify(branches, never()).rememberMcpBranch(anyString(), anyLong(), anyLong());
        verify(audit).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_SWITCH), eq("Branch fix-revenue"), eq(false),
                anyString(), anyString());
    }

    // 핸들러가 세우는 카드 — kind·act·versionId·branchName·status.
    private JsonNode ask(Long versionId, String branchName) {
        ObjectNode card = MAPPER.createObjectNode().put("kind", "branch").put("act", "switch")
                .put("versionId", versionId).put("branchName", branchName).put("status", "ACTIVE");
        ObjectNode data = MAPPER.createObjectNode().put("applied", false).put("message", "Wait for the operator.");
        data.set("suggestion", card);
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw.toString());
        ObjectNode request = MAPPER.createObjectNode();
        ObjectNode meta = request.putObject("params").putObject("_meta");
        meta.put(McpServer.META_PROTOCOL_VERSION, "2026-07-28");
        meta.putObject(McpServer.META_CLIENT_CAPABILITIES).putObject("elicitation").putObject("form");
        return decision.afterCall(request, true, USER, "EditVersions", ARGS, MAIN_ID, result);
    }

    private JsonNode answer(JsonNode asked) {
        ObjectNode params = MAPPER.createObjectNode().put("requestState", asked.path("requestState").asText());
        params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY).put("action", "accept")
                .putObject("content").put(McpPersonDecision.CHOICE, "switch");
        return tools.decide(session, branch -> decision.resume(params, USER, "EditVersions", ARGS, branch));
    }

    private static LayerVersion version(Long id, String branchName, LayerVersionStatus status) {
        return LayerVersionFixtures.withId(id, LayerVersion.builder().branchName(branchName).status(status)
                .universeId(UNIVERSE).build());
    }
}
