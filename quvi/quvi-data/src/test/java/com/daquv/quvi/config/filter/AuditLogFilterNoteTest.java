package com.daquv.quvi.config.filter;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — 핸들러가 받아들인 요청에 붙인 한 줄(바꾸기 전 값)은 그 요청의 Audit Log 줄 요약에 본문과 함께 실린다.
 *          한 요청이 한 줄이고, 막힌 요청의 줄에는 그 한 줄이 없다.
 *
 * Rule: AU-C2
 */
class AuditLogFilterNoteTest {

    private static final String PATTERN = "/users/{userId}/ui-probe";

    private static MockHttpServletRequest post() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/users/user1/ui-probe");
        request.setContentType("application/json");
        request.setContent("{\"mode\":1}".getBytes());
        return request;
    }

    @Test
    void theNoteFollowsTheBodyInTheSummary() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter filter = new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class));

        filter.doFilter(post(), new MockHttpServletResponse(), (req, res) -> {
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, PATTERN);
            req.getInputStream().readAllBytes();
            req.setAttribute(AuditLogFilter.NOTE_ATTRIBUTE, "mode 0 -> 1");
        });

        verify(audit).record(eq("POST " + PATTERN), any(), eq(true), eq(null), contains("\"mode\":1} mode 0 -> 1"));
    }

    @Test
    void aBlockedRequestHasNoNote() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter filter = new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(post(), response, (req, res) -> {
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, PATTERN);
            req.getInputStream().readAllBytes();
            ((MockHttpServletResponse) res).setStatus(400);
        });

        verify(audit).record(eq("POST " + PATTERN), any(), eq(false), eq("HTTP 400"), eq("{\"mode\":1}"));
    }
}
