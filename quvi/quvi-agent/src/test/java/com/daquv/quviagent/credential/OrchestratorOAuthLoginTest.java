package com.daquv.quviagent.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * invariant — an OAuth login belongs to the person, pool and account name that started it, lives ten minutes, and its authorization
 * code is spent once: a wrong person, name or state or an expired login is refused before the token endpoint is reached, and a
 * failed exchange leaves nothing to hand back.
 */
class OrchestratorOAuthLoginTest {

    private static final OrchestratorAccounts.Kind CLAUDE = OrchestratorAccounts.Kind.CLAUDE;
    private static final OrchestratorAccounts.Kind CODEX = OrchestratorAccounts.Kind.CODEX;

    private HttpClient http;
    private MutableClock clock;
    private OrchestratorOAuthLogin login;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        http = mock(HttpClient.class);
        HttpResponse<String> ok = mock(HttpResponse.class);
        when(ok.statusCode()).thenReturn(200);
        when(ok.body()).thenReturn("{\"access_token\":\"tok-1\"}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn((HttpResponse) ok);
        clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        login = new OrchestratorOAuthLogin(http, clock);
    }

    private static Map<String, String> query(String url) {
        Map<String, String> out = new HashMap<>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            out.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return out;
    }

    private static void assertRejected(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(OrchestratorAccounts.Rejected.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    void theAuthorizeUrlCarriesAnS256ChallengeAndAStateAndExpiresInTenMinutes() {
        OrchestratorOAuthLogin.StartResult start = login.start("root", CLAUDE, "my-claude");

        Map<String, String> q = query(start.authorizeUrl());
        assertThat(q).containsEntry("response_type", "code").containsEntry("code_challenge_method", "S256")
                .containsEntry("client_id", OrchestratorOAuthLogin.CLAUDE_CLIENT_ID)
                .containsEntry("scope", OrchestratorOAuthLogin.CLAUDE_SCOPE);
        assertThat(q.get("code_challenge")).isNotBlank();
        assertThat(q.get("state")).isNotBlank();
        assertThat(start.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        assertThat(start.instructions()).contains(start.loginId());
    }

    @Test
    void aPoolThatDoesNotTakeOAuthAndABadNameAreRefusedBeforeAnyLoginIsKept() {
        assertRejected(() -> login.start("root", CODEX, "x"), "claudeAccount.oauthUnsupported");
        assertRejected(() -> login.start("root", CLAUDE, "Bad Name"), "claudeAccount.nameInvalid");
    }

    @Test
    void aCodeWithItsStateIsExchangedForTheTokenWithTheVerifierOfThatLogin() throws Exception {
        OrchestratorOAuthLogin.StartResult start = login.start("root", CLAUDE, "my-claude");
        String state = query(start.authorizeUrl()).get("state");

        String token = login.exchange("root", CLAUDE, "my-claude", start.loginId(), " abc#" + state + " ");

        assertThat(token).isEqualTo("tok-1");
        ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(sent.capture(), any());
        assertThat(sent.getValue().uri().toString()).isEqualTo(OrchestratorOAuthLogin.CLAUDE_TOKEN_URL);
        assertThat(OrchestratorOAuthLogin.CLAUDE_SCOPE).isEqualTo("user:inference");
        assertThat(OrchestratorOAuthLogin.LONG_LIVED_EXPIRES_IN_SECONDS).isEqualTo(31_536_000L);
    }

    @Test
    void aCodeWithoutStateIsAcceptedAsItIs() {
        OrchestratorOAuthLogin.StartResult start = login.start("root", CLAUDE, "my-claude");

        assertThat(login.exchange("root", CLAUDE, "my-claude", start.loginId(), "abc")).isEqualTo("tok-1");
    }

    @Test
    void aLoginIsSpentByItsFirstSuccessfulExchange() {
        OrchestratorOAuthLogin.StartResult start = login.start("root", CLAUDE, "my-claude");
        login.exchange("root", CLAUDE, "my-claude", start.loginId(), "abc");

        assertRejected(() -> login.exchange("root", CLAUDE, "my-claude", start.loginId(), "abc"), "claudeAccount.loginExpired");
    }

    @Test
    void anotherPersonPoolOrNameCannotUseTheLoginAndTheTokenEndpointIsNotReached() throws Exception {
        OrchestratorOAuthLogin.StartResult start = login.start("root", CLAUDE, "my-claude");

        assertRejected(() -> login.exchange("other", CLAUDE, "my-claude", start.loginId(), "abc"), "claudeAccount.loginMismatch");
        assertRejected(() -> login.exchange("root", CODEX, "my-claude", start.loginId(), "abc"), "claudeAccount.loginMismatch");
        assertRejected(() -> login.exchange("root", CLAUDE, "else", start.loginId(), "abc"), "claudeAccount.loginMismatch");
        verify(http, times(0)).send(any(), any());
    }

    @Test
    void aStateThatIsNotTheOneIssuedIsRefusedAndAnUnknownOrBlankLoginIdToo() throws Exception {
        OrchestratorOAuthLogin.StartResult start = login.start("root", CLAUDE, "my-claude");

        assertRejected(() -> login.exchange("root", CLAUDE, "my-claude", start.loginId(), "abc#forged"),
                "claudeAccount.stateMismatch");
        assertRejected(() -> login.exchange("root", CLAUDE, "my-claude", "no-such-login", "abc"), "claudeAccount.loginExpired");
        assertRejected(() -> login.exchange("root", CLAUDE, "my-claude", " ", "abc"), "claudeAccount.loginMissing");
        assertRejected(() -> login.exchange("root", CLAUDE, "my-claude", start.loginId(), " "), "claudeAccount.codeEmpty");
        verify(http, times(0)).send(any(), any());
    }

    @Test
    void aLoginOlderThanTenMinutesIsRefused() throws Exception {
        OrchestratorOAuthLogin.StartResult start = login.start("root", CLAUDE, "my-claude");
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));

        assertRejected(() -> login.exchange("root", CLAUDE, "my-claude", start.loginId(), "abc"), "claudeAccount.loginExpired");
        verify(http, times(0)).send(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFailedExchangeHandsNothingBack() throws Exception {
        OrchestratorOAuthLogin.StartResult start = login.start("root", CLAUDE, "my-claude");
        HttpResponse<String> denied = mock(HttpResponse.class);
        when(denied.statusCode()).thenReturn(400);
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn((HttpResponse) denied);

        assertRejected(() -> login.exchange("root", CLAUDE, "my-claude", start.loginId(), "abc"), "claudeAccount.exchangeFailed");
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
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
    }
}
