package com.daquv.quviagent.credential;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.llm.egress.EgressTls;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.support.RenewingHttpClient;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 대화 안에서 Claude Code 계정을 OAuth PKCE 로 연결하기 위한 2단계 로그인 도우미.
 *
 * <ol>
 *   <li>{@link #start} — PKCE 챌린지를 만들고 브라우저에서 열 {@code authorizeUrl} 과 단기 {@code loginId} 를 돌려준다.</li>
 *   <li>{@link #exchange} — 사람이 브라우저 인증 뒤 복사해 카드에 입력한 {@code authCode} 를 토큰으로 교환해 돌려준다.</li>
 * </ol>
 */
@Slf4j
@Service
public class OrchestratorOAuthLogin {

    static final String CLAUDE_CLIENT_ID = "9d1c250a-e61b-44d9-88ed-5944d1962f5e";
    static final String CLAUDE_AUTHORIZE_URL = "https://claude.ai/oauth/authorize";
    static final String CLAUDE_REDIRECT_URI = "https://console.anthropic.com/oauth/code/callback";
    static final String CLAUDE_TOKEN_URL = "https://console.anthropic.com/v1/oauth/token";
    // `claude setup-token` 과 같은 1년짜리 장기 토큰을 받기 위한 스코프와 만료(초) — 넓은 스코프나 expires_in 생략 시 8시간 단기 토큰이 나온다.
    static final String CLAUDE_SCOPE = "user:inference";
    static final long LONG_LIVED_EXPIRES_IN_SECONDS = 31_536_000L;
    static final Duration CHALLENGE_TTL = Duration.ofMinutes(10);
    static final Duration HTTP_TIMEOUT = Duration.ofSeconds(20);

    public record StartResult(String loginId, String kind, String name, String authorizeUrl, Instant expiresAt,
                              String instructions) {
    }

    private record Pending(String actor, OrchestratorAccounts.Kind kind, String accountName, String codeVerifier,
                           String state, Instant expiresAt) {
    }

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final HttpClient http;
    private final Clock clock;

    public OrchestratorOAuthLogin() {
        this(new RenewingHttpClient(() -> HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT)
                .sslParameters(EgressTls.verifyingParameters()).build()), Clock.systemUTC());
    }

    OrchestratorOAuthLogin(HttpClient http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    public StartResult start(String actor, OrchestratorAccounts.Kind kind, String accountName) {
        if (kind != OrchestratorAccounts.Kind.CLAUDE) {
            throw new OrchestratorAccounts.Rejected("claudeAccount.oauthUnsupported",
                    kind.wire() + " does not support interactive token OAuth; sign in inside its account directory");
        }
        String key = accountName == null ? "" : accountName.strip();
        if (!OrchestratorAccounts.NAME.matcher(key).matches()) {
            throw new OrchestratorAccounts.Rejected("claudeAccount.nameInvalid",
                    "an account name is 1-40 of a-z, 0-9 and -");
        }
        purgeExpired();
        String loginId = UUID.randomUUID().toString();
        String verifier = randomBase64Url(32);
        String challenge = sha256Base64Url(verifier);
        String state = randomBase64Url(24);
        Instant expiresAt = clock.instant().plus(CHALLENGE_TTL);
        pending.put(loginId, new Pending(actor, kind, key, verifier, state, expiresAt));

        String url = CLAUDE_AUTHORIZE_URL
                + "?code=true"
                + "&client_id=" + encode(CLAUDE_CLIENT_ID)
                + "&response_type=code"
                + "&redirect_uri=" + encode(CLAUDE_REDIRECT_URI)
                + "&scope=" + encode(CLAUDE_SCOPE)
                + "&code_challenge=" + encode(challenge)
                + "&code_challenge_method=S256"
                + "&state=" + encode(state);

        String instructions = "Open authorizeUrl in your browser, approve sign-in, copy the authorization code, and "
                + "paste it into the confirmation card for EditSettings(area='orchestrator-accounts', op='add') with "
                + "kind='" + kind.wire() + "', name='" + key + "', loginId='" + loginId
                + "', authCode={\"secret\": true}.";
        return new StartResult(loginId, kind.wire(), key, url, expiresAt, instructions);
    }

    public String exchange(String actor, OrchestratorAccounts.Kind kind, String accountName, String loginId,
                           String rawCode) {
        purgeExpired();
        if (loginId == null || loginId.isBlank()) {
            throw new OrchestratorAccounts.Rejected("claudeAccount.loginMissing", "'loginId' is required");
        }
        Pending entry = pending.get(loginId.strip());
        if (entry == null || clock.instant().isAfter(entry.expiresAt())) {
            pending.remove(loginId.strip());
            throw new OrchestratorAccounts.Rejected("claudeAccount.loginExpired",
                    "this OAuth login session expired or does not exist; start again with op 'test'");
        }
        if (!entry.actor().equals(actor) || entry.kind() != kind
                || !entry.accountName().equals(accountName == null ? "" : accountName.strip())) {
            throw new OrchestratorAccounts.Rejected("claudeAccount.loginMismatch",
                    "this loginId belongs to a different person, pool or account name");
        }
        if (rawCode == null || rawCode.isBlank()) {
            throw new OrchestratorAccounts.Rejected("claudeAccount.codeEmpty",
                    "the authorization code was empty");
        }

        String trimmed = rawCode.strip();
        String code = trimmed;
        String returnedState = null;
        int hash = trimmed.indexOf('#');
        if (hash >= 0) {
            code = trimmed.substring(0, hash).strip();
            returnedState = trimmed.substring(hash + 1).strip();
        }
        if (returnedState != null && !returnedState.isEmpty() && !entry.state().equals(returnedState)) {
            throw new OrchestratorAccounts.Rejected("claudeAccount.stateMismatch",
                    "the authorization code state did not match this login session");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("grant_type", "authorization_code");
        payload.put("client_id", CLAUDE_CLIENT_ID);
        payload.put("code", code);
        payload.put("state", entry.state());
        payload.put("code_verifier", entry.codeVerifier());
        payload.put("redirect_uri", CLAUDE_REDIRECT_URI);
        payload.put("expires_in", LONG_LIVED_EXPIRES_IN_SECONDS);

        try {
            String body = JsonMappers.DATE_AS_STRING.writeValueAsString(payload);
            HttpRequest req = HttpRequest.newBuilder(URI.create(CLAUDE_TOKEN_URL))
                    .timeout(HTTP_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() < 200 || res.statusCode() >= 300) {
                log.warn("[claude-oauth] token exchange failed status={}", res.statusCode());
                throw new OrchestratorAccounts.Rejected("claudeAccount.exchangeFailed",
                        "OAuth token exchange failed (HTTP " + res.statusCode() + "); start again with op 'test'");
            }
            JsonNode json = JsonMappers.DATE_AS_STRING.readTree(res.body());
            String accessToken = json.path("access_token").asText("");
            if (accessToken.isBlank()) {
                throw new OrchestratorAccounts.Rejected("claudeAccount.exchangeEmpty",
                        "OAuth token exchange returned no access_token");
            }
            pending.remove(loginId.strip());
            return accessToken;
        } catch (OrchestratorAccounts.Rejected e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OrchestratorAccounts.Rejected("claudeAccount.exchangeInterrupted",
                    "OAuth token exchange was interrupted");
        } catch (IOException e) {
            log.warn("[claude-oauth] token exchange I/O error: {}", e.toString());
            throw new OrchestratorAccounts.Rejected("claudeAccount.exchangeIo",
                    "could not reach the OAuth token endpoint: " + e.getMessage());
        }
    }

    private void purgeExpired() {
        Instant now = clock.instant();
        pending.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
    }

    private String randomBase64Url(int bytes) {
        byte[] buf = new byte[bytes];
        random.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    private static String sha256Base64Url(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
