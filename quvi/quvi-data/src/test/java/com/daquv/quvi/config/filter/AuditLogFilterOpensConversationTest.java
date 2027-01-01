package com.daquv.quvi.config.filter;

import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import com.daquv.quvi.service.audit.ConversationReadTargets.Kind;
import com.daquv.quvi.service.audit.ConversationReadTargets.Reading;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 운영자가 남의 대화를 열면 Audit Log 에 한 줄이 남고(막힌 시도도 같은 줄), 소유자 본인이 자기
 * 대화를 여는 것은 남지 않는다. 대화를 알아보지 못하는(없는) 대상을 여는 시도는 남는다. 연 workflow 화면이 이어 부르는
 * 결과·하위 발화 상세와 연 세션 상세가 이어 부르는 발화 기록은 줄을 더하지 않는다 — 그렇다고 앞단이 아닌 호출자가 같은 표시로
 * 열람을 지우지는 못한다. 발화 기록을 직접 부르는 것은 통째든 page 든 열기다. chat 화면이 대화 주소로 들어올 때 부르는
 * 세션 상세도, 콘솔 대화 화면의 세션 상세도 같은 열기라 남의 것·없는 것은 막힌 줄로 남는다. 결과 파일 링크와 알림의 [응답하기] 링크로
 * 남의 결과를 받는 것도 같은 열기이고, 질의 값으로 온 [응답하기] 링크는 요약에 실리지 않는다.
 * 본문이 곧 대화 내용인 소유자 본인의 대화 호출(보태기·따로 묻기·Trigger turn 남기기)도 남지 않지만, 소유자가 아니거나 없는
 * session 에 한 시도는 남는다. chat 의 발화 저장·잘라내기는 받아들여진 호출만 남지 않고, 남의 대화라 거절된 시도는 남는다.
 *
 * Rule: AU-C2, AU-C8, AU-I2, AU-I9
 */
class AuditLogFilterOpensConversationTest {

    private final AuditLogService auditLog = mock(AuditLogService.class);
    private final ConversationReadTargets targets = mock(ConversationReadTargets.class);
    private final AuditLogFilter filter = new AuditLogFilter(auditLog, mock(AuditTargetNamer.class), targets);

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anOperatorOpeningSomeoneElsesWorkflowLeavesOneLineNamingTheOwner() throws Exception {
        signIn("operator");
        when(targets.ownerOf(any())).thenReturn(Optional.of("alice"));

        run(open("/trace/workflows/wf-1", "/trace/workflows/{workflowId}"), 200);

        verify(auditLog).record(eq("GET /trace/workflows/{workflowId}"), eq("workflow wf-1 (owner alice)"),
                eq(true), eq(null), any());
    }

