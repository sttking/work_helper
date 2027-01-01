package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.audit.AuditOrigin;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a turn keeps the client IP and channel of the request that opened it, whether or not the Universe
 *          asks for an Inquiry Purpose; on a WebSocket that is the handshake's request; a turn opened with no request, or
 *          inside a block that marks the thread as requestless, keeps none.
 *
 * Rule: CV-I15
 */
class TurnKeepsTheOriginOfItsRequestTest extends BaseIntegrationTest {

    @Autowired private WorkflowService workflowService;
    @Autowired private WorkflowRepository workflowRepository;
    @PersistenceContext private EntityManager entityManager;

    @AfterEach
    void leaveNoRequestBehind() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    void aTurnOpenedByAWebRequestKeepsItsIpAndChannel() {
        String asker = "origin-" + UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/nl2sql/ask");
        request.setRemoteAddr("10.0.0.5");
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, "203.0.113.7");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        QuviUserDetails principal = new QuviUserDetails(User.builder().userId(asker).build(), Set.of());
        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthenticationToken(principal));

        String workflowId = "wf-" + UUID.randomUUID();
        workflowService.createWorkflow(workflowId, asker, "이번 달 매출", WorkflowType.NL2SQL);

        Workflow turn = reload(workflowId);
        assertThat(turn.getClientIp()).isEqualTo("203.0.113.7");
        assertThat(turn.getChannel()).isEqualTo(AuditOrigin.CHANNEL_WEB);
    }

    @Test
    void aTurnOpenedByASocketMessageKeepsTheOriginOfTheHandshakeThatOpenedTheConnection() {
        String asker = "origin-" + UUID.randomUUID();
        MockHttpServletRequest handshake = new MockHttpServletRequest("GET", "/ws/nl2sql");
        handshake.setRemoteAddr("10.0.0.5");
        handshake.addHeader(AuditOrigin.HEADER_CLIENT_IP, "203.0.113.7");
        AuditOrigin opened = AuditOrigin.ofHandshake(handshake, true);

        // 메시지를 받는 스레드에는 요청 문맥이 없다 — 접속이 들고 있던 출처만 있다.
        String workflowId = "wf-" + UUID.randomUUID();
        try (AuditOrigin.Scope ignored = AuditOrigin.bind(opened)) {
            workflowService.createWorkflow(workflowId, asker, "이번 달 매출", WorkflowType.NL2SQL);
        }

        Workflow turn = reload(workflowId);
        assertThat(turn.getClientIp()).isEqualTo("203.0.113.7");
        assertThat(turn.getChannel()).isEqualTo(AuditOrigin.CHANNEL_WEB);
        assertThat(AuditOrigin.current()).isEqualTo(AuditOrigin.NONE);
    }

    @Test
    void aFollowUpTurnKeepsItsOwnOrigin() {
        String asker = "origin-" + UUID.randomUUID();
        String first = openFrom(asker, "203.0.113.7");
        String second = openFrom(asker, "198.51.100.9");

        assertThat(reload(first).getClientIp()).isEqualTo("203.0.113.7");
        assertThat(reload(second).getClientIp()).isEqualTo("198.51.100.9");
    }

    @Test
    void aTurnOpenedWithNoRequestKeepsNone() {
        String workflowId = "wf-" + UUID.randomUUID();
        workflowService.createWorkflow(workflowId, "origin-" + UUID.randomUUID(), "정기 점검", WorkflowType.NL2SQL);

        Workflow turn = reload(workflowId);
        assertThat(turn.getClientIp()).isNull();
        assertThat(turn.getChannel()).isNull();
    }

    @Test
    void aTurnOpenedInsideARequestlessBlockKeepsNone() {
        String asker = "origin-" + UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/nl2sql/ask");
        request.setRemoteAddr("10.0.0.5");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        String workflowId = "wf-" + UUID.randomUUID();
        try (AuditOrigin.Scope ignored = AuditOrigin.withoutRequest()) {
            workflowService.createWorkflow(workflowId, asker, "하위 질문", WorkflowType.NL2SQL);
        }

        assertThat(reload(workflowId).getClientIp()).isNull();
    }

    private String openFrom(String asker, String ip) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/nl2sql/ask");
        request.setRemoteAddr("10.0.0.5");
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, ip);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        QuviUserDetails principal = new QuviUserDetails(User.builder().userId(asker).build(), Set.of());
        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthenticationToken(principal));
        String workflowId = "wf-" + UUID.randomUUID();
        workflowService.createWorkflow(workflowId, asker, "질문", WorkflowType.NL2SQL);
        return workflowId;
    }

    private Workflow reload(String workflowId) {
        entityManager.flush();
        entityManager.clear();
        return workflowRepository.findByWorkflowId(workflowId).orElseThrow();
    }
}
