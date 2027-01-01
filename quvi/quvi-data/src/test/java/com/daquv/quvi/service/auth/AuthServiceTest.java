package com.daquv.quvi.service.auth;

import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.dto.auth.LoginResponseDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static com.daquv.quvi.fixture.TestConstants.*;

import java.time.format.DateTimeParseException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Purpose: invariant — 로그인은 시스템 만료와 멈춘 id 를 비밀번호 확인 전에 거절하고, 없는 id 와 틀린 비밀번호를
 *          같은 {@code INVALID_CREDENTIALS} 로 답하며, 비밀번호가 맞아도 2차 인증이 남은 계정에는 로그인 대신
 *          증표만 돌려준다.
 *
 * Rule: AR-I4b, AR-I23
 */
@ExtendWith(MockitoExtension.class)
public class AuthServiceTest {

    @Mock
    private UserRepository quviUserRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private LoginAttemptGuard loginAttemptGuard;

    @Mock
    private SecondFactorService secondFactorService;

    @Mock
    private SecondFactorTicket secondFactorTicket;

    private AuthService authService;

    private User testUser;
    private LoginRequestDto loginRequest;

    @BeforeEach
    public void setUp() {
        testUser = User.builder()
                .userId(USER_ID)
                .userPwd(ENCODED_PASSWORD)
                .userNm(USER_NAME)
                .build();

        loginRequest = new LoginRequestDto();
        loginRequest.setUserId(USER_ID);
        loginRequest.setPassword("password123");

        authService = withExpiry("");
        lenient().when(secondFactorService.requirementFor(any())).thenReturn(SecondFactorService.Requirement.NONE);
    }

    private AuthService withExpiry(String systemExpireDate) {
        return new AuthService(quviUserRepository, passwordEncoder, loginAttemptGuard, secondFactorService,
                secondFactorTicket, new SystemExpiry(systemExpireDate), new PasswordLogin(true));
    }

    @Test
    public void testLogin_SecondFactorRequired_HandsBackChallengeInsteadOfLogin() {
        when(quviUserRepository.findLive(USER_ID)).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", ENCODED_PASSWORD)).thenReturn(true);
        when(secondFactorService.requirementFor(testUser)).thenReturn(SecondFactorService.Requirement.VERIFY);
        when(secondFactorTicket.issue(USER_ID, SecondFactorTicket.Purpose.VERIFY)).thenReturn("sf1.ticket");

        var response = authService.login(loginRequest);

        assertThat(response.getSecondFactor()).isEqualTo("VERIFY");
        assertThat(response.getChallengeToken()).isEqualTo("sf1.ticket");
    }

    @Test
    public void testLogin_SecondFactorNotRequired_CarriesNoChallenge() {
        when(quviUserRepository.findLive(USER_ID)).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", ENCODED_PASSWORD)).thenReturn(true);

        var response = authService.login(loginRequest);

        assertThat(response.getSecondFactor()).isNull();
        assertThat(response.getChallengeToken()).isNull();
    }

    @Test
    public void testLogin_Success() {
        // Given
        when(quviUserRepository.findLive(USER_ID)).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", testUser.getUserPwd())).thenReturn(true);

        // When
        LoginResponseDto result = authService.login(loginRequest);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getUser_id()).isEqualTo(USER_ID);
    }

    @Test
    public void testLogin_UserNotFound_ThrowsException() {
        // Given
        when(quviUserRepository.findLive(USER_ID)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> authService.login(loginRequest))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_CREDENTIALS));
    }

    @Test
    public void testLogin_InvalidPassword_ThrowsException() {
        // Given
        when(quviUserRepository.findLive(USER_ID)).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", testUser.getUserPwd())).thenReturn(false);

        // When & Then
        assertThatThrownBy(() -> authService.login(loginRequest))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_CREDENTIALS));
    }

    @Test
    public void testLogin_SystemExpired_ThrowsException() {
        // Given
        authService = withExpiry("20200101"); // 과거 날짜

        // When & Then
        assertThatThrownBy(() -> authService.login(loginRequest))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("시스템이 사용 기한이 만료되었습니다");

        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    public void testLogin_SystemNotExpired_Success() {
        // Given
        authService = withExpiry("29991231"); // 미래 날짜
        when(quviUserRepository.findLive(USER_ID)).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches("password123", testUser.getUserPwd())).thenReturn(true);

        // When
        LoginResponseDto result = authService.login(loginRequest);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getUser_id()).isEqualTo(USER_ID);
    }

    @Test
    public void testLogin_InvalidExpireDateFormat_ThrowsException() {
        // Given
        authService = withExpiry("invalid-date");

        // When & Then
        assertThatThrownBy(() -> authService.login(loginRequest))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("시스템 설정 오류가 발생했습니다")
                .hasCauseInstanceOf(DateTimeParseException.class);
    }


    @Test
    public void testLogin_RepeatedFailures_PauseTheIdBeforeThePasswordIsChecked() {
        ReflectionTestUtils.setField(authService, "loginAttemptGuard", new LoginAttemptGuard(2, 15, 5));
        when(quviUserRepository.findLive(USER_ID)).thenReturn(Optional.of(testUser));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.login(loginRequest)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> authService.login(loginRequest)).isInstanceOf(BusinessException.class);
        clearInvocations(passwordEncoder, quviUserRepository);

        // 멈춘 뒤에는 맞는 비밀번호여도 비밀번호 확인까지 가지 않는다.
        assertThatThrownBy(() -> authService.login(loginRequest))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getHttpStatus().value()).isEqualTo(429));
        verifyNoInteractions(passwordEncoder, quviUserRepository);
    }
}
