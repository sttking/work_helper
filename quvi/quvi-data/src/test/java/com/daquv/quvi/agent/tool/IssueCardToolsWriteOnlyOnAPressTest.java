package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — Question 의 답, VOC 신고자에게 가는 답, 내 댓글을 고치거나 지우는 것(EditIssues 의 op)은 agent 의 첫 호출이 아무것도 쓰지
 * 않고 확인 카드만 세우며, 카드를 누른 사람의 호출로만 그 사람으로 쓰인다. 카드를 누를 사람이 없는 turn 에서는 카드도 세우지 않고 — 초안·
 * 수정 카드도 — 바로 쓰는 op(새 댓글, kind QUESTION 의 create)만 돈다. Question 의 답 run 은 그 가운데 댓글만 남긴다. Issue 를 바꾸는
 * 역할이 없는 사람(Auditor)은 댓글과 질문만 남긴다.
 *
 * Rule: ISS-I10, ISS-C12, VOC-C2
 */
class IssueCardToolsWriteOnlyOnAPressTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String OPERATOR = "operator-1";
    private static final Long UNIVERSE = 7L;

    private final IssueService issues = mock(IssueService.class);
    private final SettingService settings = mock(SettingService.class);
    private AgentState state;

    @BeforeEach
    void setUp() {
        // Question 의 답은 Semantic Layer 역할만 한다 — 이 시험은 그 사람의 첫 호출과 누름을 본다.
        QuviUserDetails details = new QuviUserDetails(User.builder().userId(OPERATOR).build(),
                QuviRole.expand(Set.of(QuviRole.SL_EDITOR)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        when(settings.universeIdOf(OPERATOR)).thenReturn(UNIVERSE);
        state = new AgentState();
        state.setUserId(OPERATOR);
        state.setVersionId(70L);
        IssueQuestion q = new IssueQuestion("QUVI_BOT", "wf-q", "T.A · T.B", "Conflict", "Which column holds the amount?",
                List.of(), false, null, null);
        when(issues.answerDraft(any(), eq(14L), any()))
                .thenReturn(new IssueService.AnswerDraft(14L, "Which column holds the amount?", q, List.of("T.A"),
                        null, null));
        when(issues.answer(any(), eq(14L), any())).thenReturn(issue(14L, "CLOSED", null));
        when(issues.vocAnswerDraft(any(), eq(15L), anyString(), any()))
                .thenReturn(new IssueService.VocAnswerDraft(15L, "Wrong total", true, "We fixed the total.", null));
        when(issues.answerVoc(any(), eq(15L), anyString(), any())).thenReturn(issue(15L, "OPEN", "REPORTER"));
        IssueEventDto comment = new IssueEventDto(90L, "COMMENTED", OPERATOR, OPERATOR, true, null, null, "old text",
                LocalDateTime.of(2026, 12, 1, 9, 0));
        when(issues.ownComment(any(), eq(16L), eq(90L))).thenReturn(comment);
        when(issues.amendComment(any(), eq(16L), eq(90L), anyString())).thenReturn(comment);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static IssueDto issue(Long id, String state, String vocTurn) {
        return new IssueDto(id, UNIVERSE, "t", "SEMANTIC_LAYER", state, null, null, null, null, OPERATOR, OPERATOR,
                null, null, null, List.of(), null, List.of(), null, null, vocTurn);
    }

    private JsonNode answerQuestion() throws Exception {
        Map<String, Object> a = new HashMap<>();
        a.put("id", 14);
        a.put("op", "answerQuestion");
        a.put("labels", List.of("T.A"));
        a.put("confirm", true);
        return call(a);
    }

    private JsonNode answerReporter() throws Exception {
        Map<String, Object> a = new HashMap<>();
        a.put("id", 15);
        a.put("op", "answerReporter");
        a.put("text", "We fixed the total.");
        a.put("confirm", true);
        return call(a);
    }

    private JsonNode comment(Map<String, Object> extra) throws Exception {
        Map<String, Object> a = new HashMap<>(extra);
        a.put("op", "comment");
        a.put("id", 16);
        a.put("commentId", 90);
        a.put("confirm", true);
        return call(a);
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return MAPPER.readTree(new EditIssuesHandler(issues, settings, 10).execute(state, "EditIssues", args));
    }

    private JsonNode draft() throws Exception {
        return call(Map.of("op", "create", "title", "Amount column is wrong", "kind", "SEMANTIC_LAYER"));
    }

    private JsonNode edit() throws Exception {
        return call(Map.of("op", "edit", "id", 17, "title", "Renamed"));
    }

    private JsonNode newComment() throws Exception {
        return call(Map.of("op", "comment", "id", 16, "body", "EditEval passed"));
    }

    private JsonNode question() throws Exception {
        return call(Map.of("op", "create", "kind", "QUESTION", "target", "T.A", "header", "Unit",
                "title", "Is T.A in won?", "options", List.of(Map.of("label", "won"), Map.of("label", "thousand"))));
    }

    @Test
    void theAgentsCallRaisesCardsAndWritesNothingEvenWithConfirm() throws Exception {
        for (JsonNode res : List.of(answerQuestion(), answerReporter(), comment(Map.of("body", "new text")),
                comment(Map.of("remove", true)))) {
            assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
            assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
            assertThat(res.path("data").path("applied").asBoolean()).isFalse();
            assertThat(res.path("data").path("card").isObject()).isTrue();
        }
        verify(issues, never()).answer(any(), anyLong(), any());
        verify(issues, never()).answerVoc(any(), anyLong(), any(), any());
        verify(issues, never()).amendComment(any(), anyLong(), anyLong(), any());
        verify(issues, never()).removeComment(any(), anyLong(), anyLong());
    }

    @Test
    void theCardShowsTheTextThatWouldReachTheReporter() throws Exception {
        JsonNode changes = answerReporter().path("data").path("changes");

        assertThat(changes.get(0).path("to").asText()).isEqualTo("We fixed the total.");
    }

    @Test
    void theAnswerCardAndItsResultPromiseNoSemanticLayerEdit() throws Exception {
        assertThat(answerQuestion().path("data").toString())
                .contains("Nothing in the Semantic Layer changes").doesNotContain("The agent");

        state.setConfirmCardApply(true);
        state.agentContext().setActingUserId(OPERATOR);
        assertThat(answerQuestion().path("data").path("message").asText())
                .contains("Nothing in the Semantic Layer changed").doesNotContain("The agent");
    }

    @Test
    void aPressWritesAsThePersonWhoPressed() throws Exception {
        state.setConfirmCardApply(true);
        state.agentContext().setActingUserId(OPERATOR);

        assertThat(answerQuestion().path("data").path("answered").asBoolean()).isTrue();
        assertThat(answerReporter().path("data").path("sent").asBoolean()).isTrue();
        comment(Map.of("body", "new text"));
        comment(Map.of("remove", true));

        ArgumentCaptor<IssueService.Actor> who = ArgumentCaptor.forClass(IssueService.Actor.class);
        verify(issues).answer(who.capture(), eq(14L), any());
        verify(issues).answerVoc(who.capture(), eq(15L), eq("We fixed the total."), any());
        verify(issues).amendComment(who.capture(), eq(16L), eq(90L), eq("new text"));
        verify(issues).removeComment(who.capture(), eq(16L), eq(90L));
        assertThat(who.getAllValues()).allSatisfy(actor -> {
            assertThat(actor.userId()).isEqualTo(OPERATOR);
            assertThat(actor.viaAgent()).isTrue();
        });
    }

    @Test
    void noCardIsRaisedInATurnNoPersonIsPresentFor() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        for (JsonNode res : List.of(answerQuestion(), answerReporter(), comment(Map.of("remove", true)))) {
            assertThat(res.path("success").asBoolean()).as(res.toString()).isFalse();
        }
        verify(issues, never()).answerDraft(any(), anyLong(), any());
        verify(issues, never()).vocAnswerDraft(any(), anyLong(), any(), any());
        verify(issues, never()).ownComment(any(), anyLong(), anyLong());
    }

    @Test
    void aTurnNoPersonIsPresentForCommentsAndOpensQuestionsButRaisesNoDraftOrEditCard() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);
        stubDirectOps();

        assertThat(draft().path("success").asBoolean()).isFalse();
        assertThat(edit().path("success").asBoolean()).isFalse();
        assertThat(newComment().path("success").asBoolean()).isTrue();
        assertThat(question().path("data").path("issue").asLong()).isEqualTo(18L);

        verify(issues, never()).draft(any(), any());
        verify(issues, never()).editDraft(any(), anyLong(), any(), any(), any());
        verify(issues).comment(any(), eq(16L), eq("EditEval passed"));
    }

    @Test
    void aQuestionsAnswerRunCommentsButOpensNoQuestion() throws Exception {
        state.setWorkflowType(WorkflowType.SURVEY_ANSWER);
        stubDirectOps();

        assertThat(newComment().path("success").asBoolean()).isTrue();
        assertThat(question().path("success").asBoolean()).isFalse();
        verify(issues, never()).openQuestionUnlessAsked(any(), any(), any(), anyInt());
    }

    @Test
    void aPersonWithoutARoleThatChangesIssuesOnlyCommentsAndOpensQuestions() throws Exception {
        QuviUserDetails auditor = new QuviUserDetails(User.builder().userId(OPERATOR).build(),
                QuviRole.expand(Set.of(QuviRole.AUDITOR)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(auditor, null, auditor.getAuthorities()));
        stubDirectOps();

        for (JsonNode refused : List.of(draft(), edit(), answerReporter(), answerQuestion())) {
            assertThat(refused.path("error").path("code").asText()).as(refused.toString())
                    .isEqualTo(ToolResponse.NOT_AUTHORIZED);
        }
        assertThat(newComment().path("success").asBoolean()).isTrue();
        assertThat(question().path("success").asBoolean()).isTrue();
        assertThat(comment(Map.of("remove", true)).path("data").path("confirmRequired").asBoolean()).isTrue();
        verify(issues, never()).draft(any(), any());
        verify(issues, never()).editDraft(any(), anyLong(), any(), any(), any());
    }

    private void stubDirectOps() {
        when(issues.comment(any(), eq(16L), anyString())).thenReturn(new IssueEventDto(91L, "COMMENTED", OPERATOR,
                OPERATOR, true, null, null, "EditEval passed", LocalDateTime.of(2026, 12, 1, 9, 0)));
        when(issues.openQuestionUnlessAsked(any(), any(), anyString(), anyInt()))
                .thenReturn(new IssueService.QuestionOpening(issue(18L, "OPEN", null), null, false));
    }
}
