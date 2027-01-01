package com.daquv.quviagent.issuer;

import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.UiProbe;
import com.daquv.quviagent.account.AllowedDomains;
import com.daquv.quviagent.account.AllowedEmails;
import com.daquv.quviagent.account.IdpIdentities;
import com.daquv.quviagent.account.IdpDiscoveryProbe;
import com.daquv.quviagent.account.IdpLogin;
import com.daquv.quviagent.settings.IdpConnectionOperations;
import com.daquv.quviagent.settings.IdpConnectionSettings;
import com.daquv.quviagent.account.LoginService;
import com.daquv.quviagent.account.SecondFactors;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.JwtAlgorithm;
import com.daquv.quviagent.identity.JwtIdentityVerifier;
import com.daquv.quviagent.identity.TrustedIssuer;
import com.daquv.quviagent.llm.egress.EgressHttpClient;

import lombok.extern.slf4j.Slf4j;

/**
 * quring 이 발급자다 — {@code quvi.agent.issuer.url}(이 quring 의 공개 주소)로 선다. 신원 검증기는 이 발급자의 토큰만
 * 받는다(서명 검증 없이 헤더를 믿는 모드는 없다). 대화·릴레이·사람의 설정이 늘 서고 모두 신원을 쓰므로, 주소가 비면 기동하지 않는다.
 */
@Slf4j
@Configuration
@EnableScheduling
class IssuerConfig {

    private static final long CONNECT_TIMEOUT_MS = 5_000L;

    static final String ISSUER_URL_MISSING = "quvi.agent.issuer.url (QUVI_AGENT_ISSUER_URL) is not set: quring-agent signs "
            + "people in and verifies every call with its own issuer, and does not start without quring's public "
            + "address";

    @Bean
    IssuerSettings issuerSettings(@Value("${quvi.agent.issuer.url:}") String url,
                                  @Value("${quvi.agent.issuer.resources:}") String resources,
                                  @Value("${quvi.agent.issuer.browser-token-minutes:5}") long browserMinutes,
                                  @Value("${quvi.agent.issuer.person-token-minutes:5}") long personMinutes,
                                  @Value("${quvi.agent.issuer.client-token-minutes:60}") long clientMinutes,
                                  @Value("${quvi.agent.issuer.refresh-days:30}") long refreshDays) {
        if (url.isBlank()) {
            throw new IllegalStateException(ISSUER_URL_MISSING);
        }
        return IssuerSettings.of(url, resources,
                Duration.ofMinutes(browserMinutes),
                Duration.ofMinutes(personMinutes), Duration.ofMinutes(clientMinutes), Duration.ofDays(refreshDays));
    }

    @Bean
    SigningKeyPairs signingKeyPairs() {
        return new SigningKeyPairs();
    }

    @Bean
    SigningKeys signingKeys(QuringSigningKeyRepository repository,
                            AtRestCipher cipher, SigningKeyPairs pairs, PlatformTransactionManager txm,
                            @Value("${quvi.agent.issuer.signing-key-max-age-days:90}") long maxAgeDays,
                            @Value("${quvi.agent.issuer.client-token-minutes:60}") long clientMinutes) {
        // 물린 키는 그 키로 찍은 가장 긴 토큰이 만료될 때까지 JWKS 에 남는다.
        SigningKeys keys = new SigningKeys(repository, cipher, pairs, txm, Clock.systemUTC(), Duration.ofDays(maxAgeDays),
                Duration.ofMinutes(clientMinutes).plusHours(1));
        keys.maintain();
        return keys;
    }

    @Bean
    AccessTokens accessTokens(SigningKeys keys, IssuerSettings settings) {
        return new AccessTokens(keys, settings.issuer(), Clock.systemUTC());
    }

    @Bean
    PersonRunChecks personRuns(Accounts accounts, AccountAudit audit, AccessTokens tokens, IssuerSettings settings) {
        return new PersonRunChecks(accounts, audit, tokens, settings);
    }

    @Bean
    Grants grants(QuringMcpOAuthGrantRepository grants, QuringOAuthCodeUseRepository codeUses, AccountAudit audit,
                  PlatformTransactionManager txm) {
        return new Grants(grants, codeUses, audit, txm, Clock.systemUTC());
    }

    @Bean
    NativeLogin nativeLogin(SignedPayloads signed, Accounts accounts, Grants grants, LoginSessions sessions, AccountAudit audit) {
        return new NativeLogin(signed, accounts, grants, sessions, audit);
    }

    @Bean
    OAuthServer oauthServer(IssuerSettings settings, Accounts accounts, AccessTokens tokens, Grants grants,
                            SignedPayloads signed, LoginSessions sessions, AccountAudit audit,
                            @Value("${quvi.agent.issuer.cimd.trusted-hosts:}") String trustedHosts) {
        ClientMetadataDocuments documents = new ClientMetadataDocuments(new EgressHttpClient(CONNECT_TIMEOUT_MS),
                trustedHosts);
        return new OAuthServer(settings, accounts, tokens, grants, signed, documents, sessions, audit);
    }

