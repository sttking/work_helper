package com.daquv.quvi.service.mcp.server.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.sql.access.RequestAttributeWire;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: invariant — 외부 발급자의 access token 은 서명·발급자·시간·audience 를 모두 지킬 때만 사람을 세운다. audience 는
 * 그 표면의 주소이고 옛 운영자 표면의 주소는 받지 않는다. 받을 알고리즘은 설정의 허용 목록(기본 RS256)이고 키의 종류가 알고리즘을
 * 정한다 — 헤더는 그 키의 알고리즘만 말할 수 있고(none·HS256·목록 밖의 알고리즘·다른 키 종류의 알고리즘은 거절) access
 * token 이 아닌 것(ID·refresh)은 거절한다. email 로 사람을 정하면 email_verified 를 요구한다. 키는 kid 로 고르고, 모르는 kid 로
 * 발급자를 두드리지 못하며, 키를 읽지 못해 캐시가 만료되면 거절한다. 느린 키 조회가 살아 있는 캐시로 답할 검증을 세우지 않는다.
 * 꺼져 있으면 아무것도 받지 않는다.
 *
 * Rule: MSF-IA10
 */
@Isolated
class McpExternalIssuerTest {

    private static final String BASE = "https://quvi.example.com";
    private static final String ISSUER = "https://auth.example.com/realms/acme";
    private static final String NL2SQL = BASE + "/mcp/data";
    private static final String FORMER_OPERATOR_DOOR = BASE + "/mcp/quvibot";
    private static final long NOW = Instant.parse("2026-10-21T12:00:00Z").getEpochSecond();

