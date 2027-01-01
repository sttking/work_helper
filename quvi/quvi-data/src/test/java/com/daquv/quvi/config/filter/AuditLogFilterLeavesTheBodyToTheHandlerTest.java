package com.daquv.quvi.config.filter;

import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import com.daquv.quvi.service.audit.ConversationReadTargets.Kind;
import com.daquv.quvi.service.audit.ConversationReadTargets.Reading;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Enumeration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 대화를 여는 요청은 GET 에서만 알아본다. 그래서 공통 입구는 POST 의 파라미터를 핸들러보다 먼저 읽지 않는다:
 * form 본문은 핸들러가 읽기 전에 소비되지 않고, multipart 는 인가에서 막히기 전에 part 를 받아 두지 않는다. 질의 문자열이 호출자
 * 본인의 session 을 가리키는 POST 도 열기로 읽혀 기록에서 빠지지 않는다.
 *
 * Rule: AU-C8
 */
class AuditLogFilterLeavesTheBodyToTheHandlerTest {

    private final AuditLogService auditLog = mock(AuditLogService.class);
    private final ConversationReadTargets targets = mock(ConversationReadTargets.class);
    private final AuditLogFilter filter = new AuditLogFilter(auditLog, mock(AuditTargetNamer.class), targets);

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aRefusedFormPostIsNotReadBeforeTheHandlerNorTakenForAnOpening() throws Exception {
        signIn("alice");
        when(targets.ownerOf(new Reading(Kind.SESSION, "s-1"))).thenReturn(Optional.of("alice"));
        MockHttpServletRequest form = new MockHttpServletRequest("POST", "/chat/messages");
        form.setContentType("application/x-www-form-urlencoded");
        form.setQueryString("sessionId=s-1&offset=5");
        form.setParameter("sessionId", "s-1");
        form.setParameter("offset", "5");
        AtomicBoolean handlerReached = new AtomicBoolean();
        AtomicBoolean readBeforeHandler = new AtomicBoolean();
        HttpServletRequestWrapper watched = new HttpServletRequestWrapper(form) {
            private void noteRead() {
                if (!handlerReached.get()) {
                    readBeforeHandler.set(true);
                }
            }

            @Override
            public String getParameter(String name) {
                noteRead();
                return super.getParameter(name);
            }

            @Override
            public Map<String, String[]> getParameterMap() {
                noteRead();
                return super.getParameterMap();
            }

            @Override
            public Enumeration<String> getParameterNames() {
                noteRead();
                return super.getParameterNames();
            }

            @Override
            public String[] getParameterValues(String name) {
                noteRead();
                return super.getParameterValues(name);
            }
        };
        FilterChain refusing = (req, res) -> {
            handlerReached.set(true);
            ((MockHttpServletResponse) res).setStatus(403);
        };

        filter.doFilter(watched, new MockHttpServletResponse(), refusing);

        assertThat(readBeforeHandler).isFalse();
        verify(auditLog).record(eq("POST /chat/messages"), any(), eq(false), eq("HTTP 403"), any());
    }

    private static void signIn(String userId) {
        QuviUserDetails principal = new QuviUserDetails(User.builder().userId(userId).build(), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
