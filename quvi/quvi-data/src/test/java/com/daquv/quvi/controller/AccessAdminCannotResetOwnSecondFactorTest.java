package com.daquv.quvi.controller;

import com.daquv.quvi.service.auth.PasswordLogin;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Access Admin 이 푸는 2차 인증은 다른 사람의 것뿐이다. 자기 것을 풀 수 있으면 현재 코드 없이 끄는 길이
 * 된다. 대소문자를 가리지 않는 collation 에서 자기 id 를 다른 표기로 적어도 같은 계정이라 거절된다.
 *
 * Rule: AR-I23
 */
class AccessAdminCannotResetOwnSecondFactorTest {

    private static final String STORED_ID = "admin";

    private final SecondFactorService secondFactorService = mock(SecondFactorService.class);
    private final AuthService authService = mock(AuthService.class);
    private final SecondFactorController controller = new SecondFactorController(
            secondFactorService, mock(SecondFactorTicket.class), authService, mock(AuditLogService.class),
            mock(ApiKeyGuard.class), new PasswordLogin(true));

    @BeforeEach
    void signedInAsAccessAdmin() {
        User me = User.builder().userId(STORED_ID).userPwd("").userNm(STORED_ID).build();
        User other = User.builder().userId("user1").userPwd("").userNm("user1").build();
        when(authService.requireExistingUser(anyString())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return Optional.of(me).filter(u -> u.getUserId().equalsIgnoreCase(id))
                    .or(() -> Optional.of(other).filter(u -> u.getUserId().equalsIgnoreCase(id)))
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        });
        UserFixtures.setAuthentication(me, Set.of(QuviRole.ACCESS_ADMIN));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void ownSecondFactorIsNotReset() {
        assertThatThrownBy(() -> controller.reset(STORED_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessage(ExceptionMessage.SELF_SECOND_FACTOR_RESET_NOT_ALLOWED.getMessage());
        verify(secondFactorService, never()).reset(anyString());
    }

    @Test
    void ownIdInAnotherCaseIsNotReset() {
        assertThatThrownBy(() -> controller.reset("ADMIN"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(ExceptionMessage.SELF_SECOND_FACTOR_RESET_NOT_ALLOWED.getMessage());
        verify(secondFactorService, never()).reset(anyString());
    }

    @Test
    void anotherPersonsSecondFactorIsReset() {
        controller.reset("user1");
        verify(secondFactorService).reset("user1");
    }
}
