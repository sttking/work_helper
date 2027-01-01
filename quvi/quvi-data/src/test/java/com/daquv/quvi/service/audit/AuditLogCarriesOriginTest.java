package com.daquv.quvi.service.audit;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.audit.AuditLogRowDto;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.AuditLogRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 요청 안에서 남긴 Audit Log 줄은 접속 IP·채널·요청 ID·단말을 들고 DB 에 앉아 화면 모양으로 나간다.
 * 호출자가 출처를 넘기지 않아도 그렇고, 요청이 없으면 비어 있다.
 *
 * Rule: AU-C1, AU-C7
 */
class AuditLogCarriesOriginTest extends BaseIntegrationTest {

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @AfterEach
    void leaveNoRequestBehind() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    void aLineRecordedInsideARequestCarriesItsOrigin() {
        String actor = "origin-" + UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/trace/workflows/wf-1");
        request.setRemoteAddr("10.0.0.5");
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, "203.0.113.7");
        request.addHeader(AuditOrigin.HEADER_REQUEST_ID, "req-9");
        request.addHeader(AuditOrigin.HEADER_USER_AGENT, "Mozilla/5.0");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        QuviUserDetails principal = new QuviUserDetails(User.builder().userId(actor).build(), Set.of());
        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthenticationToken(principal));

        auditLogService.recordAs(actor, "GET /trace/workflows/{workflowId}", "workflow wf-1 (owner alice)",
                true, null, null);

        AuditLog row = only(actor);
        assertThat(row.getClientIp()).isEqualTo("203.0.113.7");
        assertThat(row.getChannel()).isEqualTo("web");
        assertThat(row.getRequestId()).isEqualTo("req-9");
        assertThat(row.getUserAgent()).isEqualTo("Mozilla/5.0");
        AuditLogRowDto shown = AuditLogRowDto.of(row);
        assertThat(shown.clientIp()).isEqualTo("203.0.113.7");
    }

    @Test
    void aLineWithNoRequestHasNoOrigin() {
        String actor = "scheduler-" + UUID.randomUUID();

        auditLogService.recordAs(actor, "branch.close", "b", true, null, null);

        AuditLog row = only(actor);
        assertThat(row.getClientIp()).isNull();
        assertThat(row.getChannel()).isNull();
        assertThat(row.getRequestId()).isNull();
    }

    private AuditLog only(String actor) {
        List<AuditLog> rows = auditLogRepository
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(actor, PageRequest.of(0, 10)).getContent();
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }
}
