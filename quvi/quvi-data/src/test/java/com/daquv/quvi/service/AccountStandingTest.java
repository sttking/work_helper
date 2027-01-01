package com.daquv.quvi.service;

import java.util.function.Consumer;
import com.daquv.quvi.fixture.AccountRows;
import com.daquv.quvi.service.user.UserRoleService;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.config.security.SessionUser;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.auth.AuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 만료가 지났거나 회수된 계정은 비밀번호가 맞아도 어느 문으로도 들어오지 못하고, 열려 있던 연결도 다음
 * 호출에서 신원을 잃는다. 회수는 지우지 않아 복구하면 그대로 다시 들어온다. 그 상태는 비밀번호가 맞은 뒤에만
 * 드러난다.
 *
 * Rule: AR-I24
 */
class AccountStandingTest extends BaseIntegrationTest {

    private static final String GUEST = "as-guest";
    private static final String PASSWORD = "guest-password-1";

    @Autowired private UserRoleService userRoleService;
    @Autowired private AuthService authService;
    @Autowired private SessionAuthenticationStrategy sessionStrategy;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @BeforeEach
    void aGuest() {
        userRepository.save(User.builder().userId(GUEST).userPwd(UserFixtures.encodedPassword(passwordEncoder, PASSWORD)).userNm(GUEST).build());
        UserFixtures.grant(userRoleRepository, GUEST, Set.of(QuviRole.SL_EDITOR, QuviRole.AUDITOR));
        userRoleRepository.flush();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aRevokedAccountGetsInNowhereUntilRestored() {
        MockHttpServletRequest openSession = sessionOf(GUEST);

        stand(g -> AccountRows.revokeAt(g, LocalDateTime.now()));

        assertStoppedEverywhere(openSession);
        assertThat(userRoleService.rolesOfUserId(GUEST))
                .as("회수는 지우지 않는다 — 역할이 그대로 남는다")
                .containsExactlyInAnyOrder(QuviRole.SL_EDITOR, QuviRole.AUDITOR);

        stand(g -> AccountRows.revokeAt(g, null));

        assertThat(userRoleService.authenticationOf(GUEST)).isPresent();
        assertThat(sessionStrategy.authenticate(openSession)).isNotNull();
        assertThatCode(() -> authService.login(login(PASSWORD))).doesNotThrowAnyException();
    }

    @Test
    void anAccountPastItsExpiryGetsInNowhereUntilTheExpiryIsLifted() {
        MockHttpServletRequest openSession = sessionOf(GUEST);
        stand(g -> AccountRows.expireAt(g, LocalDateTime.now().plusDays(1)));
        assertThat(userRoleService.authenticationOf(GUEST)).as("만료 전에는 들어온다").isPresent();

        stand(g -> AccountRows.expireAt(g, LocalDateTime.now().minusMinutes(1)));

        assertStoppedEverywhere(openSession);

        stand(g -> AccountRows.expireAt(g, null));

        assertThat(userRoleService.authenticationOf(GUEST)).isPresent();
    }

    @Test
    void aWrongPasswordOnAStoppedAccountGetsTheAnswerAnyWrongPasswordGets() {
        stand(g -> AccountRows.revokeAt(g, LocalDateTime.now()));

        assertThatThrownBy(() -> authService.login(login("not-the-password")))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getMessage()).isEqualTo(ExceptionMessage.INVALID_CREDENTIALS.getMessage()));
    }

    private void stand(Consumer<User> change) {
        User guest = userRepository.findLive(GUEST).orElseThrow();
        change.accept(guest);
        userRepository.saveAndFlush(guest);
    }

    private void assertStoppedEverywhere(MockHttpServletRequest openSession) {
        assertThat(userRoleService.authenticationOf(GUEST)).as("매 호출 신원을 다시 읽는 연결").isEmpty();
        assertThat(sessionStrategy.authenticate(openSession)).as("열려 있던 웹 session").isNull();
        assertThatThrownBy(() -> authService.login(login(PASSWORD)))
                .as("비밀번호가 맞는 로그인")
                .hasMessage(ExceptionMessage.ACCOUNT_UNAVAILABLE.getMessage());
        assertThatThrownBy(() -> authService.getAuthenticatedUser(GUEST))
                .as("2차 인증을 끝내는 자리")
                .hasMessage(ExceptionMessage.ACCOUNT_UNAVAILABLE.getMessage());
    }

    private MockHttpServletRequest sessionOf(String userId) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/anything");
        request.getSession(true).setAttribute(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE,
                signedIn(userId));
        return request;
    }

    private static LoginRequestDto login(String password) {
        LoginRequestDto dto = new LoginRequestDto();
        dto.setUserId(GUEST);
        dto.setPassword(password);
        return dto;
    }

    // 로그인 session 은 설 때 그 사람 행의 비밀번호 변경 시각을 쥔다.
    private SessionUser signedIn(String userId) {
        User row = userRepository.findLive(userId).orElseThrow();
        return new SessionUser(row.getUserId(), row.getPasswordChangedAt());
    }
}
