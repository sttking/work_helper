package com.daquv.quvi.service.auth;

import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.controller.AuthController;
import com.daquv.quvi.i18n.DeploymentUiLanguage;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.user.DeletedUserIdService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.user.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — 배포의 사용 기한이 지나면 quvi-data 가 사람을 세우는 어느 문으로도 들어오지 못한다: 비밀번호 로그인,
 * 앞단의 문(링크 진입·앞단 인증·UI 점검)이 묻는 기한 조회, MCP access token(QUVI 발급·외부
 * 발급자). 한 문이 빠지면 기한이 지난 배포에 그 문으로는 계속 들어온다. quvi-data 자신이 낸 token 만 재지 않는다 — 이미 web 로그인을
 * 지난 사람의 chat 이 쓰는 것이다. 새 문을 내면 여기에 한 줄을 더한다.
 */
class EveryDoorMeetsTheSystemExpiryTest {

    private static final SystemExpiry EXPIRED = new SystemExpiry("20200101");
    private static final String KEY = "qak_valid";
    private static final String OUR_TOKEN = "qvo.token";
    private static final String EXTERNAL_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln";

    @AfterEach
    void clear() {
        RequestAttributeContext.clear();
    }

    @Test
    void passwordLogin() {
        AuthService auth = new AuthService(mock(UserRepository.class), mock(PasswordEncoder.class),
                mock(LoginAttemptGuard.class), mock(SecondFactorService.class), mock(SecondFactorTicket.class), EXPIRED,
                new PasswordLogin(true));
        LoginRequestDto request = new LoginRequestDto();
        request.setUserId("user1");
        request.setPassword("pw");

        assertThatThrownBy(() -> auth.login(request)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.SYSTEM_EXPIRED));
    }

    /** 링크 진입·앞단 인증·UI 점검은 web_quvi 의 문이다 — 날짜를 모르는 그 문들은 이 답으로 세우지 않는다. */
    @Test
    void theFrontDoorsQuestionIsAnsweredExpired() throws Exception {
        authEndpoints(mock(UserService.class), EXPIRED)
                .perform(get("/api/auth/system-expiry").header("Authorization", "Bearer " + KEY))
                .andExpect(status().isForbidden());
        authEndpoints(mock(UserService.class), new SystemExpiry(""))
                .perform(get("/api/auth/system-expiry").header("Authorization", "Bearer " + KEY))
                .andExpect(status().isOk());
        authEndpoints(mock(UserService.class), new SystemExpiry(""))
                .perform(get("/api/auth/system-expiry"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void accessTokenIssuedByQuvi() {
        McpOAuthServer server = mock(McpOAuthServer.class);
        when(server.verifyAccess(eq(OUR_TOKEN), any())).thenReturn(Optional.of(new McpOAuthServer.Access("user1", null)));
        MockHttpServletRequest request = mcpCall(OUR_TOKEN);

        assertThat(tokenStrategy(server, mock(McpExternalIssuer.class))
                .authenticate(request)).isNull();
        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isEqualTo(Boolean.TRUE);
        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_REFUSED_USER)).isEqualTo("user1");
    }

    @Test
    void accessTokenOfAnExternalIssuer() {
        McpExternalIssuer external = mock(McpExternalIssuer.class);
        when(external.enabled()).thenReturn(true);
        when(external.verify(EXTERNAL_TOKEN, McpSurface.DATA))
                .thenReturn(Optional.of(new McpExternalIssuer.Access("user1@example.com", "User One", null)));
        MockHttpServletRequest request = mcpCall(EXTERNAL_TOKEN);

        assertThat(tokenStrategy(mock(McpOAuthServer.class), external).authenticate(request)).isNull();
        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void quvisOwnTokenIsNotMeasured() {
        McpOAuthServer server = mock(McpOAuthServer.class);
        when(server.verifyAccess(eq(OUR_TOKEN), any()))
                .thenReturn(Optional.of(new McpOAuthServer.Access("user1", null, true)));

        assertThat(tokenStrategy(server, mock(McpExternalIssuer.class))
                .authenticate(mcpCall(OUR_TOKEN))).isNotNull();
    }

    private static MockMvc authEndpoints(UserService users, SystemExpiry expiry) {
        ApiKeyGuard guard = mock(ApiKeyGuard.class);
        when(guard.verify(anyString())).thenReturn(Optional.empty());
        when(guard.verify(eq(KEY))).thenReturn(Optional.of(mock(ApiKey.class)));
        return MockMvcBuilders.standaloneSetup(new AuthController(mock(AuthService.class), mock(AuditLogService.class),
                        users, guard, expiry, new DeploymentUiLanguage("ko"), null))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @SuppressWarnings("unchecked")
    private static McpOAuthAuthenticationStrategy tokenStrategy(McpOAuthServer server, McpExternalIssuer external) {
        UserRoleService roles = mock(UserRoleService.class);
        // 기한만 아니면 설 사람이다 — 막힌 까닭이 기한 말고는 없게 한다.
        when(roles.authenticationOf(anyString()))
                .thenAnswer(inv -> Optional.of(new UsernamePasswordAuthenticationToken(inv.getArgument(0), null, List.of())));
        ObjectProvider<UniverseAssignmentService> universeProvider = mock(ObjectProvider.class);
        when(universeProvider.getObject()).thenReturn(mock(UniverseAssignmentService.class));
        return new McpOAuthAuthenticationStrategy(server, external, mock(McpSessionStore.class), roles,
                mock(DeletedUserIdService.class), mock(AttributeMappingService.class), EXPIRED, universeProvider);
    }

    private static MockHttpServletRequest mcpCall(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/mcp/data");
        // 표면 판정(AntPathRequestMatcher)은 servlet path 를 읽는다.
        request.setServletPath("/mcp/data");
        request.addHeader("Authorization", "Bearer " + token);
        return request;
    }
}
