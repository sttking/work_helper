package com.daquv.quvi.config.security;

import java.time.LocalDateTime;
import com.daquv.quvi.fixture.AccountRows;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 로그인 session 은 설 때의 비밀번호 변경 시각을 쥐고, 저장소의 값이 그와 다르면 신원을 세우지 않는다. 본인이 바꾼
 * session 은 새 값을 받아 그대로 선다.
 *
 * Rule: AR-I21
 */
class SessionEndsWhenThePasswordChangesTest {

    private final User stored = User.builder().userId("u1").userNm("u1").userPwd("old").build();
    private final UserRoleService roles = mock(UserRoleService.class);
    private final SessionAuthenticationStrategy strategy = new SessionAuthenticationStrategy(roles);

    SessionEndsWhenThePasswordChangesTest() {
        when(roles.authenticationOf(any())).thenAnswer(inv -> {
            QuviUserDetails details = new QuviUserDetails(stored, Set.of());
            return Optional.of(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        });
    }

    @AfterEach
    void clearRequestAttributes() {
        RequestAttributeContext.clear();
    }

    private MockHttpServletRequest signedIn() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/users/me");
        SessionAuthenticationStrategy.establish(request, stored);
        return request;
    }

    @Test
    void aSessionFromBeforeAResetNoLongerAuthenticates() {
        MockHttpServletRequest before = signedIn();
        assertThat(strategy.authenticate(before)).isNotNull();

        AccountRows.issuePassword(stored, "issued", LocalDateTime.now().plusSeconds(1));

        assertThat(strategy.authenticate(before)).isNull();
    }

    @Test
    void theOwnChangeKeepsItsSessionWhileAnotherSessionEnds() {
        MockHttpServletRequest mine = signedIn();
        MockHttpServletRequest other = signedIn();

        AccountRows.changePassword(stored, "chosen", LocalDateTime.now().plusSeconds(1));
        SessionAuthenticationStrategy.restamp(mine, stored);

        assertThat(strategy.authenticate(mine)).isNotNull();
        assertThat(strategy.authenticate(other)).isNull();
    }
}