    private KeyPair key;
    private KeyPair otherKey;
    private final AtomicLong clockMs = new AtomicLong(NOW * 1000);
    private final AtomicInteger fetches = new AtomicInteger();
    private String jwks;
    private volatile boolean fetchFails;
    // 둘 다 있으면 JWKS 조회가 들어온 것을 알리고 풀릴 때까지 멈춘다 — 느린 발급자.
    private volatile CountDownLatch jwksEntered;
    private volatile CountDownLatch jwksRelease;
    private McpOAuthServer oauth;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        key = gen.generateKeyPair();
        otherKey = gen.generateKeyPair();
        jwks = jwksOf(Map.of("k1", key));
        oauth = mock(McpOAuthServer.class);
        when(oauth.resourceOf(any(McpSurface.class)))
                .thenAnswer(inv -> BASE + ((McpSurface) inv.getArgument(0)).getPath());
    }

    private McpExternalIssuer issuer(String userClaim) {
        return issuer(userClaim, "RS256");
    }

    private McpExternalIssuer issuer(String userClaim, String algorithms) {
        return new McpExternalIssuer(url -> {
            fetches.incrementAndGet();
            if (fetchFails) {
                throw new IOException("down");
            }
            CountDownLatch entered = jwksEntered;
            CountDownLatch release = jwksRelease;
            if (url.endsWith("/certs") && entered != null && release != null) {
                entered.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return url.endsWith("/.well-known/openid-configuration")
                    ? "{\"issuer\":\"" + ISSUER + "\",\"jwks_uri\":\"" + ISSUER + "/certs\"}" : jwks;
        }, mutableClock(), oauth, ISSUER, "", userClaim, algorithms);
    }

    private McpExternalIssuer issuer() {
        return issuer("email");
    }

    private Clock mutableClock() {
        return new Clock() {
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
                return Instant.ofEpochMilli(clockMs.get());
            }
        };
    }

    // ── 통과 ────────────────────────────────────────────────────────────────

    @Test
    void aKeycloakShapedTokenPasses_andEveryClaimButTheProtocolOnesBecomesAnAttribute() throws Exception {
        Map<String, Object> claims = valid(NL2SQL);
        claims.put("groups", List.of("sales", "audit"));
        claims.put("dept", "d-10");
        claims.put("scope", "openid email quvi-data");
        claims.put("session_state", "s-1");
        claims.put("realm_access", Map.of("roles", List.of("offline_access")));

        McpExternalIssuer.Access access = issuer()
                .verify(token("k1", key, "RS256", claims), McpSurface.DATA).orElseThrow();

        assertThat(access.userId()).isEqualTo("kim@acme.com");
        assertThat(access.displayName()).isEqualTo("Kim");
        Map<String, Object> attributes = RequestAttributeWire.decodeRaw(access.attributes());
        // 객체 값(realm_access)은 문자열로 접을 수 없어 빠진다.
        assertThat(attributes).containsOnlyKeys("email", "email_verified", "name", "groups", "dept");
        assertThat(attributes.get("groups")).isEqualTo(List.of("sales", "audit"));
        assertThat(attributes.get("dept")).isEqualTo("d-10");
    }

    @Test
    void theSubjectClaimNeedsNoVerifiedEmail() throws Exception {
        Map<String, Object> claims = valid(NL2SQL);
        claims.put("email_verified", false);

        assertThat(issuer("sub").verify(token("k1", key, "RS256", claims), McpSurface.DATA))
                .map(McpExternalIssuer.Access::userId).contains("9f1c-uuid");
    }

    // ── 거절 ────────────────────────────────────────────────────────────────

    @Test
    void everyMalformedOrUntrustedTokenIsRefused() throws Exception {
        McpExternalIssuer issuer = issuer();
        List<String> refused = new ArrayList<>();

        refused.add(token("k1", key, "RS256", with(valid(NL2SQL), "aud", "https://other.example.com")));
        refused.add(token("k1", key, "RS256", valid(FORMER_OPERATOR_DOOR)));                       // 옛 운영자 표면의 audience
        refused.add(token("k1", key, "RS256", valid(BASE)));                         // 배포 주소는 표면 audience 가 아니다
        refused.add(token("k1", key, "RS256", with(valid(NL2SQL), "typ", "ID")));
        refused.add(token("k1", key, "RS256", with(valid(NL2SQL), "typ", "Refresh")));
        refused.add(token("k1", key, "RS256", with(valid(NL2SQL), "exp", NOW - 3600)));
        refused.add(token("k1", key, "RS256", with(valid(NL2SQL), "iat", NOW + 3600)));
        refused.add(token("k1", key, "RS256", without(valid(NL2SQL), "exp")));
        refused.add(token("k1", key, "RS256", without(valid(NL2SQL), "iat")));
        refused.add(token("k1", key, "RS256", with(valid(NL2SQL), "email_verified", false)));
        refused.add(token("k1", key, "RS256", without(valid(NL2SQL), "email_verified")));
        refused.add(token("k1", key, "RS256", without(valid(NL2SQL), "email")));
        refused.add(token("k1", key, "RS256", with(valid(NL2SQL), "iss", "https://evil.example.com")));
        refused.add(token("k1", otherKey, "RS256", valid(NL2SQL)));                  // 다른 키로 서명
        refused.add(token("k1", key, "RS512", valid(NL2SQL)));                       // 지원하지 않는 알고리즘
        refused.add(token("k1", key, "none", valid(NL2SQL)));
        refused.add(hs256(valid(NL2SQL)));
        refused.add(token("unknown", key, "RS256", valid(NL2SQL)));
        refused.add(token(null, key, "RS256", valid(NL2SQL)));

        for (String t : refused) {
            assertThat(issuer.verify(t, McpSurface.DATA)).as(t.substring(0, 20)).isEmpty();
        }
    }

    /** 같은 realm 의 token 을 두 resource server(QUVI·gateway)가 다르게 판정하지 않게 — access token 이라는 표지가 있어야 한다. */
    @Test
    void aRefusedToken_leavesOneLineNamingTheReason_andNeverTheTokenOrItsClaims() throws Exception {
        McpExternalIssuer issuer = issuer();
        Map<String, Object> wrongAudience = valid(FORMER_OPERATOR_DOOR);
        wrongAudience.put("email", "secret-person@acme.com");
        Map<String, Object> wrongIssuer = valid(NL2SQL);
        wrongIssuer.put("iss", "https://evil.example.com");
        Map<String, Object> idToken = valid(NL2SQL);
        idToken.put("typ", "ID");
        Map<String, Object> unverified = valid(NL2SQL);
        unverified.put("email_verified", false);
        Map<String, Object> expired = valid(NL2SQL);
        expired.put("exp", NOW - 3600);
        Map<String, Object> issuedInTheFuture = valid(NL2SQL);
        issuedInTheFuture.put("iat", NOW + 3600);
        String signedByOther = token("k1", otherKey, "RS256", valid(NL2SQL));
        String wrongAudienceToken = token("k1", key, "RS256", wrongAudience);

        Logger logger = (Logger) LoggerFactory.getLogger(McpExternalIssuer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level level = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        try {
            issuer.verify(wrongAudienceToken, McpSurface.DATA);
            issuer.verify(token("k1", key, "RS256", wrongIssuer), McpSurface.DATA);
            issuer.verify(token("k1", key, "RS256", idToken), McpSurface.DATA);
            issuer.verify(token("k1", key, "RS256", unverified), McpSurface.DATA);
            issuer.verify(token("k1", key, "RS256", expired), McpSurface.DATA);
            issuer.verify(token("k1", key, "RS256", issuedInTheFuture), McpSurface.DATA);
            issuer.verify(signedByOther, McpSurface.DATA);
            issuer.verify(token("unknown-kid", key, "RS256", valid(NL2SQL)), McpSurface.DATA);
        } finally {
            logger.setLevel(level);
            logger.detachAppender(appender);
        }

        List<ILoggingEvent> events = appender.list.stream()
                .filter(e -> e.getFormattedMessage().startsWith("external issuer token rejected")).toList();
        List<String> lines = events.stream().map(ILoggingEvent::getFormattedMessage).toList();
        List<String> warns = events.stream().filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage).toList();
        // 만료는 client 가 refresh 로 회복하는 일상이라 DEBUG 다 — WARN 은 이상 신호만 남는다.
        assertThat(events).filteredOn(e -> e.getFormattedMessage().equals("external issuer token rejected: expired"))
                .singleElement().extracting(ILoggingEvent::getLevel).isEqualTo(Level.DEBUG);
        assertThat(warns).containsExactly(
                "external issuer token rejected: aud",
                "external issuer token rejected: iss",
                "external issuer token rejected: typ",
                "external issuer token rejected: email_verified",
                "external issuer token rejected: time",
                "external issuer token rejected: signature",
                "external issuer token rejected: jwks");
        assertThat(String.join("\n", lines)).doesNotContain("secret-person").doesNotContain(wrongAudienceToken);
    }

    @Test
    void onlyATokenMarkedAsAnAccessTokenIsTaken_byTheHeaderTypOrTheTypClaim() throws Exception {
        McpExternalIssuer issuer = issuer();

        // Keycloak 모양: 헤더 JWT + claim Bearer.
        assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL), "JWT"), McpSurface.DATA)).isPresent();
        // RFC 9068 모양: 헤더 at+jwt, typ claim 없음.
        assertThat(issuer.verify(token("k1", key, "RS256", without(valid(NL2SQL), "typ"), "at+jwt"),
                McpSurface.DATA)).isPresent();
        // 표지가 없다 — 헤더 JWT 이고 typ claim 도 없다(ID token 일 수 있다).
        assertThat(issuer.verify(token("k1", key, "RS256", without(valid(NL2SQL), "typ"), "JWT"),
                McpSurface.DATA)).isEmpty();
        // claim typ 이 Bearer 가 아니면 헤더가 at+jwt 여도 거절한다.
        assertThat(issuer.verify(token("k1", key, "RS256", with(valid(NL2SQL), "typ", "ID"), "at+jwt"),
                McpSurface.DATA)).isEmpty();
    }

    @Test
    void theDoorTakesATokenOnlyForItsOwnAudience() throws Exception {
        for (McpSurface surface : List.of(McpSurface.DATA, McpSurface.ONE)) {
            assertThat(issuer().verify(token("k1", key, "RS256", valid(BASE + surface.getPath())), surface))
                    .as(surface.name()).isPresent();
            assertThat(issuer().verify(token("k1", key, "RS256", valid(FORMER_OPERATOR_DOOR)), surface))
                    .as(surface + " refuses the former operator door's audience").isEmpty();
            assertThat(issuer().verify(token("k1", key, "RS256", valid(BASE + "/mcp/other")), surface))
                    .as(surface + " refuses another audience").isEmpty();
        }
    }

    @Test
    void aTokenIsTiedToItsSurface() throws Exception {
        String otherSurfaceToken = token("k1", key, "RS256", valid(FORMER_OPERATOR_DOOR));

        assertThat(issuer().verify(otherSurfaceToken, McpSurface.DATA)).isEmpty();
    }

    // ── 키 ──────────────────────────────────────────────────────────────────

    @Test
    void keysAreReadOnce_andAnUnknownKidCannotHammerTheIssuer() throws Exception {
        McpExternalIssuer issuer = issuer();
        String good = token("k1", key, "RS256", valid(NL2SQL));
        String unknown = token("zz", key, "RS256", valid(NL2SQL));

        issuer.verify(good, McpSurface.DATA);
        issuer.verify(good, McpSurface.DATA);
        int afterGood = fetches.get();
        for (int i = 0; i < 20; i++) {
            assertThat(issuer.verify(unknown, McpSurface.DATA)).isEmpty();
        }

        // 발급자 metadata 한 번 + JWKS 한 번이 처음이고, 모르는 kid 는 간격 안에서 다시 읽지 않는다.
        assertThat(afterGood).isEqualTo(2);
        assertThat(fetches.get()).isEqualTo(afterGood);
    }

    @Test
    void aRotatedKeyIsPickedUp_afterTheRefetchInterval() throws Exception {
        McpExternalIssuer issuer = issuer();
        assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isPresent();
        jwks = jwksOf(Map.of("k1", key, "k2", otherKey));
        String rotated = token("k2", otherKey, "RS256", valid(NL2SQL));

        assertThat(issuer.verify(rotated, McpSurface.DATA)).isEmpty();
        clockMs.addAndGet(McpExternalIssuer.JWKS_REFETCH_MIN_MS + 1);

        assertThat(issuer.verify(rotated, McpSurface.DATA)).isPresent();
    }

    @Test
    void aRefetchWithNoUsableKey_keepsTheKeysAlreadyRead() throws Exception {
        McpExternalIssuer issuer = issuer();
        String good = token("k1", key, "RS256", valid(NL2SQL));
        assertThat(issuer.verify(good, McpSurface.DATA)).isPresent();

        for (String answer : List.of("{\"error\":\"temporarily_unavailable\"}", "{\"keys\":[]}")) {
            jwks = answer;
            clockMs.addAndGet(McpExternalIssuer.JWKS_REFETCH_MIN_MS + 1);
            int before = fetches.get();
            assertThat(issuer.verify(token("zz", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
            assertThat(fetches.get()).isGreaterThan(before);

            assertThat(issuer.verify(good, McpSurface.DATA)).isPresent();
        }
    }

    @Test
    void aTokenFromAnotherIssuerOrExpired_withAnUnknownKid_doesNotMakeTheIssuerBeReadAgain() throws Exception {
        McpExternalIssuer issuer = issuer();
        assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isPresent();
        int afterGood = fetches.get();
        clockMs.addAndGet(McpExternalIssuer.JWKS_REFETCH_MIN_MS + 1);

        assertThat(issuer.verify(token("zz", key, "RS256", with(valid(NL2SQL), "iss", "https://other.example.com")),
                McpSurface.DATA)).isEmpty();
        assertThat(issuer.verify(token("zz", key, "RS256", with(valid(NL2SQL), "exp", NOW - 3600)),
                McpSurface.DATA)).isEmpty();

        assertThat(fetches.get()).isEqualTo(afterGood);
    }

    @Test
    void aSlowRefetchForAnUnknownKid_doesNotHoldBackATokenTheCacheCanAnswer() throws Exception {
        McpExternalIssuer issuer = issuer();
        String good = token("k1", key, "RS256", valid(NL2SQL));
        String unknown = token("zz", key, "RS256", valid(NL2SQL));
        assertThat(issuer.verify(good, McpSurface.DATA)).isPresent();
        clockMs.addAndGet(McpExternalIssuer.JWKS_REFETCH_MIN_MS + 1);
        jwksEntered = new CountDownLatch(1);
        jwksRelease = new CountDownLatch(1);

        CompletableFuture<Optional<McpExternalIssuer.Access>> slow =
                CompletableFuture.supplyAsync(() -> issuer.verify(unknown, McpSurface.DATA));
        try {
            assertThat(jwksEntered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(CompletableFuture.supplyAsync(() -> issuer.verify(good, McpSurface.DATA))
                    .get(5, TimeUnit.SECONDS)).isPresent();
        } finally {
            jwksRelease.countDown();
        }
        assertThat(slow.get(10, TimeUnit.SECONDS)).isEmpty();
    }

    @Test
    void nearExpiry_theKeysAreReadAgain_whileTheCacheStillAnswersEveryoneElse() throws Exception {
        McpExternalIssuer issuer = issuer();
        assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isPresent();
        clockMs.addAndGet(McpExternalIssuer.JWKS_TTL_MS - McpExternalIssuer.JWKS_REFRESH_AHEAD_MS + 1);
        Map<String, Object> later = valid(NL2SQL);
        later.put("iat", NOW + 600);
        later.put("exp", NOW + 7200);
        String good = token("k1", key, "RS256", later);
        jwksEntered = new CountDownLatch(1);
        jwksRelease = new CountDownLatch(1);

        CompletableFuture<Optional<McpExternalIssuer.Access>> refreshing =
                CompletableFuture.supplyAsync(() -> issuer.verify(good, McpSurface.DATA));
        try {
            assertThat(jwksEntered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(CompletableFuture.supplyAsync(() -> issuer.verify(good, McpSurface.DATA))
                    .get(5, TimeUnit.SECONDS)).isPresent();
        } finally {
            jwksRelease.countDown();
        }
        assertThat(refreshing.get(10, TimeUnit.SECONDS)).isPresent();

        // 미리 읽은 키라 처음 키의 만료가 지나도 발급자 없이 답한다.
        jwksEntered = null;
        fetchFails = true;
        clockMs.addAndGet(McpExternalIssuer.JWKS_REFRESH_AHEAD_MS);
        assertThat(issuer.verify(good, McpSurface.DATA)).isPresent();
    }

    @Test
    void whenTheKeysCannotBeRead_andTheCacheIsStale_everythingIsRefused() throws Exception {
        McpExternalIssuer issuer = issuer();
        String good = token("k1", key, "RS256", valid(NL2SQL));
        assertThat(issuer.verify(good, McpSurface.DATA)).isPresent();

        fetchFails = true;
        clockMs.addAndGet(McpExternalIssuer.JWKS_TTL_MS + 1);
        Map<String, Object> fresh = valid(NL2SQL);
        fresh.put("exp", NOW + 7200);
        fresh.put("iat", NOW + 600);

        assertThat(issuer.verify(token("k1", key, "RS256", fresh), McpSurface.DATA)).isEmpty();
    }

    @Test
    void theKeysComeFromTheIssuersMetadata_onlyWhenItNamesItselfAsConfigured() throws Exception {
        McpExternalIssuer mismatch = new McpExternalIssuer(url -> url.endsWith("openid-configuration")
                ? "{\"issuer\":\"https://other.example.com\",\"jwks_uri\":\"https://other.example.com/certs\"}" : jwks,
                mutableClock(), oauth, ISSUER, "", "email");

        assertThat(mismatch.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
    }

    @Test
    void whenTheKeysCannotBeRead_theLogNamesWhy_withoutTheIssuersResponseBody() throws Exception {
        McpExternalIssuer mismatch = new McpExternalIssuer(url -> "{\"issuer\":\"" + ISSUER + "/\",\"jwks_uri\":\"x\"}",
                mutableClock(), oauth, ISSUER, "", "email");
        McpExternalIssuer httpError = new McpExternalIssuer(url -> {
            throw new EgressHttpException(503, "HTTP 503 from " + url + ": <html>secret-body</html>", "<html>secret-body</html>");
        }, mutableClock(), oauth, ISSUER, "", "email");
        McpExternalIssuer untrusted = new McpExternalIssuer(url -> {
            throw new SSLHandshakeException("PKIX path building failed");
        }, mutableClock(), oauth, ISSUER, "", "email");
        McpExternalIssuer unresolved = new McpExternalIssuer(url -> {
            throw new IOException("egress request failed: " + url, new UnknownHostException("auth.example.com"));
        }, mutableClock(), oauth, ISSUER, "", "email");

        Logger logger = (Logger) LoggerFactory.getLogger(McpExternalIssuer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (McpExternalIssuer issuer : List.of(mismatch, httpError, untrusted, unresolved)) {
                assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
            }
        } finally {
            logger.detachAppender(appender);
        }

        List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("trusted-issuer 의 키를 읽지 못했다")).toList();
        assertThat(lines).hasSize(4);
        assertThat(lines.get(0)).contains("metadata issuer mismatch", "'" + ISSUER + "'", "'" + ISSUER + "/'");
        assertThat(lines.get(1)).contains("HTTP 503").doesNotContain("secret-body");
        assertThat(lines.get(2)).contains("SSLHandshakeException", "PKIX path building failed");
        assertThat(lines.get(3)).contains("UnknownHostException", "auth.example.com");
    }

    @Test
    void anUnreadableKeyIsSkippedWithItsKid_andTheOthersStillVerify() throws Exception {
        String unreadable = "{\"kty\":\"RSA\",\"kid\":\"broken\",\"use\":\"sig\",\"alg\":\"RS256\",\"n\":\"!!not-base64!!\",\"e\":\"AQAB\"}";
        jwks = jwksOf(Map.of("k1", key)).replace("\"keys\":[", "\"keys\":[" + unreadable + ",");
        McpExternalIssuer issuer = issuer();

        Logger logger = (Logger) LoggerFactory.getLogger(McpExternalIssuer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isPresent();
            assertThat(issuer.verify(token("broken", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("trusted-issuer 키를 읽지 못해 건너뛴다")).toList())
                .containsExactly("trusted-issuer 키를 읽지 못해 건너뛴다 (kid=broken): IllegalArgumentException");
    }

    // ── 알고리즘 ────────────────────────────────────────────────────────────

    @Test
    void byDefaultOnlyRs256IsTaken_evenWhenTheJwksAlsoHoldsEcAndEdKeys() throws Exception {
        KeyPair ec = ecKey();
        KeyPair ed = edKey();
        jwks = jwksOf(Map.of("k1", key, "e1", ec, "d1", ed));
        McpExternalIssuer issuer = issuer();

        assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isPresent();
        assertThat(issuer.verify(token("e1", ec, "ES256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
        assertThat(issuer.verify(token("d1", ed, "EdDSA", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
    }

    @Test
    void anAllowedEs256OrEdDsaTokenPasses() throws Exception {
        KeyPair ec = ecKey();
        KeyPair ed = edKey();
        jwks = jwksOf(Map.of("k1", key, "e1", ec, "d1", ed));
        McpExternalIssuer issuer = issuer("email", "RS256, ES256, EdDSA");

        assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isPresent();
        assertThat(issuer.verify(token("e1", ec, "ES256", valid(NL2SQL)), McpSurface.DATA))
                .map(McpExternalIssuer.Access::userId).contains("kim@acme.com");
        assertThat(issuer.verify(token("d1", ed, "EdDSA", valid(NL2SQL)), McpSurface.DATA))
                .map(McpExternalIssuer.Access::userId).contains("kim@acme.com");
    }

    /** RSA 를 믿을 수 없게 된 배포가 빠져나가는 길 — RS256 을 목록에서 빼면 RSA 키로 서명한 token 은 하나도 통하지 않는다. */
    @Test
    void withRs256LeftOutOfTheList_anRsaSignedTokenIsRefused() throws Exception {
        KeyPair ec = ecKey();
        jwks = jwksOf(Map.of("k1", key, "e1", ec));
        McpExternalIssuer issuer = issuer("email", "ES256");

        assertThat(issuer.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
        assertThat(issuer.verify(token("e1", ec, "ES256", valid(NL2SQL)), McpSurface.DATA)).isPresent();
    }

    @Test
    void theKeyDecidesTheAlgorithm_theHeaderCannotNameAnother() throws Exception {
        KeyPair ec = ecKey();
        KeyPair ed = edKey();
        jwks = jwksOf(Map.of("k1", key, "e1", ec, "d1", ed));
        McpExternalIssuer issuer = issuer("email", "RS256,ES256,EdDSA");

        // 서명은 그 헤더의 알고리즘으로 맞게 했다 — 다른 키 종류의 kid 를 가리킨 것만 틀렸다.
        assertThat(issuer.verify(token("k1", ec, "ES256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
        assertThat(issuer.verify(token("e1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
        assertThat(issuer.verify(token("e1", ed, "EdDSA", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
        assertThat(issuer.verify(token("d1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
        assertThat(issuer.verify(token("k1", key, "none", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
        assertThat(issuer.verify(hs256(valid(NL2SQL)), McpSurface.DATA)).isEmpty();
    }

    @Test
    void anUnknownAlgorithmNameKeepsTheIssuerOff_andNamesAreReadWithoutCase() {
        assertThat(new McpExternalIssuer(url -> jwks, mutableClock(), oauth, ISSUER, "", "email", "RS256,HS256")
                .enabled()).isFalse();
        assertThat(new McpExternalIssuer(url -> jwks, mutableClock(), oauth, ISSUER, "", "email", "none")
                .enabled()).isFalse();
        assertThat(new McpExternalIssuer(url -> jwks, mutableClock(), oauth, ISSUER, "", "email", "es256 eddsa")
                .enabled()).isTrue();
        assertThat(new McpExternalIssuer(url -> jwks, mutableClock(), oauth, ISSUER, "", "email", "")
                .enabled()).isTrue();
    }

    // ── 꺼짐 ────────────────────────────────────────────────────────────────

    @Test
    void whenNotConfigured_nothingIsAccepted() throws Exception {
        McpExternalIssuer off = new McpExternalIssuer(url -> jwks, mutableClock(), oauth, "", "", "email");
        McpExternalIssuer bad = new McpExternalIssuer(url -> jwks, mutableClock(), oauth, "ftp://x", "", "email");

        assertThat(off.enabled()).isFalse();
        assertThat(bad.enabled()).isFalse();
        assertThat(off.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isEmpty();
    }

    @Test
    void onlyAJwtShapeIsTreatedAsAnExternalToken() {
        assertThat(McpExternalIssuer.looksLikeJwt("eyJhbGciOi.eyJzdWIi.c2ln")).isTrue();
        assertThat(McpExternalIssuer.looksLikeJwt("qvo.eyJhIjoxfQ.sig")).isFalse();
        assertThat(McpExternalIssuer.looksLikeJwt("0a1b2c.1700000000.inst.sig")).isFalse();
        assertThat(McpExternalIssuer.looksLikeJwt("eyJ.a.b.c")).isFalse();
        assertThat(McpExternalIssuer.looksLikeJwt(null)).isFalse();
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────

    private static Map<String, Object> valid(String audience) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("iss", ISSUER);
        c.put("sub", "9f1c-uuid");
        c.put("aud", List.of(audience, "account"));
        c.put("typ", "Bearer");
        c.put("azp", "mcp-client");
        c.put("iat", NOW - 10);
        c.put("exp", NOW + 300);
        c.put("email", "kim@acme.com");
        c.put("email_verified", true);
        c.put("name", "Kim");
        return c;
    }

    private static Map<String, Object> with(Map<String, Object> c, String name, Object value) {
        c.put(name, value);
        return c;
    }

    private static Map<String, Object> without(Map<String, Object> c, String name) {
        c.remove(name);
        return c;
    }

    private String token(String kid, KeyPair signer, String alg, Map<String, Object> claims) throws Exception {
        return token(kid, signer, alg, claims, "JWT");
    }

    private String token(String kid, KeyPair signer, String alg, Map<String, Object> claims, String headerTyp)
            throws Exception {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", alg);
        header.put("typ", headerTyp);
        if (kid != null) {
            header.put("kid", kid);
        }
        String input = b64(JsonMappers.DEFAULT.writeValueAsBytes(header)) + "."
                + b64(JsonMappers.DEFAULT.writeValueAsBytes(claims));
        if ("none".equals(alg)) {
            return input + ".";
        }
        String jca = switch (alg) {
            case "RS512" -> "SHA512withRSA";
            case "ES256" -> "SHA256withECDSAinP1363Format";
            case "EdDSA" -> "Ed25519";
            default -> "SHA256withRSA";
        };
        Signature s = Signature.getInstance(jca);
        s.initSign(signer.getPrivate());
        s.update(input.getBytes(StandardCharsets.US_ASCII));
        return input + "." + b64(s.sign());
    }

    private String hs256(Map<String, Object> claims) throws Exception {
        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT", "kid", "k1");
        String input = b64(JsonMappers.DEFAULT.writeValueAsBytes(header)) + "."
                + b64(JsonMappers.DEFAULT.writeValueAsBytes(claims));
        Mac mac = Mac.getInstance("HmacSHA256");
        // 공개키를 비밀로 삼은 고전적 혼동 공격.
        mac.init(new SecretKeySpec(key.getPublic().getEncoded(), "HmacSHA256"));
        return input + "." + b64(mac.doFinal(input.getBytes(StandardCharsets.US_ASCII)));
    }

    private static String jwksOf(Map<String, KeyPair> keys) throws Exception {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, KeyPair> e : keys.entrySet()) {
            Map<String, Object> jwk = new LinkedHashMap<>();
            jwk.put("kid", e.getKey());
            jwk.put("use", "sig");
            if (e.getValue().getPublic() instanceof RSAPublicKey pub) {
                jwk.put("kty", "RSA");
                jwk.put("alg", "RS256");
                jwk.put("n", b64(unsigned(pub.getModulus())));
                jwk.put("e", b64(unsigned(pub.getPublicExponent())));
            } else if (e.getValue().getPublic() instanceof ECPublicKey pub) {
                jwk.put("kty", "EC");
                jwk.put("crv", "P-256");
                jwk.put("alg", "ES256");
                jwk.put("x", b64(fixed32(pub.getW().getAffineX())));
                jwk.put("y", b64(fixed32(pub.getW().getAffineY())));
            } else {
                byte[] spki = e.getValue().getPublic().getEncoded();
                jwk.put("kty", "OKP");
                jwk.put("crv", "Ed25519");
                jwk.put("alg", "EdDSA");
                jwk.put("x", b64(Arrays.copyOfRange(spki, spki.length - 32, spki.length)));
            }
            list.add(jwk);
        }
        return JsonMappers.DEFAULT.writeValueAsString(Map.of("keys", list));
    }

    private static KeyPair ecKey() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        return gen.generateKeyPair();
    }

    private static KeyPair edKey() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    private static byte[] fixed32(BigInteger n) {
        byte[] bytes = unsigned(n);
        byte[] out = new byte[32];
        System.arraycopy(bytes, 0, out, 32 - bytes.length, bytes.length);
        return out;
    }

    private static byte[] unsigned(BigInteger n) {
        byte[] bytes = n.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] trimmed = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return bytes;
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Test
    void theKeysComeFromTheNextJwksServer_whenTheFirstIsUnreachable() throws Exception {
        McpExternalIssuer redundant = new McpExternalIssuer(url -> {
            if (url.startsWith("https://jwks-down.invalid")) {
                throw new IOException("refused", new ConnectException("refused"));
            }
            return jwks;
        }, mutableClock(), oauth, ISSUER, "https://jwks-down.invalid/certs https://jwks-up.invalid/certs", "email");

        assertThat(redundant.verify(token("k1", key, "RS256", valid(NL2SQL)), McpSurface.DATA)).isPresent();
    }
}
