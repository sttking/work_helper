package com.daquv.quvi.config.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;

/**
 * Purpose: incident — 비동기로 끝나는 쓰기 요청(CompletableFuture 를 돌려주는 보고서 저장)이 나중에 4xx/5xx 로 끝나도
 * Audit Log 에는 기본값 200 의 "통과" 로 남았다. 줄은 요청이 끝난 뒤의 응답 상태로, 한 번만 남는다.
 *
 * Rule: AU-I2
 */
class AuditLogFilterAsyncWriteTest {

    private final List<Object[]> lines = new ArrayList<>();

    private AuditLogFilter filter() {
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(i -> lines.add(i.getArguments()))
                .when(audit).record(anyString(), any(), anyBoolean(), any(), any());
        return new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class));
    }

    private MockHttpServletRequest asyncRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/report/1");
        request.setAsyncSupported(true);
        return request;
    }

    @Test
    void anAsyncWriteThatEndsBlockedIsRecordedAsBlockedAfterItCompletes() throws Exception {
        MockHttpServletRequest request = asyncRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain startsAsync = new MockFilterChain() {
            @Override
            public void doFilter(ServletRequest req, ServletResponse res) {
                req.startAsync();
            }
        };

        filter().doFilter(request, response, startsAsync);

        assertThat(lines).as("비동기가 시작만 한 시점에는 판정할 상태가 없다").isEmpty();

        response.setStatus(500);
        request.getAsyncContext().complete();

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)[2]).isEqualTo(false);
        assertThat(lines.get(0)[3]).isEqualTo("HTTP 500");
    }

    @Test
    void anAsyncWriteThatSucceedsIsRecordedAsAllowedOnce() throws Exception {
        MockHttpServletRequest request = asyncRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain startsAsync = new MockFilterChain() {
            @Override
            public void doFilter(ServletRequest req, ServletResponse res) {
                req.startAsync();
            }
        };

        filter().doFilter(request, response, startsAsync);
        request.getAsyncContext().complete();

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)[2]).isEqualTo(true);
        assertThat(lines.get(0)[3]).isNull();
    }
}