    @Test
    void theOwnerOpeningTheirOwnWorkflowLeavesNoLine() throws Exception {
        signIn("alice");
        when(targets.ownerOf(any())).thenReturn(Optional.of("alice"));

        run(open("/workflow/wf-1/sqls/0/rows.csv", "/workflow/{workflowId}/sqls/{index}/rows.csv"), 200);

        verify(auditLog, never()).record(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void aRefusedOpeningLeavesTheSameLineAsBlocked() throws Exception {
        signIn("bob");
        when(targets.ownerOf(any())).thenReturn(Optional.of("alice"));

        run(open("/trace/sessions/s-1", "/trace/sessions/{sessionId}"), 403);

        verify(auditLog).record(eq("GET /trace/sessions/{sessionId}"), eq("session s-1 (owner alice)"),
                eq(false), eq("HTTP 403"), any());
    }

    @Test
    void someoneElsesQuviBotSessionRefusedAsNotFoundLeavesTheBlockedLineButTheOwnersOpeningDoesNot() throws Exception {
        Reading quviBotSession = new Reading(Kind.QUVIBOT_SESSION, "s-1");
        when(targets.ownerOf(quviBotSession)).thenReturn(Optional.of("alice"));

        signInThroughFrontEnd("bob");
        run(open("/quvi-bot/sessions/s-1", "/quvi-bot/sessions/{sessionId}"), 404);
        signInThroughFrontEnd("alice");
        run(open("/quvi-bot/sessions/s-1", "/quvi-bot/sessions/{sessionId}"), 200);

        verify(auditLog).record(eq("GET /quvi-bot/sessions/{sessionId}"), eq("session s-1 (owner alice)"),
                eq(false), eq("HTTP 404"), any());
        verify(auditLog, never()).record(any(), any(), eq(true), any(), any());
    }

    @Test
    void openingAnIdThatNobodyOwnsIsStillRecorded() throws Exception {
        signIn("operator");
        when(targets.ownerOf(any())).thenReturn(Optional.empty());

        run(open("/trace/workflows/nope", "/trace/workflows/{workflowId}"), 404);

        verify(auditLog).record(any(), eq("workflow nope"), eq(false), eq("HTTP 404"), any());
    }

    @Test
    void downloadingSomeoneElsesRowsThroughAResultFileLinkIsAnOpening() throws Exception {
        signIn("bob");
        when(targets.matchRowsLink("/files/rows/tok")).thenReturn(Optional.of(new Reading(Kind.WORKFLOW, "wf-1")));
        when(targets.ownerOf(new Reading(Kind.WORKFLOW, "wf-1"))).thenReturn(Optional.of("alice"));

        run(open("/files/rows/tok", "/files/rows/{token}"), 403);

        verify(auditLog).record(eq("GET /files/rows/{token}"), eq("workflow wf-1 (owner alice)"),
                eq(false), eq("HTTP 403"), any());
    }

    @Test
    void theOwnerDownloadingTheirOwnRowsThroughAResultFileLinkLeavesNoLine() throws Exception {
        signIn("alice");
        when(targets.matchRowsLink("/files/rows/tok")).thenReturn(Optional.of(new Reading(Kind.WORKFLOW, "wf-1")));
        when(targets.ownerOf(new Reading(Kind.WORKFLOW, "wf-1"))).thenReturn(Optional.of("alice"));

        run(open("/files/rows/tok", "/files/rows/{token}"), 200);

        verify(auditLog, never()).record(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void aRecipientOpeningSomeoneElsesResultThroughANotificationResponseLinkIsAnOpeningWithoutTheLink()
            throws Exception {
        signInThroughFrontEnd("bob");
        Reading result = new Reading(Kind.WORKFLOW, "wf-1");
        when(targets.matchNotificationResponse("/chat/notification-response", "tok")).thenReturn(Optional.of(result));
        when(targets.matchNotificationResponse("/chat/notification-response/rows.xlsx", "tok"))
                .thenReturn(Optional.of(result));
        when(targets.ownerOf(result)).thenReturn(Optional.of("alice"));

        run(withLink(open("/chat/notification-response", "/chat/notification-response")), 200);
        run(withLink(open("/chat/notification-response/rows.xlsx", "/chat/notification-response/rows.{format}")), 403);

        verify(auditLog).record(eq("GET /chat/notification-response"), eq("workflow wf-1 (owner alice)"),
                eq(true), eq(null), eq(null));
        verify(auditLog).record(eq("GET /chat/notification-response/rows.{format}"),
                eq("workflow wf-1 (owner alice)"), eq(false), eq("HTTP 403"), eq(null));
    }

    @Test
    void theOwnerOpeningTheirOwnResultThroughANotificationResponseLinkLeavesNoLine() throws Exception {
        signInThroughFrontEnd("alice");
        Reading result = new Reading(Kind.WORKFLOW, "wf-1");
        when(targets.matchNotificationResponse("/chat/notification-response", "tok")).thenReturn(Optional.of(result));
        when(targets.ownerOf(result)).thenReturn(Optional.of("alice"));

        run(withLink(open("/chat/notification-response", "/chat/notification-response")), 200);

        verify(auditLog, never()).record(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void theFrontEndsFollowUpCallsOnAnOpenedWorkflowLeaveNoFurtherLine() throws Exception {
        signInThroughFrontEnd("operator");
        Reading result = new Reading(Kind.WORKFLOW, "wf-1");
        Reading subRun = new Reading(Kind.WORKFLOW, "child-1");
        when(targets.ownerOf(any())).thenReturn(Optional.of("alice"));
        when(targets.followsOpened(result, "wf-1")).thenReturn(true);
        when(targets.followsOpened(subRun, "wf-1")).thenReturn(true);

        run(openedFrom("wf-1", open("/trace/workflows/wf-1/result", "/trace/workflows/{workflowId}/result")), 200);
        run(openedFrom("wf-1", open("/trace/workflows/child-1", "/trace/workflows/{workflowId}")), 200);

        verify(auditLog, never()).record(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void aFollowUpMarkFromACallerOtherThanTheFrontEndIsIgnored() throws Exception {
        signIn("operator");
        when(targets.ownerOf(any())).thenReturn(Optional.of("alice"));
        when(targets.followsOpened(any(), any())).thenReturn(true);

        run(openedFrom("wf-1", open("/trace/workflows/wf-1/result", "/trace/workflows/{workflowId}/result")), 200);

        verify(auditLog).record(eq("GET /trace/workflows/{workflowId}/result"), eq("workflow wf-1 (owner alice)"),
                eq(true), eq(null), any());
    }

    @Test
    void aRefusedOpeningThroughTheChatScreensSessionDetailLeavesTheBlockedLine() throws Exception {
        signInThroughFrontEnd("operator");
        when(targets.ownerOf(new Reading(Kind.SESSION, "s-1"))).thenReturn(Optional.of("alice"));
        when(targets.ownerOf(new Reading(Kind.SESSION, "nope"))).thenReturn(Optional.empty());

        run(open("/sessions/s-1", "/sessions/{sessionId}"), 403);
        run(open("/sessions/nope", "/sessions/{sessionId}"), 404);

        verify(auditLog).record(eq("GET /sessions/{sessionId}"), eq("session s-1 (owner alice)"),
                eq(false), eq("HTTP 403"), any());
        verify(auditLog).record(eq("GET /sessions/{sessionId}"), eq("session nope"),
                eq(false), eq("HTTP 404"), any());
    }

    @Test
    void theOwnerEnteringTheirOwnSessionOnTheChatScreenLeavesNoLine() throws Exception {
        signInThroughFrontEnd("alice");
        when(targets.ownerOf(new Reading(Kind.SESSION, "s-1"))).thenReturn(Optional.of("alice"));

        run(open("/sessions/s-1", "/sessions/{sessionId}"), 200);

        verify(auditLog, never()).record(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void anOperatorReadingSomeoneElsesTranscriptDirectlyLeavesOneLineNamingTheOwner() throws Exception {
        signIn("operator");
        when(targets.ownerOf(new Reading(Kind.SESSION, "s-1"))).thenReturn(Optional.of("alice"));

        run(open("/chat/sessions/s-1/messages", "/chat/sessions/{sessionId}/messages"), 200);

        verify(auditLog).record(eq("GET /chat/sessions/{sessionId}/messages"), eq("session s-1 (owner alice)"),
                eq(true), eq(null), any());
    }

    @Test
    void aRefusedAttemptOnSomeoneElsesPagedTranscriptLeavesTheBlockedLine() throws Exception {
        signIn("bob");
        when(targets.ownerOf(new Reading(Kind.SESSION, "s-1"))).thenReturn(Optional.of("alice"));
        MockHttpServletRequest request = open("/chat/messages", "/chat/messages");
        request.setParameter("sessionId", "s-1");
        request.setParameter("page", "3");

        run(request, 403);

        verify(auditLog).record(eq("GET /chat/messages"), eq("session s-1 (owner alice)"),
                eq(false), eq("HTTP 403"), any());
    }

    @Test
    void theOwnerPagingTheirOwnTranscriptLeavesNoLine() throws Exception {
        signIn("alice");
        when(targets.ownerOf(new Reading(Kind.SESSION, "s-1"))).thenReturn(Optional.of("alice"));
        MockHttpServletRequest request = open("/chat/messages", "/chat/messages");
        request.setParameter("sessionId", "s-1");

        run(request, 200);

        verify(auditLog, never()).record(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void theTranscriptTheFrontEndReadsForAnOpenedSessionLeavesNoFurtherLine() throws Exception {
        signInThroughFrontEnd("operator");
        when(targets.ownerOf(any())).thenReturn(Optional.of("alice"));

        run(sessionOpenedFrom("s-1", open("/chat/sessions/s-1/messages", "/chat/sessions/{sessionId}/messages")), 200);

        verify(auditLog, never()).record(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void anOpenedSessionMarkDoesNotCoverAnotherSessionOrACallerOtherThanTheFrontEnd() throws Exception {
        signInThroughFrontEnd("operator");
        when(targets.ownerOf(any())).thenReturn(Optional.of("alice"));
        run(sessionOpenedFrom("s-1", open("/chat/sessions/s-2/messages", "/chat/sessions/{sessionId}/messages")), 200);
        signIn("operator");
        run(sessionOpenedFrom("s-1", open("/chat/sessions/s-1/messages", "/chat/sessions/{sessionId}/messages")), 200);

        verify(auditLog).record(any(), eq("session s-2 (owner alice)"), eq(true), eq(null), any());
        verify(auditLog).record(any(), eq("session s-1 (owner alice)"), eq(true), eq(null), any());
    }

    @Test
    void theOwnersOwnChatWritesAreNotCopiedIntoTheAuditLog() throws Exception {
        signIn("alice");

        run(post("/chat/messages", "/chat/messages"), 200);
        run(post("/chat/messages/7/delete", "/chat/messages/{messageId}/delete"), 200);

        verify(auditLog, never()).record(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void cuttingBackSomeoneElsesConversationLeavesTheBlockedLine() throws Exception {
        signIn("bob");

        run(post("/chat/messages/7/delete", "/chat/messages/{messageId}/delete"), 403);

        verify(auditLog).record(eq("POST /chat/messages/{messageId}/delete"), any(), eq(false), eq("HTTP 403"), any());
    }

    @Test
    void writingIntoSomeoneElsesConversationLeavesTheBlockedLine() throws Exception {
        signIn("bob");

        run(post("/chat/messages", "/chat/messages"), 403);

        verify(auditLog).record(eq("POST /chat/messages"), any(), eq(false), eq("HTTP 403"), any());
    }

    @Test
    void aChatWriteThatEndsInAnExceptionIsNotReadAsAccepted() throws Exception {
        signIn("bob");
        FilterChain failing = (req, res) -> {
            throw new IllegalStateException("refused");
        };

        assertThatThrownBy(() -> filter.doFilter(post("/chat/messages/7/delete", "/chat/messages/{messageId}/delete"),
                new MockHttpServletResponse(), failing)).isInstanceOf(IllegalStateException.class);

        verify(auditLog).record(eq("POST /chat/messages/{messageId}/delete"), any(), anyBoolean(), any(), any());
    }

    @Test
    void stoppingASessionIsRecordedEvenForItsOwner() throws Exception {
        signIn("alice");
        when(targets.ownerOf(any())).thenReturn(Optional.of("alice"));

        run(post("/sessions/s-1/stop", "/sessions/{sessionId}/stop"), 200);

        verify(auditLog).record(eq("POST /sessions/{sessionId}/stop"), any(), eq(true), eq(null), any());
    }

    private void run(MockHttpServletRequest request, int status) throws Exception {
        FilterChain chain = (req, res) -> ((MockHttpServletResponse) res).setStatus(status);
        filter.doFilter(request, new MockHttpServletResponse(), chain);
    }

    private static MockHttpServletRequest open(String path, String pattern) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern);
        return request;
    }

    private static MockHttpServletRequest post(String path, String pattern) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern);
        return request;
    }

    private static MockHttpServletRequest withLink(MockHttpServletRequest request) {
        request.setParameter("t", "tok");
        request.setQueryString("t=tok");
        return request;
    }

    private static MockHttpServletRequest openedFrom(String workflowId, MockHttpServletRequest request) {
        request.addHeader(ConversationReadTargets.HEADER_OPENED_WORKFLOW, workflowId);
        return request;
    }

    private static MockHttpServletRequest sessionOpenedFrom(String sessionId, MockHttpServletRequest request) {
        request.addHeader(ConversationReadTargets.HEADER_OPENED_SESSION, sessionId);
        return request;
    }

    private static void signInThroughFrontEnd(String userId) {
        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthenticationToken(
                new QuviUserDetails(User.builder().userId(userId).build(), Set.of())));
    }

    private static void signIn(String userId) {
        QuviUserDetails principal = new QuviUserDetails(User.builder().userId(userId).build(), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
