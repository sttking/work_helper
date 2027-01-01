package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.NativeApi.LoginCode;
import com.daquv.quviagent.contract.NativeApi.LoginCodeRequest;
import com.daquv.quviagent.contract.NativeApi.SessionRequest;

import jakarta.servlet.http.Cookie;

/**
 * invariant — a code is made only for a live sign-in session and a valid challenge, never for an access token alone; the app's session is handed over only to a
 * call from this site's own origin or from no page at all, and arrives as the sign-in cookie of the browser's own sign-in.
 *
 * Rule: SHL-C7
 */
class NativeLoginControllerTest {

    private static final String CHALLENGE = "A".repeat(43);

    private final LoginSessions sessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final NativeLogin login = mock(NativeLogin.class);
    private final NativeLoginController controller = new NativeLoginController(
            sessions, accounts, login,
            IssuerSettings.of("https://quring.example/", "", Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofDays(30)),
            true);

    NativeLoginControllerTest() {
        when(sessions.resolve(any())).thenReturn(Optional.empty());
        when(sessions.resolve("live")).thenReturn(Optional.of("user1"));
        when(sessions.resolve("stopped")).thenReturn(Optional.of("user2"));
        when(accounts.usable(any())).thenReturn(Optional.empty());
        when(accounts.usable("user1")).thenReturn(Optional.of(mock(Account.class)));
        when(sessions.liveSessionOf("live", "user1")).thenReturn(Optional.of("sid-1"));
        when(login.mint("user1", "sid-1", CHALLENGE)).thenReturn("qnl.code");
    }

    @Test
    void aCodeIsMadeOnlyForASignedInPersonAndAValidChallenge() {
        assertThat(controller.code(withCookie("ended"), new LoginCodeRequest(CHALLENGE)).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.code(withCookie("stopped"), new LoginCodeRequest(CHALLENGE)).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.code(withCookie("live"), new LoginCodeRequest("short")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<?> ok = controller.code(withCookie("live"), new LoginCodeRequest(CHALLENGE));

        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((LoginCode) ok.getBody()).code()).isEqualTo("qnl.code");
        assertThat(ok.getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    @Test
    void anAccessTokenWithoutTheSignInSessionGetsNoCode() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer a.valid.token");

        assertThat(controller.code(request, new LoginCodeRequest(CHALLENGE)).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(login, never()).mint(any(), any(), any());
    }

    private static MockHttpServletRequest withCookie(String session) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthCookies.LOGIN, session));
        return request;
    }

    @Test
    void anotherSitesPageCannotTradeACodeHere() {
        ResponseEntity<?> r = controller.session("https://evil.example", new SessionRequest("c", "v"));

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(login, never()).redeem(any(), any());
        verify(login).refuseCrossOrigin("c");
    }

    @Test
    void theAppsOwnCallGetsTheSignInCookieAndNothingInTheBody() {
        when(login.redeem("c", "v")).thenReturn(Optional.of("session-cookie"));

        for (String origin : new String[] {"https://quring.example", null}) {
            ResponseEntity<?> r = controller.session(origin, new SessionRequest("c", "v"));

            assertThat(r.getStatusCode()).as(String.valueOf(origin)).isEqualTo(HttpStatus.OK);
            assertThat(r.getHeaders().getFirst("Set-Cookie")).contains("quvi_login=session-cookie").contains("HttpOnly").contains("Path=/api");
            assertThat(r.getBody().toString()).doesNotContain("session-cookie");
        }
    }

    @Test
    void aCodeThatIsNotAcceptedIsOneAnswerWhateverTheReason() {
        when(login.redeem("c", "v")).thenReturn(Optional.empty());

        ResponseEntity<?> r = controller.session(null, new SessionRequest("c", "v"));

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(r.getHeaders().getFirst("Set-Cookie")).isNull();
        assertThat(((ErrorEnvelope) r.getBody()).code()).isEqualTo("native.codeRefused");
    }
}
