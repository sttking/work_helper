package com.daquv.quvi.config.filter;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — 만들기처럼 가리킬 행이 요청이 끝난 뒤에야 생기는 요청은 핸들러가 세운 이름이 줄의 Target 이 되고,
 *          막힌 요청의 줄은 경로로 남는다.
 *
 * Rule: AU-C6
 */
class AuditLogFilterTargetTest {

    private static final String PATTERN = "/query-guard/rules";

    private static MockHttpServletRequest post() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATTERN);
        request.setContentType("application/json");
        request.setContent("{\"name\":\"parallel-cap\"}".getBytes());
        return request;
    }

    @Test
    void aTargetTheHandlerNamedReplacesThePath() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter filter = new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class));

        filter.doFilter(post(), new MockHttpServletResponse(), (req, res) -> {
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, PATTERN);
            req.getInputStream().readAllBytes();
            req.setAttribute(AuditLogFilter.TARGET_ATTRIBUTE, "guard rule parallel-cap");
        });

        verify(audit).record(eq("POST " + PATTERN), eq("guard rule parallel-cap"), eq(true), eq(null), any());
    }

    @Test
    void aBlockedRequestKeepsThePath() throws Exception {
        AuditLogService audit = mock(AuditLogService.class);
        AuditLogFilter filter = new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class));

        filter.doFilter(post(), new MockHttpServletResponse(), (req, res) -> {
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, PATTERN);
            req.getInputStream().readAllBytes();
            ((MockHttpServletResponse) res).setStatus(400);
        });

        verify(audit).record(eq("POST " + PATTERN), eq(PATTERN), eq(false), eq("HTTP 400"), any());
    }
}
