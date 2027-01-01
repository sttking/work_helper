package com.daquv.quvi.config.filter;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Purpose: invariant — 대화가 든 조회는 Audit Log에 남지 않고, 자기 자리에서 남기는 조작(login)은 공통 입구에서
 * 한 번 더 남지 않는다. 핸들러에 닿아야 자기 자리에서 남기는 조작(조건 배정·IdP 역할 연동·확인 카드의 [적용])은 입구가 빼지 않는다 —
 * 인가에서 막힌 시도는 입구 말고 남길 곳이 없다. 확인 카드의 [적용]·[취소]는 핸들러가 줄을 남길 service 에 넘긴 뒤에만 빠진다 — 넘기기
 * 전에 거절된 누름(호출이 없는 카드, 읽지 못한 본문)도 막힌 시도다. 기계의 로그 밀어넣기(web_quvi → quvi-data)와 화면이 쓰기 뒤에 스스로 보내는
 * Branch 포인터 밀기도 같다 — 핸들러에 닿으면 남기지 않고 막히면 남긴다. 운영자가 Semantic Layer 정의를 읽는 GET 은 남는다 — 아무 대화도 그 열람을 들고 있지 않다. 배포 기본값처럼
 * context-path 가 붙어도 그렇다.
 *
 * Rule: AU-A1, AU-C2, AU-C3, AU-I3, AU-I9
 */
class AuditLogFilterContextPathTest {

    private final AuditLogFilter filter = new AuditLogFilter(mock(AuditLogService.class),
            mock(AuditTargetNamer.class), mock(ConversationReadTargets.class));

    @Test
    void queryPathUnderContextPathIsNotRecorded() {
        assertThat(filter.shouldNotFilter(post("/v3", "/db-browse/query"))).isTrue();
    }

    @Test
    void stoppingASessionIsRecorded() {
        assertThat(filter.shouldNotFilter(post("/v3", "/sessions/s-1/stop"))).isFalse();
    }

    @Test
    void conversationCallsReachTheEntranceSoOnlyTheOwnerIsLeftOut() {
        assertThat(filter.shouldNotFilter(post("/v3", "/sessions/s-1/steer"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/sessions/s-1/side-question"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/chat/sessions/s-1/trigger-turn/keep"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/sessions/s-1/stop"))).isFalse();
    }

    @Test
    void selfRecordingPathUnderContextPathIsNotRecordedTwice() {
        assertThat(filter.shouldNotFilter(post("/v3", "/api/auth/login"))).isTrue();
        assertThat(filter.shouldNotFilter(post("/v3", "/mcp"))).isTrue();
        assertThat(filter.shouldNotFilter(post("/v3", "/mcp/data"))).isTrue();
    }

    @Test
    void webQuviLogPushReachingItsHandlerIsNotAnOperation() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));
        MockHttpServletRequest request = post("/v3", "/internal/logs/ingest");

        recording.doFilter(request, new MockHttpServletResponse(), reachingHandler());

        verifyNoInteractions(audit);
    }

