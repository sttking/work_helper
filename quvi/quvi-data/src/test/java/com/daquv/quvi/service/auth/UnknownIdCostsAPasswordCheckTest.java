package com.daquv.quvi.service.auth;

import com.daquv.quvi.config.security.PBKDF2PasswordEncoder;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 없는 id 로 온 비밀번호 로그인도 비밀번호 검사 한 번을 돈다. 있는 id 만 PBKDF2 를 돌면 응답 시간으로 어느 id 가
 * 있는지 드러나, 실패를 id 마다 세어 멈추는 것이 숨기려던 것을 시간이 알려 준다.
 */
class UnknownIdCostsAPasswordCheckTest {

    @Test
    void aLoginForAnUnknownIdRunsOnePasswordCheck() {
        AtomicInteger checks = new AtomicInteger();
        PBKDF2PasswordEncoder encoder = new PBKDF2PasswordEncoder() {
            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                checks.incrementAndGet();
                return super.matches(rawPassword, encodedPassword);
            }
        };
        UserRepository users = mock(UserRepository.class);
        when(users.findLive(anyString())).thenReturn(Optional.empty());
        AuthService auth = new AuthService(users, encoder, mock(LoginAttemptGuard.class),
                mock(SecondFactorService.class), mock(SecondFactorTicket.class), new SystemExpiry(""), new PasswordLogin(true));
        LoginRequestDto request = new LoginRequestDto();
        request.setUserId("nobody");
        request.setPassword("guess");

        assertThatThrownBy(() -> auth.login(request)).isInstanceOf(BusinessException.class);
        assertThat(checks).hasValue(1);
    }
}
