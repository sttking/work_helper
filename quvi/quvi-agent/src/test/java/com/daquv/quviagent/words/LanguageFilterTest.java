package com.daquv.quviagent.words;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.settings.DeploymentLanguage;
import com.daquv.quviagent.settings.UserSettingService;

import jakarta.servlet.http.Cookie;

/**
 * invariant — a request is answered in the language of the person who sent it, by token or by login cookie, and in the
 * deployment's where neither says who that is.
 *
 * <p>Rule: UX-I18
 */
class LanguageFilterTest {

    private static final PersonKey ENGLISH = new PersonKey("user1");

    private final IdentityVerifier identity = mock(IdentityVerifier.class);
    private final LoginSessions logins = mock(LoginSessions.class);
    private final UserSettingService settings = mock(UserSettingService.class);
    private final StaticListableBeanFactory beans = new StaticListableBeanFactory();
    private final LanguageFilter filter = new LanguageFilter(beans.getBeanProvider(IdentityVerifier.class),
            beans.getBeanProvider(LoginSessions.class), new PersonLanguage(settings, new DeploymentLanguage("ko")));

    @BeforeEach
    void known() {
        when(settings.chosen(any())).thenReturn(Map.of());
        when(settings.chosen(ENGLISH)).thenReturn(Map.of(UserSettingService.LANGUAGE, "en"));
        when(identity.verify(any())).thenReturn(Optional.empty());
        when(identity.verify("Bearer good")).thenReturn(Optional.of(ENGLISH));
        when(logins.peek("good")).thenReturn(Optional.of("user1"));
        beans.addBean("identity", identity);
        beans.addBean("logins", logins);
    }

    @Test
    void the_token_or_the_login_cookie_says_whose_language_it_is() throws Exception {
        MockHttpServletRequest token = new MockHttpServletRequest();
        token.addHeader(HttpHeaders.AUTHORIZATION, "Bearer good");
        assertThat(spoken(token)).isEqualTo("en");

        MockHttpServletRequest cookie = new MockHttpServletRequest();
        cookie.setCookies(new Cookie("other", "x"), new Cookie(AuthCookies.LOGIN, "good"));
        assertThat(spoken(cookie)).isEqualTo("en");
    }

    @Test
    void nobody_known_and_a_check_that_fails_leave_the_deployments() throws Exception {
        assertThat(spoken(new MockHttpServletRequest())).isEqualTo("ko");
        when(identity.verify(any())).thenThrow(new IllegalStateException("down"));
        assertThat(spoken(new MockHttpServletRequest())).isEqualTo("ko");
    }

    private String spoken(MockHttpServletRequest request) throws Exception {
        AtomicReference<String> language = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(), (q, s) -> language.set(Words.language()));
        return language.get();
    }
}
