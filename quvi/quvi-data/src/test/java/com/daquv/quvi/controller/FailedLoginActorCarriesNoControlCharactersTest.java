package com.daquv.quvi.controller;

import com.daquv.quvi.i18n.DeploymentUiLanguage;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.service.auth.SystemExpiry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.validation.BeanPropertyBindingResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29(#2525): 인증 전 로그인 요청의 자칭 id 에 실린 CR/LF 가 실패 로그인의 Audit Log
 * 행위자에 그대로 들어가 줄을 위조할 수 있었다.
 */
class FailedLoginActorCarriesNoControlCharactersTest {

    @Test
    void aClaimedIdWithLineBreaksIsRecordedWithoutThem() {
        AuthService authService = mock(AuthService.class);
        AuditLogService audit = mock(AuditLogService.class);
        when(authService.login(any())).thenThrow(new BusinessException(ExceptionMessage.INVALID_CREDENTIALS));
        AuthController controller = new AuthController(authService, audit, mock(UserService.class), null,
                new SystemExpiry(""), new DeploymentUiLanguage("ko"), null);

        LoginRequestDto body = new LoginRequestDto("kim\r\nFAKE line", "pw");
        assertThatThrownBy(() -> controller.login(body, new BeanPropertyBindingResult(body, "loginRequestDto"),
                mock(HttpServletRequest.class), mock(HttpServletResponse.class)))
                .isInstanceOf(BusinessException.class);

        ArgumentCaptor<String> actor = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(actor.capture(), eq(AuditLogService.ACTION_LOGIN), eq(AuditLogService.MEANS_PASSWORD),
                anyBoolean(), any(), any());
        assertThat(actor.getValue()).doesNotContain("\r", "\n").startsWith("kim");
    }
}
