package com.daquv.quvi.config.filter;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.NotificationSettingsController;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.notification.NotificationRecipientFolderService;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 거절된 받는 곳 저장의 Audit Log 줄은 Target 이 받는 곳의 이름이고 Reason 이 창에 띄운 거절 문장 그대로다
 * ("HTTP 400" 과 경로만 남지 않는다).
 *
 * Rule: AU-I2
 */
class RefusedRecipientSaveIsAuditedByNameAndReasonTest {

    private static final String REFUSAL = "허용 도메인(example.com) 밖의 주소입니다: other.org";
    private static final String PATTERN = "/notification-settings/recipients";

    private final AuditLogService audit = mock(AuditLogService.class);
    private final NotificationSettingsService service = mock(NotificationSettingsService.class);
    private final NotificationSettingsController controller = new NotificationSettingsController(service,
            mock(NotificationRecipientFolderService.class), mock(QuFeedThreadService.class));
    private final AuditLogFilter filter = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
            mock(ConversationReadTargets.class));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void aRefusedCreateIsRecordedByTheRecipientNameWithTheRefusalSentence() throws Exception {
        signIn();
        when(service.saveRecipient(eq("admin1"), eq(null), any()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, REFUSAL));

        run(() -> controller.createRecipient(
                new NotificationRecipientRequest("Ops team", null, "mail", List.of("a@other.org"), null)));

        verify(audit).record(eq("POST " + PATTERN), eq("recipient Ops team"), eq(false), eq(REFUSAL), any());
    }

    private void run(Runnable handler) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATTERN);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, PATTERN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes((HttpServletRequest) req));
            try {
                handler.run();
            } catch (BusinessException e) {
                ((MockHttpServletResponse) res).setStatus(e.getHttpStatus().value());
            } finally {
                RequestContextHolder.resetRequestAttributes();
            }
        });
    }

    private static void signIn() {
        QuviUserDetails principal = new QuviUserDetails(User.builder().userId("admin1").build(),
                Set.of(QuviRole.UNIVERSE_ADMIN));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
