package com.daquv.quvi.controller;

import com.daquv.quvi.i18n.DeploymentUiLanguage;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.dto.auth.LoginResponseDto;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.service.auth.SystemExpiry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.validation.BeanPropertyBindingResult;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 비밀번호만 통과해 2차 인증을 기다리는 로그인은 Audit Log 에 줄을 남기지 않는다(성공도 막힘도 아니다).
 *
 * Rule: AR-I23
 */
class PasswordStepBeforeTheSecondFactorLeavesNoLoginLineTest {

    private static final String USER_ID = "sf-user";

    private final AuthService authService = mock(AuthService.class);
    private final AuditLogService audit = mock(AuditLogService.class);

    @Test
    void passwordThatLeadsToTheSecondFactorLeavesNoLoginLine() {
        when(authService.login(any())).thenReturn(LoginResponseDto.builder()
                .user_id(USER_ID).secondFactor("VERIFY").challengeToken("sf1.x").build());
        HttpServletRequest http = mock(HttpServletRequest.class);
        AuthController controller = new AuthController(authService, audit, mock(UserService.class), null,
                new SystemExpiry(""), new DeploymentUiLanguage("ko"), null);

        LoginRequestDto body = new LoginRequestDto(USER_ID, "pw");
        controller.login(body, new BeanPropertyBindingResult(body, "loginRequestDto"), http, mock(HttpServletResponse.class));

        verifyNoInteractions(audit);
        verify(http, never()).getSession(anyBoolean());
    }
}
