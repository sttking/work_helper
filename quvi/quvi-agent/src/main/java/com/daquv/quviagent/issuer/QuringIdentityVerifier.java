package com.daquv.quviagent.issuer;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.JwtIdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * quring 이 찍은 access token 을 받는다 — 서명·발급자·{@code aud}(이 quring)·만료는 {@link JwtIdentityVerifier} 가 보고, 그
 * 사람의 계정이 아직 쓸 수 있는지를 여기서 본다. 토큰의 수명 안에서 계정이 막혀도 {@link #ACCOUNT_RECHECK_MS} 안에 닫히고,
 * 토큰을 받아 간 브라우저 로그인 세션이 끝나면 다음 요청부터 닫힌다.
 */
class QuringIdentityVerifier implements IdentityVerifier {

    // 요청마다 계정을 읽지 않되, 막힌 계정이 토큰 수명 내내 열려 있지는 않게.
    static final long ACCOUNT_RECHECK_MS = 30_000L;

    private record Seen(Account account, long at) {
    }

    private final JwtIdentityVerifier jwt;
    private final Accounts accounts;
    private final LoginSessions sessions;
    private final Clock clock;
    private final Map<String, Seen> seen = new ConcurrentHashMap<>();

    QuringIdentityVerifier(JwtIdentityVerifier jwt, Accounts accounts, LoginSessions sessions, Clock clock) {
        this.jwt = jwt;
        this.accounts = accounts;
        this.sessions = sessions;
        this.clock = clock;
    }

    /** 서명·발급자·{@code aud}·만료를 통과한 access token 의 claim 전체 — 계정의 지금 상태는 보지 않는다. */
    Optional<JsonNode> accessClaims(String token) {
        return jwt.verifyClaims(token, JwtIdentityVerifier.Kind.ACCESS);
    }

    @Override
    public Optional<PersonKey> verify(String authorization) {
        return bearerClaims(authorization).filter(this::signedIn).flatMap(claims -> {
            String userId = claims.path("sub").asText();
            return usable(userId).map(account -> new PersonKey(userId, account.name()));
        });
    }

    @Override
    public BooleanSupplier standing(String authorization) {
        Optional<JsonNode> claims = bearerClaims(authorization);
        return () -> claims.filter(this::signedIn).flatMap(c -> usable(c.path("sub").asText())).isPresent();
    }

    private Optional<JsonNode> bearerClaims(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        return accessClaims(authorization.substring(7).strip());
    }

    // 계정과 달리 기억해 두지 않는다 — 끝난 로그인은 바로 다음 요청부터 거절된다. 밖의 client 의 토큰은 로그인 세션에 매이지 않는다.
    private boolean signedIn(JsonNode claims) {
        String loginSession = claims.path(AccessTokens.LOGIN_SESSION_CLAIM).asText(null);
        return loginSession == null || sessions.isLive(loginSession, claims.path("sub").asText());
    }

    private Optional<Account> usable(String userId) {
        long now = clock.millis();
        Seen s = seen.get(userId);
        if (s == null || now - s.at() >= ACCOUNT_RECHECK_MS) {
            Optional<Account> account = accounts.usable(userId);
            if (account.isEmpty()) {
                seen.remove(userId);
                return Optional.empty();
            }
            s = new Seen(account.get(), now);
            seen.put(userId, s);
        }
        return Optional.of(s.account());
    }
}
