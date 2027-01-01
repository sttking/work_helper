package com.daquv.quviagent.issuer;

import java.time.Clock;
import java.util.EnumSet;
import java.util.Optional;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.identity.JwtAlgorithm;
import com.daquv.quviagent.identity.JwtIdentityVerifier;
import com.daquv.quviagent.identity.TrustedIssuer;

/**
 * quring 자신의 MCP Server({@link IssuerSettings#MCP_PATH})를 부른 사람 — 그 사람이 여기 로그인해 동의한 client 의 토큰만 받는다.
 *
 * <p>불변식: {@code aud} 가 그 주소인 토큰만이다. quring 의 API 를 여는 토큰은 여기서 받지 않고, 이 토큰은 API 에서 받지 않는다. 계정은 부를
 * 때마다 다시 본다.
 */
public class McpCallers {

    /**
     * @param clientId 사람이 동의한 client
     * @param tokenId  토큰의 {@code jti} — 부른 쪽의 감사 줄과 이어진다
     */
    public record Caller(Account account, String clientId, String tokenId) {
    }

    private final JwtIdentityVerifier jwt;
    private final Accounts accounts;
    private final Grants grants;
    private final IssuerSettings settings;

    McpCallers(SigningKeys keys, IssuerSettings settings, Accounts accounts, Grants grants) {
        this.settings = settings;
        this.accounts = accounts;
        this.grants = grants;
        this.jwt = new JwtIdentityVerifier(new TrustedIssuer(settings.issuer(), settings.endpoint("/oauth/jwks"),
                IssuerSettings.normalize(address()), EnumSet.of(JwtAlgorithm.RS256)), url -> keys.freshJwks(),
                Clock.systemUTC());
    }

    /** 이 배포의 바깥 주소로 적은 MCP Server 의 주소. */
    public String address() {
        return settings.endpoint(IssuerSettings.MCP_PATH);
    }

    public String issuer() {
        return settings.issuer();
    }

    public Optional<Caller> verify(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        return jwt.verifyClaims(authorization.substring(7).strip(), JwtIdentityVerifier.Kind.ACCESS)
                .flatMap(claims -> accounts.usable(claims.path("sub").asText()).map(account -> new Caller(account,
                        claims.path("client_id").asText(""), claims.path("jti").asText(null))));
    }

    /** 사람의 승인 하나를 쓴다 — 어느 인스턴스에서든 처음 한 번만 참이다. */
    public boolean claimOnce(String id, long expiresAtEpochSecond) {
        return grants.claimCode(id, expiresAtEpochSecond);
    }
}
