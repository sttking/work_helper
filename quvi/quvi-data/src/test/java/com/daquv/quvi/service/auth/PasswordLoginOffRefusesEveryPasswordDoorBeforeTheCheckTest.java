package com.daquv.quvi.service.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.MapBindingResult;

import com.daquv.quvi.controller.SecondFactorController;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.dto.auth.SecondFactorRequests;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Purpose: invariant — 배포가 비밀번호 로그인을 끄면 사람이 비밀번호를 내미는 문(web 로그인·2차 인증 단계)은
 * 모두 맞는 비밀번호도 비밀번호를 보기 전에 같은 답으로 거절한다. 그 거절은 id 별
 * 실패 횟수에 들지 않고, 이미 멈춘 id 라도 멈춤보다 먼저 닫힌 문이라고 답한다.
 *
 * Rule: AR-I29, AR-I4b
 */
class PasswordLoginOffRefusesEveryPasswordDoorBeforeTheCheckTest {

    private static final String ID = "user1";
    private static final String RIGHT = "right-password";

    private final PasswordLogin off = new PasswordLogin(false);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    // 한 번 틀리면 멈추는 한도 — 거절이 셌다면 바로 드러난다.
    private final LoginAttemptGuard guard = new LoginAttemptGuard(1, 15, 5);

    @BeforeEach
    void setUp() {
        User user = User.builder().userId(ID).userPwd("stored").userNm("User One").build();
        when(users.findLive(ID)).thenReturn(Optional.of(user));
        when(encoder.matches(anyString(), anyString())).thenAnswer(i -> RIGHT.equals(i.getArgument(0)));
        when(encoder.encode(anyString())).thenReturn("encoded");
    }

    private static void assertOff(Throwable thrown) {
        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).getExceptionMessage()).isEqualTo(ExceptionMessage.PASSWORD_LOGIN_OFF);
    }

    @Test
    void theWebLoginRefusesTheRightPassword_uncounted_andBeforeThePause() {
        AuthService auth = new AuthService(users, encoder, guard, mock(SecondFactorService.class),
                mock(SecondFactorTicket.class), new SystemExpiry(""), off);

        for (String password : List.of(RIGHT, "wrong", RIGHT)) {
            LoginRequestDto request = new LoginRequestDto();
            request.setUserId(ID);
            request.setPassword(password);
            assertOff(catchThrowable(() -> auth.login(request)));
        }
        assertThat(guard.isPaused(ID)).isFalse();

        guard.recordFailure(ID);
        LoginRequestDto request = new LoginRequestDto();
        request.setUserId(ID);
        request.setPassword(RIGHT);
        assertOff(catchThrowable(() -> auth.login(request)));
    }

    @Test
    void aSecondFactorTicketFromBeforeTheSwitchDoesNotFinishAPasswordLogin() {
        SecondFactorTicket ticket = mock(SecondFactorTicket.class);
        when(ticket.requireUser(any(), any())).thenReturn(ID);
        SecondFactorController controller = new SecondFactorController(mock(SecondFactorService.class), ticket,
                mock(AuthService.class), mock(AuditLogService.class), mock(ApiKeyGuard.class), off);

        assertOff(catchThrowable(() -> controller.verify(new SecondFactorRequests.Verify("sf1.valid", "123456"),
                new MapBindingResult(Map.of(), "request"), mock(HttpServletRequest.class),
                mock(HttpServletResponse.class))));
    }
}
