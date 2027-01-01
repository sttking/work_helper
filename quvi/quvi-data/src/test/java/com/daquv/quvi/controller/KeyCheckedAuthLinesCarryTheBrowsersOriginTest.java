package com.daquv.quvi.controller;

import com.daquv.quvi.service.auth.PasswordLogin;
import com.daquv.quvi.i18n.DeploymentUiLanguage;
import com.daquv.quvi.dto.auth.LogoutRecordRequest;
import com.daquv.quvi.dto.auth.SecondFactorRequests;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.service.auth.SystemExpiry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.validation.BindingResult;
import org.springframework.validation.MapBindingResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 인증 필터가 열어 둔 경로에서 처리기가 key 를 확인해 선 줄(2차 인증을 마친 로그인, 스스로 가입, IdP 가
 * 부른 계정 생성)은 앞단이 실어 보낸 원 단말의 접속 IP 와 web 채널을 단다. key 가 없는 같은 요청은 소켓 값과 direct 채널이다.
 * 앞단이 원 단말의 주소를 싣지 못한 로그아웃(만료)은 앞단 자신의 주소를 달지 않고 출처가 비어 있다.
 *
 * Rule: AU-C7
 */
class KeyCheckedAuthLinesCarryTheBrowsersOriginTest {

    private static final BindingResult FORM_OK = new MapBindingResult(Map.of(), "request");

    private static final String USER_ID = "user1";
    private static final String BROWSER_IP = "203.0.113.7";
    private static final String WEB_QUVI_IP = "10.0.0.5";

    private final List<String> lines = new ArrayList<>();
    private final AuditLogService audit = mock(AuditLogService.class);
    private final ApiKeyGuard guard = mock(ApiKeyGuard.class);

    @BeforeEach
    void setUp() {
        doAnswer(inv -> lines.add(inv.getArgument(1) + " " + inv.getArgument(2) + " " + origin()))
                .when(audit).recordAs(anyString(), anyString(), any(), anyBoolean(), any(), any());
        when(guard.verify(anyString())).thenReturn(Optional.empty());
        when(guard.verify(eq("qak_valid"))).thenReturn(Optional.of(mock(ApiKey.class)));
    }

    @AfterEach
    void leaveNoRequestBehind() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void aLoginFinishedAtTheSecondFactorCarriesTheBrowsersAddress() {
        secondFactorController().verify(new SecondFactorRequests.Verify("t", "123456"), FORM_OK,
                fromWebQuvi("/api/auth/second-factor/verify", "Bearer qak_valid"), new MockHttpServletResponse());

        assertThat(lines).containsExactly("login password+totp " + BROWSER_IP + " web");
    }

    @Test
    void theSameLoginWithoutAKeyKeepsTheSocketAddress() {
        secondFactorController().verify(new SecondFactorRequests.Verify("t", "123456"), FORM_OK,
                fromWebQuvi("/api/auth/second-factor/verify", null), new MockHttpServletResponse());

        assertThat(lines).containsExactly("login password+totp " + WEB_QUVI_IP + " direct");
    }

    @Test
    void aLogoutTheFrontEndReportsWithNoBrowserAddressCarriesNoOrigin() {
        AuthController controller = new AuthController(mock(AuthService.class), audit, mock(UserService.class), guard,
                new SystemExpiry(""), new DeploymentUiLanguage("ko"), null);
        LogoutRecordRequest timeout = new LogoutRecordRequest(USER_ID, "timeout");
        LogoutRecordRequest byUser = new LogoutRecordRequest(USER_ID, "user");

        MockHttpServletRequest expired = fromWebQuvi("/api/auth/logout-record", "Bearer qak_valid");
        expired.removeHeader(AuditOrigin.HEADER_CLIENT_IP);
        controller.recordLogout("Bearer qak_valid", timeout, expired, new MockHttpServletResponse());
        controller.recordLogout("Bearer qak_valid", byUser,
                fromWebQuvi("/api/auth/logout-record", "Bearer qak_valid"), new MockHttpServletResponse());

        assertThat(lines).containsExactly("logout timeout null null", "logout user " + BROWSER_IP + " web");
    }

    private SecondFactorController secondFactorController() {
        SecondFactorTicket ticket = mock(SecondFactorTicket.class);
        when(ticket.requireUser(anyString(), any())).thenReturn(USER_ID);
        SecondFactorService secondFactorService = mock(SecondFactorService.class);
        when(secondFactorService.verifyLogin(USER_ID, "123456")).thenReturn(SecondFactorService.Passed.TOTP);
        AuthService authService = mock(AuthService.class);
        when(authService.getAuthenticatedUser(USER_ID)).thenReturn(User.builder().userId(USER_ID).build());
        return new SecondFactorController(secondFactorService, ticket, authService, audit, guard, new PasswordLogin(true));
    }

    private static MockHttpServletRequest fromWebQuvi(String path, String authorization) {
        MockHttpServletRequest request = fromWebQuvi(new MockHttpServletRequest("POST", path), authorization);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return request;
    }

    private static MockHttpServletRequest fromWebQuvi(MockHttpServletRequest request, String authorization) {
        request.setRemoteAddr(WEB_QUVI_IP);
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, BROWSER_IP);
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return request;
    }

    private static String origin() {
        AuditOrigin origin = AuditOrigin.current();
        return origin.clientIp() + " " + origin.channel();
    }
}
