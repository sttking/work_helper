package com.daquv.quvi.controller;

import com.daquv.quvi.service.auth.PasswordLogin;
import com.daquv.quvi.i18n.DeploymentUiLanguage;
import com.daquv.quvi.dto.auth.LoginRecordRequest;
import com.daquv.quvi.dto.auth.LoginSessionEndRequest;
import com.daquv.quvi.dto.auth.LoginSessionOpenRequest;
import com.daquv.quvi.dto.auth.LogoutRecordRequest;
import com.daquv.quvi.dto.auth.SecondFactorRequests;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.service.auth.SystemExpiry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.validation.BindingResult;
import org.springframework.validation.MapBindingResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 공통 입구가 남기지 않는 자기 기록 경로에서, 자기 기록에 닿기 전에 막힌 요청도 막힌 줄로 남는다. 남이 로그인
 * 줄을 써 넣으려다 키에서 막힌 시도가 표 어디에도 없으면 "여기 없으면 안 일어난 것"이 깨진다.
 */
class SelfRecordingPathRefusalIsRecordedTest {

    private static final BindingResult FORM_OK = new MapBindingResult(Map.of(), "request");

    @Test
    void aLoginOrLogoutReportWithoutAValidKeyLeavesABlockedLine() {
        List<String> lines = new ArrayList<>();
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(inv -> lines.add(inv.getArgument(0) + " " + inv.getArgument(1) + " allowed=" + inv.getArgument(3)))
                .when(audit).recordAs(anyString(), anyString(), anyString(), anyBoolean(), any(), any());
        ApiKeyGuard guard = mock(ApiKeyGuard.class);
        when(guard.verify(any())).thenReturn(Optional.empty());
        AuthController controller = controllerWith(audit, guard);

        assertThatThrownBy(() -> controller.recordLogin("Bearer forged",
                new LoginRecordRequest("kim", "oidc", true, null), new MockHttpServletRequest(), new MockHttpServletResponse()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.recordLogout(null,
                new LogoutRecordRequest("kim", "user"), new MockHttpServletRequest(), new MockHttpServletResponse()))
                .isInstanceOf(BusinessException.class);

        assertThat(lines).containsExactly("kim login allowed=false", "kim logout allowed=false");
    }

    @Test
    void aSecondFactorStepWithAnInvalidTicketLeavesABlockedLine() {
        List<String> lines = new ArrayList<>();
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(inv -> lines.add(inv.getArgument(0) + " " + inv.getArgument(1) + " allowed=" + inv.getArgument(2)))
                .when(audit).record(anyString(), anyString(), anyBoolean(), any(), any());
        SecondFactorTicket ticket = mock(SecondFactorTicket.class);
        when(ticket.requireUser(any(), any()))
                .thenThrow(new BusinessException(ExceptionMessage.SECOND_FACTOR_TICKET_INVALID));
        SecondFactorController controller = new SecondFactorController(
                mock(SecondFactorService.class), ticket, mock(AuthService.class), audit, mock(ApiKeyGuard.class),
                new PasswordLogin(true));

        assertThatThrownBy(() -> controller.verify(new SecondFactorRequests.Verify("sf1.forged", "123456"), FORM_OK,
                mock(HttpServletRequest.class), mock(HttpServletResponse.class))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.beginForLogin(new SecondFactorRequests.Challenge("sf1.expired"), FORM_OK,
                mock(HttpServletRequest.class), mock(HttpServletResponse.class)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.confirmForLogin(
                new SecondFactorRequests.Verify("sf1.forged", "123456"), FORM_OK,
                mock(HttpServletRequest.class), mock(HttpServletResponse.class))).isInstanceOf(BusinessException.class);

        assertThat(lines).containsExactly(
                "login second-factor allowed=false",
                "login second-factor allowed=false",
                "login second-factor allowed=false");
    }

    @Test
    void aLoginSessionCallWithoutAValidKeyLeavesABlockedLine() {
        List<String> lines = new ArrayList<>();
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(inv -> lines.add(inv.getArgument(0) + " " + inv.getArgument(1) + " " + inv.getArgument(2)
                + " allowed=" + inv.getArgument(3)))
                .when(audit).recordAs(anyString(), anyString(), anyString(), anyBoolean(), any(), any());
        ApiKeyGuard guard = mock(ApiKeyGuard.class);
        when(guard.verify(any())).thenReturn(Optional.empty());
        AuthController controller = controllerWith(audit, guard);

        assertThatThrownBy(() -> controller.openLoginSession("Bearer forged",
                new LoginSessionOpenRequest("kim", 600, null), new MockHttpServletRequest(), new MockHttpServletResponse()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.endLoginSession(null,
                new LoginSessionEndRequest("ls-1", "kim", null), new MockHttpServletRequest(), new MockHttpServletResponse()))
                .isInstanceOf(BusinessException.class);

        assertThat(lines).containsExactly("kim login login-session allowed=false", "kim logout login-session allowed=false");
    }

    private static AuthController controllerWith(AuditLogService audit, ApiKeyGuard guard) {
        return new AuthController(mock(AuthService.class), audit, mock(UserService.class), guard,
                new SystemExpiry(""), new DeploymentUiLanguage("ko"), null);
    }
}
