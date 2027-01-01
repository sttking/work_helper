package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;

import static com.daquv.quvi.config.security.SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 로그인이 끝나 신원을 session 에 실을 때, 요청이 이미 들고 온 session 의 id 는 바뀐다. 로그인 전에 남이 심은
 * session id 가 로그인 뒤에도 통하면 그 id 를 쥔 쪽이 방금 로그인한 사람으로 서기 때문이다.
 */
class SessionLoginRotatesTheSessionIdTest {

    @Test
    void anExistingSessionGetsANewIdBeforeTheIdentityIsStored() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpSession planted = new MockHttpSession();
        request.setSession(planted);
        String before = planted.getId();

        User user = User.builder().userId("u1").userNm("u1").build();
        SessionAuthenticationStrategy.establish(request, user);

        assertThat(request.getSession(false).getId()).isNotEqualTo(before);
        assertThat(request.getSession(false).getAttribute(SESSION_USER_ATTRIBUTE))
                .isEqualTo(new SessionUser("u1", user.getPasswordChangedAt()));
    }

    @Test
    void aRequestWithoutASessionGetsOne() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        User user = User.builder().userId("u1").userNm("u1").build();
        SessionAuthenticationStrategy.establish(request, user);

        assertThat(request.getSession(false)).isNotNull();
        assertThat(request.getSession(false).getAttribute(SESSION_USER_ATTRIBUTE))
                .isEqualTo(new SessionUser("u1", user.getPasswordChangedAt()));
    }
}
