package com.daquv.quvi.config.filter;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.security.AuthenticationStrategy;
import com.daquv.quvi.config.security.QuviAuthenticationFilter;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 요청은 ID 하나다. 앞단(web_quvi)이 API key 로 위임하며 실어 보낸 요청 ID 는 인증 뒤 quvi-data 의
 *          로그 줄(MDC)·응답 헤더·Audit Log 줄에 같은 값으로 앉는다. MDC 필터는 인증보다 앞에 돌므로 그 값을 받는 자리는
 *          신원이 선 뒤다. 다른 호출자가 같은 헤더를 보내면 받지 않고, 모양이 틀린 값(줄바꿈으로 로그 줄을 위조하는 값)은
 *          버리고 새로 만든다. 인증이 열린 로그인 경로는 처리기가 key 를 확인한 자리에서 같은 값을 받는다. 요청이 끝나면
 *          MDC 는 비워진다.
 *
 * Rule: SS-I10, AU-C7
 */
class OneRequestIdPerRequestTest extends BaseIntegrationTest {

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AttributeMappingService attributeMappingService;

    @AfterEach
    void leaveNothingBehind() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void aDelegatedCallsForwardedIdIsTheLogTheResponseAndTheAuditLogLineId() throws Exception {
        String forwarded = "4f0c9c1e2b7a4c9e9d550a1b2c3d4e5f";
        MockHttpServletRequest request = request();
        request.addHeader(AuditOrigin.HEADER_REQUEST_ID, forwarded);
        String actor = "rid-" + UUID.randomUUID();

        Seen seen = serve(request, byApiKey(actor), actor);

        assertThat(seen.inLog).isEqualTo(forwarded);
        assertThat(seen.response.getHeader(MdcFilter.REQUEST_ID_HEADER)).isEqualTo(forwarded);
        assertThat(onlyLine(actor).getRequestId()).isEqualTo(forwarded);
        assertThat(MDC.get(MdcFilter.REQUEST_ID_KEY)).isNull();
    }

    @Test
    void aLoginCallWhoseKeyTheHandlerCheckedJoinsLogResponseAndAuditLogOnTheForwardedId() throws Exception {
        String forwarded = "9a1b2c3d4e5f40718293a4b5c6d7e8f9";
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login-record");
        request.setRemoteAddr("10.0.0.5");
        request.addHeader(AuditOrigin.HEADER_REQUEST_ID, forwarded);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String actor = "rid-" + UUID.randomUUID();
        String[] inLog = new String[1];

        // 인증 필터는 이 경로에 신원을 세우지 않는다 — 처리기가 key 를 확인한 뒤 표시한다.
        QuviAuthenticationFilter authentication = new QuviAuthenticationFilter(List.<AuthenticationStrategy>of(r -> null), attributeMappingService);
        new MdcFilter().doFilter(request, response, (req, res) -> authentication.doFilter(req, res, (r2, s2) -> {
            AuditOrigin.markKeyVerified(request, response);
            inLog[0] = MDC.get(MdcFilter.REQUEST_ID_KEY);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            auditLogService.recordAs(actor, AuditLogService.ACTION_LOGIN, "oidc", true, null, null);
        }));

        assertThat(inLog[0]).isEqualTo(forwarded);
        assertThat(response.getHeader(MdcFilter.REQUEST_ID_HEADER)).isEqualTo(forwarded);
        assertThat(onlyLine(actor).getRequestId()).isEqualTo(forwarded);
    }

    @Test
    void anotherCallersForwardedIdIsNotAdoptedAndItsOwnIdStillJoinsLogAndAuditLog() throws Exception {
        MockHttpServletRequest request = request();
        request.addHeader(AuditOrigin.HEADER_REQUEST_ID, "someone-elses-request");
        String actor = "rid-" + UUID.randomUUID();

        Seen seen = serve(request, bySession(actor), actor);

        assertThat(seen.inLog).isNotEqualTo("someone-elses-request").isNotBlank();
        assertThat(seen.response.getHeader(MdcFilter.REQUEST_ID_HEADER)).isEqualTo(seen.inLog);
        assertThat(onlyLine(actor).getRequestId()).isEqualTo(seen.inLog);
    }

    @Test
    void aValueThatCouldForgeALogLineIsReplaced() throws Exception {
        String forged = "x\n2026-10-22 00:00:00.000 ERROR [main] [/no-agent] [] c.d.Fake - forged line";
        MockHttpServletRequest request = request();
        request.addHeader(AuditOrigin.HEADER_REQUEST_ID, forged);
        request.addHeader(MdcFilter.REQUEST_ID_HEADER, forged);
        String actor = "rid-" + UUID.randomUUID();

        Seen seen = serve(request, byApiKey(actor), actor);

        assertThat(seen.inLog).doesNotContain("\n", "forged").matches("[0-9a-f-]{36}");
        assertThat(onlyLine(actor).getRequestId()).isEqualTo(seen.inLog);
    }

    private Seen serve(MockHttpServletRequest request, Authentication caller, String actor) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] inLog = new String[1];
        QuviAuthenticationFilter authentication = new QuviAuthenticationFilter(List.<AuthenticationStrategy>of(r -> caller), attributeMappingService);
        new MdcFilter().doFilter(request, response, (req, res) -> authentication.doFilter(req, res, (r2, s2) -> {
            inLog[0] = MDC.get(MdcFilter.REQUEST_ID_KEY);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            auditLogService.recordAs(actor, "GET /trace/workflows/{workflowId}", "workflow wf-1", true, null, null);
        }));
        return new Seen(inLog[0], response);
    }

    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/trace/workflows/wf-1");
        request.setRemoteAddr("10.0.0.5");
        return request;
    }

    private static Authentication byApiKey(String actor) {
        return new ApiKeyAuthenticationToken(principal(actor));
    }

    private static Authentication bySession(String actor) {
        QuviUserDetails principal = principal(actor);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    }

    private static QuviUserDetails principal(String actor) {
        return new QuviUserDetails(User.builder().userId(actor).build(), Set.of());
    }

    private AuditLog onlyLine(String actor) {
        List<AuditLog> rows = auditLogRepository
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(actor, PageRequest.of(0, 10)).getContent();
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private record Seen(String inLog, MockHttpServletResponse response) {
    }
}
