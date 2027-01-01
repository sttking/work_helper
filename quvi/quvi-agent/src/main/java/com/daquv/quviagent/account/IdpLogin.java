package com.daquv.quviagent.account;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.identity.JwtAlgorithm;
import com.daquv.quviagent.identity.JwtIdentityVerifier;
import com.daquv.quviagent.identity.TrustedIssuer;
import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.EgressHttpException;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 고객 IdP(OIDC)로 들어오는 길 — authorization code + PKCE 로 ID token 을 받아 서명·발급자·{@code aud}(이 quring 의 client id)·
 * {@code nonce} 를 보고, 그 신원을 계정에 이어({@link IdpIdentities}) 로그인 세션을 연다. quring 이 발급하는 토큰은 IdP 의 것이
 * 아니라 늘 quring 의 것이다.
 *
 * <p>트랩: 브라우저가 들고 다니는 상태(state·nonce·verifier)는 서명된 짧은 쿠키다 — 다른 사람의 콜백 주소로 로그인을 끼워 넣지
 * 못하게 state 를 그 쿠키와 견준다. IdP 의 응답 본문·code·토큰은 로그에 남기지 않는다.
 */
@Slf4j
public class IdpLogin {

    static final String STATE_PURPOSE = "qid";
    static final long STATE_SECONDS = 600;
    // 돌아갈 경로는 서명한 상태 쿠키에 실린다 — 브라우저는 4KB 가 넘는 쿠키를 말없이 버리고, 그러면 로그인이 state 오류로 끝난다.
    // 비밀 카드의 링크(?card=…)가 실려 와도 쿠키가 그 안에 들도록 잰 값이다(IdpLoginReturnTest). 이보다 긴 경로는 첫 화면으로 간다.
    static final int MAX_RETURN_CHARS = 2500;
    private static final long TIMEOUT_MS = 10_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 브라우저를 보낼 IdP 주소와 그 브라우저에 둘 상태 쿠키. */
    public record Start(String location, String stateCookie) {
    }

    private record Discovery(String authorizationEndpoint, String tokenEndpoint) {
    }

    private final String issuer;
    private final String clientId;
    private final String clientSecret;
    private final String scopes;
    private final String redirectUri;
    private final String displayName;
    private final boolean requireVerifiedEmail;
    private final AllowedDomains allowedDomains;
    private final AllowedEmails allowedEmails;
    private final EgressHttpClient egress;
    private final SignedPayloads signed;
    private final IdpIdentities identities;
    private final LoginService login;
    private final AccountAudit audit;
    private final JwtIdentityVerifier idTokens;
    private volatile Discovery discovery;

    public IdpLogin(String issuer, String clientId, String clientSecret, String scopes, String redirectUri,
                    String displayName, boolean requireVerifiedEmail, AllowedDomains allowedDomains,
                    AllowedEmails allowedEmails, EgressHttpClient egress, SignedPayloads signed,
                    IdpIdentities identities, LoginService login, AccountAudit audit, Clock clock) {
        this.issuer = issuer.strip();
        this.clientId = clientId.strip();
        this.clientSecret = clientSecret == null ? "" : clientSecret;
        this.scopes = scopes == null || scopes.isBlank() ? "openid profile email" : scopes.replace(',', ' ').strip();
        this.redirectUri = redirectUri;
        this.displayName = displayName == null || displayName.isBlank() ? "SSO" : displayName.strip();
        this.requireVerifiedEmail = requireVerifiedEmail;
        this.allowedDomains = allowedDomains;
        this.allowedEmails = allowedEmails;
        this.egress = egress;
        this.signed = signed;
        this.identities = identities;
        this.login = login;
        this.audit = audit;
        // ID token 의 aud 는 이 quring 의 client id 다 — 다른 RP 에 낸 ID token 을 받지 않는다.
        this.idTokens = new JwtIdentityVerifier(new TrustedIssuer(this.issuer, "", this.clientId,
                EnumSet.allOf(JwtAlgorithm.class)), url -> egress.getJson(EgressTarget.CUSTOMER_BOUNDARY, url,
                Map.of("Accept", "application/json"), TIMEOUT_MS), clock);
    }

    public String displayName() {
        return displayName;
    }

    /** @param returnTo 로그인 뒤 돌아갈 이 quring 안의 경로({@code /} 로 시작). 아니면 첫 화면 */
    public Start start(String returnTo) {
        Discovery d = discovery();
        String state = random(24);
        String nonce = random(24);
        String verifier = random(48);
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("s", state).put("n", nonce).put("v", verifier)
                .put("rt", safeReturn(returnTo));
        Map<String, String> q = new LinkedHashMap<>();
        q.put("response_type", "code");
        q.put("client_id", clientId);
        q.put("redirect_uri", redirectUri);
        q.put("scope", scopes);
        q.put("state", state);
        q.put("nonce", nonce);
        q.put("code_challenge", challenge(verifier));
        q.put("code_challenge_method", "S256");
        if (allowedEmails.emails().isEmpty()) {
            // 하나씩 허용한 사람은 그 조직의 계정이 아니다 — 있으면 계정 고르기를 조직으로 좁히지 않는다.
            allowedDomains.googleHint(issuer).ifPresent(hd -> q.put("hd", hd));
        }
        StringBuilder url = new StringBuilder(d.authorizationEndpoint());
        url.append(d.authorizationEndpoint().contains("?") ? '&' : '?');
        boolean first = true;
        for (Map.Entry<String, String> e : q.entrySet()) {
            if (!first) {
                url.append('&');
            }
            url.append(e.getKey()).append('=').append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
            first = false;
        }
        return new Start(url.toString(), signed.sign(STATE_PURPOSE, body, STATE_SECONDS));
    }

