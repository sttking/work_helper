package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.chat.service.ChatTextStoreService;
import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.chat.service.ChatVocService;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — what the person does to their own VOC is the agent's to do, not the screen's: replying and
 * withdrawing are offered to the model and write only after the person approves the question, which names the VOC
 * and the reply; what the reporter's own request would refuse (another person's VOC, an answered one, an empty reply) is refused before
 * anyone is asked. Marking the answer read asks nobody and lowers only that VOC's new-answer mark. These tools and the
 * release decisions are left out of quvi-data's own chat Orchestrator, whose chat has web_quvi's screen for them, while
 * asking for a release stays the screen's alone.
 *
 * Rule: MSF-SC12, MSF-SC6, MSF-SC22
 */
class McpMyVocWriteToolsTest {

    private static final String USER = "user1";
    private static final String OTHER = "user2";
    private static final long OWN = 70L;
    private static final long ANSWERED = 71L;
    private static final long OTHERS = 80L;
    private static final long ISSUE = 700L;

    private final ChatVocRepository vocRows = mock(ChatVocRepository.class);
    private final IssueService issues = mock(IssueService.class);
    private final ChatTextStoreService texts = mock(ChatTextStoreService.class);
    private final List<String> audit = new ArrayList<>();
    private ChatVoc own;
    private McpScreenToolService screenTools;