    @Bean
    QuringIdentityVerifier identityVerifier(SigningKeys keys, IssuerSettings settings, Accounts accounts,
                                            LoginSessions sessions) {
        // 자기 키는 DB 에서 읽는다 — 다른 인스턴스가 넣은 새 키는 모르는 kid 를 만났을 때 다시 읽어 받는다.
        JwtIdentityVerifier jwt = new JwtIdentityVerifier(new TrustedIssuer(settings.issuer(),
                settings.endpoint("/oauth/jwks"), settings.quringAudience(), EnumSet.of(JwtAlgorithm.RS256)),
                url -> keys.freshJwks(), Clock.systemUTC());
        return new QuringIdentityVerifier(jwt, accounts, sessions, Clock.systemUTC());
    }

    @Bean
    McpCallers mcpCallers(SigningKeys keys, IssuerSettings settings, Accounts accounts, Grants grants) {
        return new McpCallers(keys, settings, accounts, grants);
    }

    @Bean
    UiProbeGate uiProbeGate(QuringIdentityVerifier identity, LoginSessions sessions, UiProbe probe,
                            AccountAudit audit, @Value("${quvi.agent.login.secure-cookie:true}") boolean secureCookie) {
        return new UiProbeGate(identity, sessions, probe, audit, secureCookie);
    }

    @Bean
    IdpLogins idpLogins(IssuerSettings settings, SignedPayloads signed, IdpIdentities identities, LoginService login,
                        AccountAudit audit, IdpConnectionSettings connection,
                        @Value("${quvi.agent.idp.issuer-uri:}") String issuerUri,
                        @Value("${quvi.agent.idp.client-id:}") String clientId,
                        @Value("${quvi.agent.idp.client-secret:}") String clientSecret,
                        @Value("${quvi.agent.idp.scopes:openid profile email}") String scopes,
                        @Value("${quvi.agent.idp.name:}") String name,
                        @Value("${quvi.agent.idp.require-verified-email:true}") boolean requireVerifiedEmail,
                        @Value("${quvi.agent.idp.allowed-domains:}") String allowedDomains) {
        // 환경변수의 값은 한 번만 설정으로 옮겨지고, 그 뒤로 IdP 연결은 설정(DB)에서만 읽는다.
        IdpConnectionSettings.Connection first = new IdpConnectionSettings.Connection(issuerUri, clientId, scopes, name,
                requireVerifiedEmail, List.of(allowedDomains), List.of());
        return new IdpLogins(connection, first, clientSecret, (c, secret) -> new IdpLogin(c.issuerUri(), c.clientId(),
                secret, c.scopes(), settings.endpoint("/api/auth/idp/callback"), c.name(), c.requireVerifiedEmail(),
                new AllowedDomains(c.allowedDomains()), new AllowedEmails(c.allowedEmails()),
                new EgressHttpClient(CONNECT_TIMEOUT_MS), signed, identities, login, audit, Clock.systemUTC()));
    }

    @Bean
    IdpDiscoveryProbe idpDiscoveryProbe() {
        return new IdpDiscoveryProbe(new EgressHttpClient(CONNECT_TIMEOUT_MS));
    }

    @Bean
    IdpConnectionOperations.CallbackAddress idpCallbackAddress(IssuerSettings settings) {
        return settings::endpoint;
    }

    @Bean
    IssuerHousekeeping issuerHousekeeping(SigningKeys keys, DeploymentSecrets secrets, SecondFactors secondFactors) {
        return new IssuerHousekeeping(keys, secrets, secondFactors);
    }

    /** 서명 키의 교체·정리·다시 봉인. 기동 때 한 번(키 빈을 만들 때) 돌고 그 뒤로 한 시간마다. */
    static final class IssuerHousekeeping {

        private final SigningKeys keys;
        private final DeploymentSecrets secrets;

        IssuerHousekeeping(SigningKeys keys, DeploymentSecrets secrets, SecondFactors secondFactors) {
            this.keys = keys;
            this.secrets = secrets;
            int moved = secrets.resealAll();
            if (moved > 0) {
                log.info("[at-rest] {} deployment secret(s) moved to the current key", moved);
            }
            int movedFactors = secondFactors.resealAll();
            if (movedFactors > 0) {
                log.info("[at-rest] {} second factor secret(s) moved to the current key", movedFactors);
            }
        }

        @Scheduled(fixedDelayString = "${quvi.agent.issuer.housekeeping-ms:3600000}",
                initialDelayString = "${quvi.agent.issuer.housekeeping-ms:3600000}")
        void run() {
            try {
                keys.maintain();
            } catch (RuntimeException e) {
                log.warn("issuer housekeeping failed: {}", e.getClass().getSimpleName());
            }
        }
    }
}