    /**
     * 돌아온 브라우저의 로그인을 끝낸다 — 로그인 세션과 돌아갈 경로.
     *
     * @param replaced 이 브라우저가 들고 온 앞 로그인 쿠키. 없으면 null
     */
    public Finished finish(String code, String state, String stateCookie, String replaced) {
        JsonNode st = signed.verify(STATE_PURPOSE, stateCookie).orElseThrow(() -> failed("state"));
        if (state == null || code == null || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8),
                st.path("s").asText().getBytes(StandardCharsets.UTF_8))) {
            throw failed("state");
        }
        JsonNode claims = idToken(code, st.path("v").asText());
        if (!st.path("n").asText().equals(claims.path("nonce").asText(null))) {
            throw failed("nonce");
        }
        boolean verified = claims.path("email_verified").asBoolean(false)
                || "true".equals(claims.path("email_verified").asText());
        // 묶인 신원에도 묻는다 — 도메인을 정하기 전에 묶인 사람이 그 묶음으로 계속 들어오지 못하게.
        allowedDomains.refusal(issuer, claims, verified).filter(why -> !allowedOneByOne(claims, verified))
                .ifPresent(why -> {
                    throw outsideDomains(claims, why);
                });
        String email = claims.path("email").isTextual() && (verified || !requireVerifiedEmail)
                ? claims.path("email").asText() : null;
        String name = claims.path("name").isTextual() ? claims.path("name").asText() : null;
        String userId = identities.accountFor(claims.path("iss").asText(), claims.path("sub").asText(), email, name);
        identities.signedIn(userId, claims);
        LoginStep step = login.openForIdp(userId, replaced);
        return new Finished(step.sessionCookie(), st.path("rt").asText("/"));
    }

    public record Finished(String sessionCookie, String returnTo) {
    }

    private JsonNode idToken(String code, String verifier) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", redirectUri);
        form.put("code_verifier", verifier);
        Map<String, String> headers = new LinkedHashMap<>();
        if (clientSecret.isEmpty()) {
            form.put("client_id", clientId);
        } else {
            String basic = URLEncoder.encode(clientId, StandardCharsets.UTF_8) + ":"
                    + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8);
            headers.put("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    basic.getBytes(StandardCharsets.UTF_8)));
        }
        String body;
        try {
            body = egress.postForm(EgressTarget.CUSTOMER_BOUNDARY, discovery().tokenEndpoint(), form, headers,
                    TIMEOUT_MS);
        } catch (EgressHttpException e) {
            log.warn("identity provider token endpoint refused the code: status {}", e.statusCode());
            throw failed("token");
        } catch (IOException e) {
            log.warn("identity provider token endpoint unreachable: {}", e.getClass().getSimpleName());
            throw failed("token");
        }
        String idToken;
        try {
            idToken = JsonMappers.DEFAULT.readTree(body).path("id_token").asText(null);
        } catch (IOException e) {
            throw failed("token");
        }
        return idTokens.verifyClaims(idToken, JwtIdentityVerifier.Kind.ID).orElseThrow(() -> failed("id_token"));
    }

    private Discovery discovery() {
        Discovery d = discovery;
        if (d != null) {
            return d;
        }
        String base = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
        try {
            JsonNode m = JsonMappers.DEFAULT.readTree(egress.getJson(EgressTarget.CUSTOMER_BOUNDARY,
                    base + "/.well-known/openid-configuration", Map.of("Accept", "application/json"), TIMEOUT_MS));
            // 발급자가 자기 이름을 설정과 같게 말할 때만 믿는다.
            if (!issuer.equals(m.path("issuer").asText(null))) {
                throw failed("discovery");
            }
            d = new Discovery(m.path("authorization_endpoint").asText(), m.path("token_endpoint").asText());
            if (d.authorizationEndpoint().isBlank() || d.tokenEndpoint().isBlank()) {
                throw failed("discovery");
            }
            discovery = d;
            return d;
        } catch (IOException e) {
            log.warn("identity provider metadata unreachable: {}", e.getClass().getSimpleName());
            throw failed("discovery");
        }
    }

    // 묶인 계정이 다른 주소의 것이면 들이지 않는다 — 목록에서 그 주소를 뺄 때 끊을 계정을 찾지 못한다.
    private boolean allowedOneByOne(JsonNode claims, boolean verified) {
        String email = claims.path("email").asText();
        return verified && allowedEmails.contains(email)
                && identities.boundAccount(claims.path("iss").asText(), claims.path("sub").asText())
                        .map(email::equalsIgnoreCase).orElse(true);
    }

    private AuthRejected failed(String step) {
        log.warn("identity provider sign-in refused at {}", step);
        audit.record(null, AuditEntry.Action.LOGIN_REFUSED, "idp", step);
        return new AuthRejected(AuthRejected.IDP_FAILED, 401, "sign-in with the identity provider did not complete");
    }

    private AuthRejected outsideDomains(JsonNode claims, String why) {
        log.warn("identity provider sign-in refused: {}", why);
        audit.record(identities.boundAccount(claims.path("iss").asText(), claims.path("sub").asText()).orElse(null),
                AuditEntry.Action.LOGIN_REFUSED, "idp", why);
        return new AuthRejected(AuthRejected.IDP_DOMAIN_NOT_ALLOWED, 403,
                "this deployment admits verified accounts of its allowed domains only");
    }

    // 열린 리다이렉트가 되지 않게 — 이 quring 안의 경로만 돌려보낸다.
    static String safeReturn(String returnTo) {
        if (returnTo == null || !returnTo.startsWith("/") || returnTo.startsWith("//") || returnTo.contains("\\")
                || returnTo.length() > MAX_RETURN_CHARS || returnTo.chars().anyMatch(Character::isISOControl)) {
            return "/";
        }
        return returnTo;
    }

    private static String random(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
