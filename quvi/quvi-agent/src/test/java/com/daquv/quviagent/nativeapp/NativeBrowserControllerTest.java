package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.NativeApi.BrowserInfo;

/**
 * invariant — an installed app that asks here whether its person is signed in is told yes for a live sign-in and 401 for none: without
 * that answer it never opens its link to the server.
 *
 * Rule: SHL-A3
 */
class NativeBrowserControllerTest {

    private final LoginSessions sessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final NativeBrowserController controller = new NativeBrowserController(sessions, accounts);

    NativeBrowserControllerTest() {
        when(sessions.peek("cookie")).thenReturn(Optional.of("user1"));
        when(accounts.usable("user1")).thenReturn(Optional.of(mock(Account.class)));
    }

    @Test
    void aLiveSignInIsAnsweredYesAndTheAnswerIsNotCached() {
        ResponseEntity<?> r = controller.read("cookie");

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody()).isEqualTo(new BrowserInfo(true));
        assertThat(r.getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    @Test
    void noLiveSignInIs401() {
        assertThat(controller.read(null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.read("ended").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
