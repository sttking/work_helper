package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.config.security.SessionUser;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.dto.auth.LoginResponseDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.BeanPropertyBindingResult;

import static com.daquv.quvi.fixture.TestConstants.*;


import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Purpose: refactor-safety — `AuthController.login` 의 local 분기 잠금: session 생성 후
 *          `SESSION_USER_ATTRIBUTE` key 로 *SessionUser* (id 뿐 — 엔티티도 response DTO 도 아니다) 를 저장한다.
 *          attribute key 가 `SessionAuthenticationStrategy` 상수와 일치하지 않으면 session
 *          인증 chain (`SessionAuthenticationFilter` → request 마다 attribute lookup) 이
 *          silent break.
 *          순수 delegation / exception bubble-up 테스트는 framework default 라 노이즈로 삭제.
 */
@ExtendWith(MockitoExtension.class)
public class AuthControllerTest {

    @Mock
    private AuthService authService;

    @Mock
    private HttpServletRequest httpServletRequest;

    @Mock
    private HttpSession httpSession;

    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private AuthController authController;

    private User testUser;

    @BeforeEach
    public void setUp() {
        testUser = UserFixtures.createAdminUser();
    }

    @AfterEach
    public void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ---- login ----

    @Test
    public void testLogin_ValidCredentials_ReturnsOkWithLoginResponse() {
        // Given
        LoginRequestDto loginRequest = new LoginRequestDto(USER_ID, "password123");
        LoginResponseDto loginResponse = LoginResponseDto.builder()
                .user_id(USER_ID)
                .build();

        when(authService.login(any(LoginRequestDto.class))).thenReturn(loginResponse);
        when(authService.getAuthenticatedUser(USER_ID)).thenReturn(testUser);
        when(httpServletRequest.getSession(false)).thenReturn(null);
        when(httpServletRequest.getSession(true)).thenReturn(httpSession);

        // When
        ResponseEntity<LoginResponseDto> result = authController.login(loginRequest,
                new BeanPropertyBindingResult(loginRequest, "loginRequestDto"), httpServletRequest, new MockHttpServletResponse());

        // Then
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).isNotNull();
        assertThat(result.getBody().getUser_id()).isEqualTo(USER_ID);
        verify(httpSession).setAttribute(eq(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE), eq(new SessionUser(USER_ID, testUser.getPasswordChangedAt())));
    }

}
