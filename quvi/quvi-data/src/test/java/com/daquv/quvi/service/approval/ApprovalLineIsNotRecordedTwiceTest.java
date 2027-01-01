package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.controller.ExternalApprovalCallbackController;
import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalRule;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ApprovalRequestRepository;
import com.daquv.quvi.repository.ApprovalRuleRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — Masking Release 의 신청·취소·결정과 바깥 승인 시스템의 결정은 요청으로 들어와도 Audit Log 에 한 줄이다: 승인 틀이
 * 남긴 approval.* 줄이 그 줄이고 공통 입구는 같은 요청을 한 줄 더 남기지 않는다. 승인 틀이 줄을 남기기 전에 거절된 요청(너무 큰 바깥 본문)은
 * 공통 입구가 막힌 시도로 남긴다.
 *
 * Rule: AU-C3, AU-I3
 */
class ApprovalLineIsNotRecordedTwiceTest {

    private final List<String> lines = new ArrayList<>();
    private AuditLogService audit;
    private AuditLogFilter entrance;

    @BeforeEach
    void setUp() {
        audit = mock(AuditLogService.class);
        doAnswer(i -> lines.add(i.getArgument(1) + " allowed=" + i.getArgument(3)))
                .when(audit).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        doAnswer(i -> lines.add(i.getArgument(0) + " allowed=" + i.getArgument(2)))
                .when(audit).record(anyString(), any(), anyBoolean(), any(), any());
        entrance = new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class));
    }

    private static ExternalApprovalGateway gateway(boolean available) {
        return new ExternalApprovalGateway() {
            @Override public boolean available() { return available; }
            @Override public Optional<String> forward(ApprovalRequest r, String reason, String n) {
                return Optional.empty();
            }
            @Override public ExternalDecision poll(ApprovalRequest r) { return ExternalDecision.none(); }
        };
    }

    private ApprovalRequestService requestService() {
        return requestService(mock(ApprovalRuleRepository.class), mock(SettingService.class));
    }

    private ApprovalRequestService requestService(ApprovalRuleRepository rules, SettingService settings) {
        return new ApprovalRequestService(mock(ApprovalRequestRepository.class), rules, mock(UserRepository.class),
                settings, mock(TextStoreService.class), mock(ReleaseTargets.class), gateway(false),
                mock(ApprovalCapabilityService.class), new ApprovalAuditTrail(audit),
                mock(ApplicationEventPublisher.class), Clock.systemUTC(), 14);
    }

    // DispatcherServlet 이 하는 일 — 핸들러 패턴을 세우고 요청을 RequestContextHolder 에 묶는다.
    private void decide(String path, String pattern, Runnable call) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v3" + path);
        request.setContextPath("/v3");
        entrance.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes((HttpServletRequest) req));
            try {
                call.run();
            } catch (ApprovalRefusalException e) {
                ((HttpServletResponse) res).setStatus(e.getRefusal().getHttpStatus().value());
            } catch (BusinessException e) {
                ((HttpServletResponse) res).setStatus(400);
            } finally {
                RequestContextHolder.resetRequestAttributes();
            }
        });
    }

    @Test
    void aRefusedDecisionIsTheApprovalLineAlone() throws Exception {
        ApprovalRequestService service = requestService();

        decide("/chat/release-request/decidable/7/reject", "/chat/release-request/decidable/{id}/reject",
                () -> service.reject(7L, "user1", null));

        assertThat(lines).containsExactly("approval.reject allowed=false");
    }

    @Test
    void aRefusedCancelIsTheApprovalLineAlone() throws Exception {
        ApprovalRequestService service = requestService();

        decide("/chat/release-request/mine/7/cancel", "/chat/release-request/mine/{id}/cancel",
                () -> service.cancel(7L, "user1"));

        assertThat(lines).containsExactly("approval.cancel allowed=false");
    }

    @Test
    void aRefusedRequestIsTheApprovalLineAlone() throws Exception {
        ApprovalRequestService service = requestService();

        decide("/chat/release-request", "/chat/release-request", () -> service.request("user1", "wf1", 0, "why", 3));

        assertThat(lines).containsExactly("approval.request allowed=false");
    }

    @Test
    void aRequestRefusedBeforeTheApprovalLineIsRecordedAtTheEntrance() throws Exception {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user1")).thenReturn(1L);
        ApprovalRuleRepository rules = mock(ApprovalRuleRepository.class);
        when(rules.lockByUniverseIdAndAction(eq(1L), eq(ApprovalAction.MASKING_RELEASE))).thenReturn(Optional.of(
                ApprovalRule.builder().universeId(1L).action(ApprovalAction.MASKING_RELEASE)
                        .source(ApprovalSource.BUILT_IN).maxDays(30).build()));
        ApprovalRequestService service = requestService(rules, settings);
        String tooLong = "x".repeat(ApprovalRequestService.REASON_MAX + 1);

        decide("/chat/release-request", "/chat/release-request", () -> service.request("user1", "wf1", 0, tooLong, 3));

        assertThat(lines).containsExactly("POST /chat/release-request allowed=false");
    }

    @Test
    void anExternalDecisionTheApprovalFrameworkRefusesIsItsLineAlone() throws Exception {
        MockMvc http = callbackDoor();

        http.perform(post("/approval-callback/5").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError());

        assertThat(lines).containsExactly("approval.receive allowed=false");
    }

    @Test
    void anExternalDecisionTooLargeToReachTheApprovalFrameworkIsRecordedAtTheEntrance() throws Exception {
        MockMvc http = callbackDoor();

        // 받는 문의 본문 상한(32KiB) + 1 byte — 승인 틀에 닿기 전에 문이 돌려보낸다.
        http.perform(post("/approval-callback/5").contentType(MediaType.APPLICATION_JSON)
                        .content(new byte[32 * 1024 + 1]))
                .andExpect(status().isPayloadTooLarge());

        assertThat(lines).containsExactly("POST /approval-callback/{requestId} allowed=false");
    }

    private MockMvc callbackDoor() {
        ExternalApprovalCallback callback = new ExternalApprovalCallback(mock(ApprovalRequestService.class),
                gateway(false), new ApprovalAuditTrail(audit), "", Clock.systemUTC());
        return MockMvcBuilders.standaloneSetup(new ExternalApprovalCallbackController(callback))
                .addFilters(entrance).build();
    }
}
