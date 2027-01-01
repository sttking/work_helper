package com.daquv.quvi.controller;

import com.daquv.quvi.service.auth.PasswordLogin;
import com.daquv.quvi.dto.auth.SecondFactorRequests;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.validation.BindingResult;
import org.springframework.validation.MapBindingResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 비밀번호와 코드 사이에 만료·회수된 계정은 코드가 맞아도 2차 인증 끝에서 막히고, 그 거절은 틀린 코드와
 * 같이 막힌 로그인으로 Audit Log 에 남는다.
 *
 * Rule: AR-I24
 */
class SecondFactorStoppedAccountAuditTest {

    private static final BindingResult FORM_OK = new MapBindingResult(Map.of(), "request");

    private static final String USER_ID = "sf-stopped";

    private final SecondFactorService secondFactorService = mock(SecondFactorService.class);
    private final SecondFactorTicket ticket = mock(SecondFactorTicket.class);
    private final AuthService authService = mock(AuthService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final SecondFactorController controller =
            new SecondFactorController(secondFactorService, ticket, authService, audit, mock(ApiKeyGuard.class),
                    new PasswordLogin(true));

    @BeforeEach
    void accountStoppedAfterThePassword() {
        when(ticket.requireUser(anyString(), any())).thenReturn(USER_ID);
        when(authService.getAuthenticatedUser(USER_ID))
                .thenThrow(new BusinessException(ExceptionMessage.ACCOUNT_UNAVAILABLE));
    }

    @Test
    void stoppedAccountPassingTheCodeIsRecordedAsABlockedLogin() {
        when(secondFactorService.verifyLogin(USER_ID, "123456")).thenReturn(SecondFactorService.Passed.TOTP);

        assertThatThrownBy(() -> controller.verify(new SecondFactorRequests.Verify("t", "123456"), FORM_OK,
                mock(HttpServletRequest.class), mock(HttpServletResponse.class)))
                .isInstanceOf(BusinessException.class);

        verifyBlockedLoginRecorded();
    }

    @Test
    void stoppedAccountFinishingEnrollmentIsRecordedAsABlockedLogin() {
        when(secondFactorService.confirmEnrollment(USER_ID, "123456")).thenReturn(List.of("AAAAA-BBBBB"));

        assertThatThrownBy(() -> controller.confirmForLogin(new SecondFactorRequests.Verify("t", "123456"), FORM_OK,
                mock(HttpServletRequest.class), mock(HttpServletResponse.class)))
                .isInstanceOf(BusinessException.class);

        verifyBlockedLoginRecorded();
    }

    private void verifyBlockedLoginRecorded() {
        verify(audit).recordAs(eq(USER_ID), eq(AuditLogService.ACTION_LOGIN), eq(AuditLogService.MEANS_SECOND_FACTOR),
                eq(false), eq(ExceptionMessage.ACCOUNT_UNAVAILABLE.getMessage()), isNull());
    }
}
