package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.ops.DesktopLogs;

/**
 * boundary — the door the desktop app sends its log through takes lines only from a signed-in person, on this site's own
 * origin, and only as that person's own.
 *
 * Rule: SHL-C19
 */
class NativeAppLogControllerTest {

    private final LoginSessions sessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final DesktopLogs logs = mock(DesktopLogs.class);
    private final NativeAppLogController door = new NativeAppLogController(sessions, accounts,
            IssuerSettings.of("https://quring.example", "", Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofDays(30)),
            logs);

    NativeAppLogControllerTest() {
        when(sessions.peek("cookie")).thenReturn(Optional.of("user1"));
        when(accounts.usable("user1")).thenReturn(Optional.of(mock(Account.class)));
    }

    private int upload(String cookie, String origin, String user) {
        return door.upload(cookie, origin, new NativeAppLogController.Batch(user, "PC-1", List.of("a line")))
                .getStatusCode().value();
    }

    @Test
    void anyoneElseIsRefusedAndNothingIsKept() {
        assertThat(upload("other", "https://quring.example", "user1")).isEqualTo(401);
        assertThat(upload("cookie", "https://evil.example", "user1")).isEqualTo(403);
        assertThat(upload("cookie", "https://quring.example", "user2")).isEqualTo(409);

        verify(logs, never()).ingest(any(), any(), any());
    }

    @Test
    void theLinesAreKeptAsTheSignedInPersons() {
        assertThat(upload("cookie", "https://quring.example", "user1")).isEqualTo(200);

        verify(logs).ingest("user1", "PC-1", List.of("a line"));
    }
}
