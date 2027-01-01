package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — the desktop app's session is opened only by the app that asked for the code (it holds the verifier of the
 * challenge the code was made for), within a minute, once, for an account that can still sign in and whose password is the one it had then,
 * while the sign-in the code was made in is still open; every refused trade
 * leaves one blocked login, under the person a genuine code names and under no person when the code is not genuine.
 *
 * Rule: SHL-C7, AU-I8
 */
class NativeLoginTest {

    private static final String SID = "0b3f5c9e-1111-8222-9333-444455556666";
    private static final String VERIFIER = "v".repeat(43);

    private final Set<String> claimed = new HashSet<>();
    private final Accounts accounts = mock(Accounts.class);
    private final Grants grants = mock(Grants.class);
    private final LoginSessions sessions = mock(LoginSessions.class);
    private final AccountAudit audit = mock(AccountAudit.class);
    private volatile Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    private final SignedPayloads signed;
    private final NativeLogin login;

    NativeLoginTest() {
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(anyString(), anyString())).thenReturn(new byte[32]);
        signed = new SignedPayloads(secrets, clock);
        when(accounts.usable("user1")).thenReturn(Optional.of(mock(Account.class)));
        when(accounts.passwordMark("user1")).thenReturn("");
        when(grants.claimCode(anyString(), anyLong())).thenAnswer(i -> claimed.add(i.getArgument(0)));
        when(sessions.isLive(SID, "user1")).thenReturn(true);
        when(sessions.open("user1")).thenReturn("session-cookie");
        login = new NativeLogin(signed, accounts, grants, sessions, audit);
    }

    private static String challengeOf(String verifier) throws Exception {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void theAppThatHoldsTheVerifierGetsASessionOnceAndTheLoginIsRecorded() throws Exception {
        String code = login.mint("user1", SID, challengeOf(VERIFIER));

        assertThat(login.redeem(code, VERIFIER)).contains("session-cookie");
        verify(audit).record("user1", AuditEntry.Action.LOGIN, "desktop-app", "OK");
        assertThat(login.redeem(code, VERIFIER)).as("the same code twice").isEmpty();
    }

    @Test
    void anotherVerifierGetsNothingAndDoesNotUseUpTheCode() throws Exception {
        String code = login.mint("user1", SID, challengeOf(VERIFIER));

        assertThat(login.redeem(code, "w".repeat(43))).isEmpty();
        assertThat(login.redeem(code, null)).isEmpty();
        verify(sessions, never()).open("user1");
        assertThat(login.redeem(code, VERIFIER)).isPresent();
    }

    @Test
    void aCodeIsGoodForAMinuteOnly() throws Exception {
        String code = login.mint("user1", SID, challengeOf(VERIFIER));

        now = now.plusSeconds(61);

        assertThat(login.redeem(code, VERIFIER)).isEmpty();
    }

    @Test
    void anAccountThatCanNoLongerSignInGetsNoSession() throws Exception {
        String code = login.mint("user1", SID, challengeOf(VERIFIER));
        when(accounts.usable("user1")).thenReturn(Optional.empty());

        assertThat(login.redeem(code, VERIFIER)).isEmpty();
        verify(sessions, never()).open("user1");
    }

    @Test
    void aCodeFromBeforeThePasswordChangedGetsNoSession() throws Exception {
        String code = login.mint("user1", SID, challengeOf(VERIFIER));
        when(accounts.passwordMark("user1")).thenReturn("2026-01-01T00:00:10");

        assertThat(login.redeem(code, VERIFIER)).isEmpty();
        verify(sessions, never()).open("user1");
        verify(audit).record("user1", AuditEntry.Action.LOGIN_REFUSED, "desktop-app", "password-changed");
    }

    @Test
    void aCodeWhoseSignInHasEndedGetsNoSession() throws Exception {
        String code = login.mint("user1", SID, challengeOf(VERIFIER));
        when(sessions.isLive(SID, "user1")).thenReturn(false);

        assertThat(login.redeem(code, VERIFIER)).isEmpty();
        verify(sessions, never()).open("user1");
        verify(audit).record("user1", AuditEntry.Action.LOGIN_REFUSED, "desktop-app", "sign-in-ended");
    }

    @Test
    void whatIsNotThisDoorsCodeIsNotTaken() throws Exception {
        // an OAuth authorization code and a login cookie are signed by the same key under other purposes
        String other = signed.sign(OAuthServer.CODE, JsonMappers.DEFAULT.createObjectNode().put("u", "user1")
                .put("cc", challengeOf(VERIFIER)).put("j", "x"), 60);

        assertThat(login.redeem(other, VERIFIER)).isEmpty();
        assertThat(login.redeem("not-a-code", VERIFIER)).isEmpty();
        assertThat(login.redeem(null, VERIFIER)).isEmpty();
    }

    @Test
    void aRefusedTradeOfAGenuineCodeIsRecordedUnderItsPersonWithTheReason() throws Exception {
        String code = login.mint("user1", SID, challengeOf(VERIFIER));

        login.redeem(code, "w".repeat(43));
        verify(audit).record("user1", AuditEntry.Action.LOGIN_REFUSED, "desktop-app", "wrong-verifier");

        login.refuseCrossOrigin(code);
        verify(audit).record("user1", AuditEntry.Action.LOGIN_REFUSED, "desktop-app", "cross-origin");

        login.redeem(code, VERIFIER);
        login.redeem(code, VERIFIER);
        verify(audit).record("user1", AuditEntry.Action.LOGIN_REFUSED, "desktop-app", "code-used");

        when(accounts.usable("user1")).thenReturn(Optional.empty());
        login.redeem(code, VERIFIER);
        verify(audit).record("user1", AuditEntry.Action.LOGIN_REFUSED, "desktop-app", AuthRejected.ACCOUNT_UNAVAILABLE);

        now = now.plusSeconds(61);
        login.redeem(code, VERIFIER);
        verify(audit).record("user1", AuditEntry.Action.LOGIN_REFUSED, "desktop-app", "code-expired");
        verify(audit).record("user1", AuditEntry.Action.LOGIN, "desktop-app", "OK");
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aForgedOrMissingCodeIsRecordedUnderNoPerson() throws Exception {
        String code = login.mint("user1", SID, challengeOf(VERIFIER));

        login.redeem(code.substring(0, code.lastIndexOf('.')) + ".AAAA", VERIFIER);
        login.redeem(null, null);

        verify(audit, times(2)).record("desktop-app", AuditEntry.Action.LOGIN_REFUSED, "desktop-app", "code-invalid");
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aChallengeThatIsNotS256IsNotMintedFor() {
        assertThatThrownBy(() -> login.mint("user1", SID, "short")).isInstanceOf(IllegalArgumentException.class);
        assertThat(NativeLogin.isChallenge("A".repeat(43))).isTrue();
        assertThat(NativeLogin.isChallenge("A".repeat(42) + "=")).isFalse();
    }
}