    @Test
    void webQuviLogPushBlockedBeforeItsHandlerIsStillRecorded() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));
        MockHttpServletRequest request = post("/v3", "/internal/logs/ingest");
        MockHttpServletResponse response = new MockHttpServletResponse();

        recording.doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res).setStatus(403));

        verify(audit).record(eq("POST /internal/logs/ingest"), any(), eq(false), eq("HTTP 403"), any());
    }

    @Test
    void theScreensBranchPointerKeepAliveReachingItsHandlerIsNotAnOperation() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));
        MockHttpServletRequest request = post("/v3", "/semantic-layer/versions/active-branch/touch");

        recording.doFilter(request, new MockHttpServletResponse(), reachingHandler());

        verifyNoInteractions(audit);
        assertThat(filter.shouldNotFilter(post("/v3", "/semantic-layer/versions/active-branch"))).isFalse();
    }

    @Test
    void theScreensBranchPointerKeepAliveBlockedBeforeItsHandlerIsStillRecorded() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));
        MockHttpServletRequest request = post("/v3", "/semantic-layer/versions/active-branch/touch");

        recording.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> ((MockHttpServletResponse) res).setStatus(403));

        verify(audit).record(eq("POST /semantic-layer/versions/active-branch/touch"), any(), eq(false),
                eq("HTTP 403"), any());
    }

    @Test
    void aConfirmationCardPressIsLeftToTheToolLineOnceItIsHandedOver() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));

        recording.doFilter(post("/v3", "/quvi-bot/confirm-cards/apply"), new MockHttpServletResponse(),
                (req, res) -> {
                    req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/quvi-bot/confirm-cards/apply");
                    req.setAttribute(AuditLogFilter.HANDED_OVER_ATTRIBUTE, Boolean.TRUE);
                });

        verifyNoInteractions(audit);
    }

    @Test
    void aConfirmationCardPressRefusedAtItsHandlerBeforeHandOverIsStillRecorded() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));

        recording.doFilter(post("/v3", "/quvi-bot/confirm-cards/apply"), new MockHttpServletResponse(),
                (req, res) -> {
                    req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/quvi-bot/confirm-cards/apply");
                    ((MockHttpServletResponse) res).setStatus(400);
                });

        verify(audit).record(eq("POST /quvi-bot/confirm-cards/apply"), any(), eq(false), eq("HTTP 400"), any());
    }

    @Test
    void aConfirmationCardPressBlockedBeforeItsHandlerIsStillRecorded() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));

        recording.doFilter(post("/v3", "/quvi-bot/confirm-cards/apply"), new MockHttpServletResponse(),
                (req, res) -> ((MockHttpServletResponse) res).setStatus(403));

        verify(audit).record(eq("POST /quvi-bot/confirm-cards/apply"), any(), eq(false), eq("HTTP 403"), any());
    }

    @Test
    void aConfirmationCardDeclineNotHandedOverIsRecordedAtTheEntrance() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));

        recording.doFilter(post("/v3", "/quvi-bot/confirm-cards/decline"), new MockHttpServletResponse(),
                (req, res) -> req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
                        "/quvi-bot/confirm-cards/decline"));

        verify(audit).record(eq("POST /quvi-bot/confirm-cards/decline"), any(), eq(true), any(), any());
    }

    @Test
    void aConfirmationCardDeclineHandedOverIsLeftToItsWriteLine() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter recording = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));

        recording.doFilter(post("/v3", "/quvi-bot/confirm-cards/decline"), new MockHttpServletResponse(),
                (req, res) -> {
                    req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/quvi-bot/confirm-cards/decline");
                    req.setAttribute(AuditLogFilter.HANDED_OVER_ATTRIBUTE, Boolean.TRUE);
                });

        verifyNoInteractions(audit);
    }

    private static FilterChain reachingHandler() {
        return (req, res) -> req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
                "/internal/logs/ingest");
    }

    @Test
    void pathRecordedByItsHandlerStillPassesTheEntrance() {
        assertThat(filter.shouldNotFilter(post("/v3", "/universes/reassign-by-attributes"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/users/me/idp-roles/sync"))).isFalse();
    }

    @Test
    void writeUnderContextPathIsStillRecorded() {
        assertThat(filter.shouldNotFilter(post("/v3", "/universes/1/delete"))).isFalse();
    }

    @Test
    void chatWritesReachTheEntranceSoABlockedAttemptOnSomeoneElsesConversationIsCaught() {
        assertThat(filter.shouldNotFilter(post("/v3", "/chat/messages"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/chat/messages/m-1/delete"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/chat/voc/mine/1/delete"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/chat/notification-response/records/1/delete"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/chat/user-settings"))).isFalse();
    }

    @Test
    void aDocumentQueryPreviewIsAReadNotAWrite() {
        assertThat(filter.shouldNotFilter(post("/v3", "/document/queries/preview"))).isTrue();
    }

    @Test
    void semanticLayerDefinitionReadIsRecorded() {
        assertThat(filter.shouldNotFilter(get("/v3", "/semantic-layer/models/7/columns"))).isFalse();
        assertThat(filter.shouldNotFilter(get("/v3", "/semantic-layer/expressions"))).isFalse();
        assertThat(filter.shouldNotFilter(get("", "/scope/semantic-layer/models"))).isFalse();
    }

    @Test
    void screenRereadsOfDriftAndTrainingRunsAreNotRecordedButTheFirstReadIs() {
        for (String path : new String[]{"/semantic-layer/drift", "/semantic-layer/decision-training/runs"}) {
            MockHttpServletRequest first = get("/v3", path);
            assertThat(filter.shouldNotFilter(first)).as("처음 읽기 " + path).isFalse();

            MockHttpServletRequest reread = get("/v3", path);
            reread.addHeader(AuditLogFilter.HEADER_POLLED, "true");
            reread.setAttribute(AuditOrigin.KEY_VERIFIED_ATTRIBUTE, true);
            assertThat(filter.shouldNotFilter(reread)).as("다시 읽기 " + path).isTrue();
        }
    }

    @Test
    void thePolledHeaderIsOnlyTrustedFromTheFrontEndAndOnlyOnItsOwnPaths() {
        MockHttpServletRequest fromBrowser = get("/v3", "/semantic-layer/drift");
        fromBrowser.addHeader(AuditLogFilter.HEADER_POLLED, "true");
        assertThat(filter.shouldNotFilter(fromBrowser)).isFalse();

        MockHttpServletRequest otherPath = get("/v3", "/semantic-layer/decision-training/examples");
        otherPath.addHeader(AuditLogFilter.HEADER_POLLED, "true");
        otherPath.setAttribute(AuditOrigin.KEY_VERIFIED_ATTRIBUTE, true);
        assertThat(filter.shouldNotFilter(otherPath)).isFalse();
    }

    @Test
    void polledBenchLoadProgressIsNotRecordedButTheLoadAndItsCancelAre() {
        assertThat(filter.shouldNotFilter(post("/v3", "/query-guard/similarity/bench/load-set/progress"))).isTrue();
        assertThat(filter.shouldNotFilter(post("/v3", "/query-guard/similarity/bench/load-set"))).isFalse();
        assertThat(filter.shouldNotFilter(post("/v3", "/query-guard/similarity/bench/load-set/cancel"))).isFalse();
    }

    @Test
    void openingAConversationIsCaughtUnderContextPath() {
        assertThat(filter.shouldNotFilter(get("/v3", "/trace/workflows/wf-1"))).isFalse();
        assertThat(filter.shouldNotFilter(get("/v3", "/trace/sessions/s-1"))).isFalse();
        assertThat(filter.shouldNotFilter(get("/v3", "/workflow/wf-1/sqls/0/rows.csv"))).isFalse();
    }

    @Test
    void otherReadsAreStillNotRecorded() {
        assertThat(filter.shouldNotFilter(get("/v3", "/audit-log"))).isTrue();
        assertThat(filter.shouldNotFilter(get("/v3", "/universes"))).isTrue();
        assertThat(filter.shouldNotFilter(get("/v3", "/scope/evals/sql"))).isTrue();
    }

    private static MockHttpServletRequest post(String contextPath, String path) {
        return request("POST", contextPath, path);
    }

    private static MockHttpServletRequest get(String contextPath, String path) {
        return request("GET", contextPath, path);
    }

    private static MockHttpServletRequest request(String method, String contextPath, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, contextPath + path);
        request.setContextPath(contextPath);
        return request;
    }
}