    @BeforeEach
    void setUp() {
        own = voc(OWN, USER, ISSUE);
        ChatVoc answered = voc(ANSWERED, USER, ISSUE + 1);
        answered.markAnswered(LocalDateTime.of(2026, 12, 2, 10, 0));
        for (ChatVoc voc : List.of(own, answered, voc(OTHERS, OTHER, ISSUE + 2))) {
            when(vocRows.findById(voc.getVocId())).thenReturn(Optional.of(voc));
            when(vocRows.lockById(voc.getVocId())).thenReturn(Optional.of(voc));
            when(vocRows.findIssueIdByVocId(voc.getVocId())).thenReturn(Optional.of(voc.getIssueId()));
        }
        ChatVocService vocService = new ChatVocService(vocRows, mock(WorkflowRepository.class), mock(TurnAccess.class),
                texts, mock(SettingService.class), mock(UniverseService.class), issues,
                mock(ApplicationEventPublisher.class));

        ObjectProvider<ChatVocService> vocs = provider(vocService);
        ChatUiPolicyService uiPolicy = mock(ChatUiPolicyService.class);
        when(uiPolicy.policyFor(any(), any())).thenReturn(Map.of(ChatSurface.MY_VOC_LIST.key(), true));
        ObjectProvider<ChatUiPolicyService> floors = provider(uiPolicy);

        AuditLogService auditLog = mock(AuditLogService.class);
        doAnswer(i -> audit.add(i.getArgument(1) + " " + i.getArgument(3) + " " + i.getArgument(5)))
                .when(auditLog).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        screenTools = new McpScreenToolService(List.of(new McpMyRecordTools.MarkVocSeenTool(vocs, floors),
                new McpMyRecordTools.ReplyVocTool(vocs, floors), new McpMyRecordTools.WithdrawVocTool(vocs, floors)),
                policy, auditLog);
        UserFixtures.setAuthentication(UserFixtures.createUser(USER));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static ChatVoc voc(long id, String reporter, long issueId) {
        ChatVoc voc = ChatVoc.builder().userId(reporter).universeId(7L).workflowId("wf-" + id).sessionId("sess-" + id)
                .registeredAt(LocalDateTime.of(2026, 12, 1, 9, 30)).build();
        ReflectionTestUtils.setField(voc, "vocId", id);
        voc.linkIssue(issueId);
        return voc;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private JsonNode firstCall(String tool, Map<String, Object> args) {
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            return screenTools.callTool(USER, tool, args, USER);
        }
    }

    private static JsonNode envelope(JsonNode result) {
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        try {
            return JsonMappers.DEFAULT.readTree(result.path("content").path(0).path("text").asText());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aReplyAsksThePersonWithTheVocAndTheReplyItself_andWritesOnlyOnTheirApproval() {
        when(texts.read(any(), eq(String.valueOf(OWN)), eq("content"))).thenReturn("Margin is off\nBy 3% in May");
        JsonNode asked = envelope(firstCall(McpMyRecordTools.REPLY_VOC, Map.of("id", OWN, "reply", "Still off by 3%")));

        assertThat(asked.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(asked.path("data").path("question").toString()).contains("'Margin is off'", "Still off by 3%");
        verify(issues, never()).replyVoc(any(), any(), any());

        screenTools.runApproved(USER, McpMyRecordTools.REPLY_VOC, Map.of("id", OWN, "reply", "Still off by 3%"));
        verify(issues).replyVoc(ISSUE, USER, "Still off by 3%");
        assertThat(audit).hasSize(2);
        assertThat(audit.get(0)).startsWith("tool.ReplyToMyVoc true stage=asked");
        assertThat(audit.get(1)).startsWith("tool.ReplyToMyVoc true stage=approved");
    }

    @Test
    void aWithdrawalAsksFirstNamingTheVoc_andTheApprovedOneDeletesTheVocAndItsIssue() {
        when(texts.read(any(), eq(String.valueOf(OWN)), eq("content"))).thenReturn("Margin is off\nBy 3% in May");
        JsonNode asked = envelope(firstCall(McpMyRecordTools.WITHDRAW_VOC, Map.of("id", OWN)));

        assertThat(asked.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(asked.path("data").path("question").toString()).contains("'Margin is off'");
        verify(vocRows, never()).delete(any());

        screenTools.runApproved(USER, McpMyRecordTools.WITHDRAW_VOC, Map.of("id", OWN));
        verify(issues).deleteVoc(ISSUE);
        verify(vocRows).delete(own);
    }

    @Test
    void whatTheReportersRequestWouldRefuse_isRefusedBeforeAnyoneIsAsked() {
        when(issues.vocAnswered(ISSUE)).thenReturn(false);

        JsonNode others = firstCall(McpMyRecordTools.REPLY_VOC, Map.of("id", OTHERS, "reply", "mine now"));
        JsonNode empty = firstCall(McpMyRecordTools.REPLY_VOC, Map.of("id", OWN, "reply", " "));
        JsonNode answered = firstCall(McpMyRecordTools.WITHDRAW_VOC, Map.of("id", ANSWERED));
        JsonNode othersWithdrawal = firstCall(McpMyRecordTools.WITHDRAW_VOC, Map.of("id", OTHERS));

        for (JsonNode refused : List.of(others, empty, answered, othersWithdrawal)) {
            assertThat(refused.path("isError").asBoolean()).as(refused.toString()).isTrue();
        }
        assertThat(audit).allMatch(line -> line.contains(" false ")).hasSize(4);
        verify(issues, never()).replyVoc(any(), any(), any());
        verify(vocRows, never()).delete(any());
    }

    @Test
    void markingTheAnswerReadAsksNobody_andLowersOnlyTheMarkUpToTheAnswerShown() {
        ChatVoc unread = voc(72L, USER, ISSUE + 3);
        unread.markAnswered(LocalDateTime.of(2026, 12, 3, 10, 0));
        when(vocRows.lockById(72L)).thenReturn(Optional.of(unread));
        assertThat(unread.isAnswerUnread()).isTrue();

        JsonNode marked = envelope(firstCall(McpMyRecordTools.MARK_VOC_SEEN, Map.of("id", 72L, "answeredAt",
                "2026-12-02T10:00:00")));
        assertThat(marked.path("data").path("marked").asBoolean()).isTrue();
        assertThat(unread.isAnswerUnread()).as("an answer after the one shown stays new").isTrue();

        firstCall(McpMyRecordTools.MARK_VOC_SEEN, Map.of("id", 72L, "answeredAt", "2026-12-03T10:00:00"));
        assertThat(unread.isAnswerUnread()).isFalse();
        assertThat(firstCall(McpMyRecordTools.MARK_VOC_SEEN, Map.of("id", 72L, "answeredAt", "yesterday"))
                .path("isError").asBoolean()).isTrue();
    }

    @Test
    void theToolsThePersonHasTheAgentUseStandForTheModel_butNotInQuviDatasOwnChat() {
        for (JsonNode tool : screenTools.listTools(USER).path("tools")) {
            assertThat(tool.path("_meta").path("ui").path("visibility").toString()).as(tool.path("name").asText())
                    .isEqualTo("[\"model\",\"app\"]");
        }
        assertThat(McpScreenToolCatalog.forModel()).contains(McpReleaseRequestTools.CANCEL,
                McpReleaseRequestTools.APPROVE, McpReleaseRequestTools.REJECT, McpReleaseRequestTools.REVOKE)
                .contains(McpReleaseRequestTools.FOR_RESULT)
                .doesNotContain(McpReleaseRequestTools.REQUEST);
        assertThat(McpScreenToolCatalog.names()).containsAll(McpScreenToolCatalog.forModel());
        for (String name : McpScreenToolCatalog.forModel()) {
            assertThat(McpDataPlaneService.hiddenFromOrchestrator(name)).as(name).isTrue();
        }
    }
}
