package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — reading a login session without a person's input (the desktop app's update check) names the person while the
 * session is live and never moves the idle clock that a person's own requests move.
 *
 * Rule: SHL-C6, PID-I9
 */
class LoginSessionsPeekTest {

    private static final String SID = "0b3f5c9e-1111-8222-9333-444455556666";
    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    private final QuringLoginSessionRepository rows = mock(QuringLoginSessionRepository.class);
    private final SignedPayloads signed = mock(SignedPayloads.class);
    private final LoginSessions sessions = new LoginSessions(rows, signed, mock(AccountAudit.class), mock(LoginTerms.class),
            Clock.fixed(NOW, ZoneOffset.UTC));

    private void cookieNames(String cookie) {
        when(signed.verify(LoginSessions.COOKIE_PURPOSE, cookie))
                .thenReturn(Optional.of(JsonMappers.DEFAULT.createObjectNode().put("sid", SID)));
    }

    @Test
    void aLiveSessionNamesItsPersonAndIsNotWrittenTo() {
        cookieNames("cookie");
        // opened and last used 2 minutes ago: past the interval at which resolve would save a new touch time
        QuringLoginSession row = new QuringLoginSession(SID, "user1", LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).minusMinutes(2), 7200);
        when(rows.findById(SID)).thenReturn(Optional.of(row));

        assertThat(sessions.peek("cookie")).contains("user1");

        verify(rows, never()).save(any());
    }

    @Test
    void aSessionPastItsIdleTimeNamesNobody() {
        cookieNames("cookie");
        QuringLoginSession row = new QuringLoginSession(SID, "user1", LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).minusHours(3), 7200);
        when(rows.findById(SID)).thenReturn(Optional.of(row));

        assertThat(sessions.peek("cookie")).isEmpty();
    }

    @Test
    void aCookieThatIsNotOursNamesNobody() {
        assertThat(sessions.peek("forged")).isEmpty();
        assertThat(sessions.peek(null)).isEmpty();
    }
}
