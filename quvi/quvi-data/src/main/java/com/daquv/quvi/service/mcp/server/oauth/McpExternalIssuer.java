package com.daquv.quvi.service.mcp.server.oauth;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.client.egress.EndpointCandidates;
import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.sql.access.RequestAttributeWire;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 고객이 신뢰하는 외부 발급자(IdP·인가 서버)의 access token(JWT) 을 MCP 호출에서 받는 검증 — QUVI 는 이 경우 인가 서버가 아니라
 * resource server 다. 설정이 비어 있으면 꺼져 있고 지금과 같다.
 *
 * <p>검증은 일부러 좁다. 받을 알고리즘은 설정의 허용 목록({@code algorithms}, 기본 {@code RS256})이고, 알고리즘은 키에 묶인다 —
 * JWKS 키의 종류가 알고리즘을 정하고 헤더의 {@code alg} 는 그 키의 알고리즘과 같을 때만 받는다. 헤더가 알고리즘을 고르지 못하니
 * {@code none}·{@code HS256} 혼동이 구조상 없다. {@code iss}·{@code aud}·{@code exp}·{@code iat} 가 필수이고, access token 이 아닌 것(ID·refresh)은 거절한다 —
 * 헤더 {@code typ=at+jwt} 이거나 claim {@code typ=Bearer} 일 때만 받는다.
 * <b>audience 는 표면마다 그 표면의 주소</b>여야 한다 — {@code /mcp/data} 용 token 이 다른 표면을 열지 못한다. 운영자 표면도
 * 받는다 — 그 표면의 floor 는 이 사람의 <b>역할</b>이 정하고, 역할은 IdP 역할 매핑이 claim 에서 준다(System Admin·Access Admin 은
 * 줄 수 없다).
 *
 * <p>사람은 token 의 claim 하나로 정한다({@code user-claim}). {@code email} 이면 {@code email_verified=true} 를 요구한다.
 * 이 사람이 QUVI 에 있는지는 여기서 판정하지 않는다 — 호출자(인증 전략)가 I-D3 에 따라 정한다.
 *
 * <p>프로토콜 claim 을 뺀 나머지는 모두 Request Attribute 가 된다. 어느 claim 이 권한에 쓰이는지는 운영자가 규칙에 적은 이름이
 * 정하고, 그 claim 을 사용자가 못 고치게 하는 것은 발급자의 몫이다 — 서명이 내용을 보증하지 않는다.
 *
 * <p>키는 발급자의 {@code jwks_uri}(OIDC metadata 의 {@code issuer} 가 설정과 같을 때만)에서 읽어 {@code kid} 로 고른다. 모르는
 * {@code kid} 가 오면 다시 읽되 짧은 간격으로 제한한다. 키를 읽지 못하고 캐시가 만료되면 <b>거절</b>한다(fail-closed). 조회는
 * QUVI 의 egress transport 를 지난다(사내 CA·proxy 설정). 조회는 한 번에 한 스레드만 하고, 살아 있는 캐시로 답할 수 있는 검증은 그
 * 조회를 기다리지 않는다.
 */
@Slf4j
@Component
public class McpExternalIssuer {

    /** 시계 오차 허용(초). */
    static final long SKEW_SECONDS = 60;
    static final long JWKS_TTL_MS = 10 * 60_000L;
    /** 모르는 kid 때문에 다시 읽는 간격의 하한 — 아무 token 이나 보내 발급자를 두드리지 못하게. */
    static final long JWKS_REFETCH_MIN_MS = 30_000L;
    /** 만료 이만큼 전부터 다시 읽는다 — 만료 순간 모든 검증이 한 조회를 기다리지 않게. */
    static final long JWKS_REFRESH_AHEAD_MS = 60_000L;
    private static final long READ_TIMEOUT_MS = 10_000L;
    private static final int MIN_MODULUS_BITS = 2048;
    // web_quvi OidcLoginSuccessHandler 의 목록과 같게 둔다 — 두 문이 같은 사람에게 다른 속성을 세우지 않게.
    private static final Set<String> PROTOCOL_CLAIMS = Set.of(
            "iss", "aud", "exp", "iat", "nbf", "jti", "azp", "nonce", "auth_time",
            "at_hash", "c_hash", "s_hash", "sid", "acr", "amr", "sub", "updated_at",
            "typ", "scope", "client_id", "session_state", "allowed-origins");

    /**
     * 검증을 통과한 token 의 주인. {@code attributes} 는 {@link RequestAttributeWire} 모양(없으면 null). {@code tokenId} 는 token 의
     * {@code jti}, {@code actingClient} 는 그 token 을 받은 client({@code client_id}, 없으면 {@code azp}) — Audit Log 줄에만 실리는
     * 값이고, 없으면 null 이다.
     */
    public record Access(String userId, String displayName, String attributes, String tokenId, String actingClient) {

        public Access(String userId, String displayName, String attributes) {
            this(userId, displayName, attributes, null, null);
        }
    }

    @FunctionalInterface
    interface JsonSource {
        String get(String url) throws IOException;
    }

    /** 지원하는 JWS 서명 알고리즘. 키의 종류(RSA·P-256·Ed25519)가 그중 하나를 정한다. */
    enum Algorithm {
        RS256("SHA256withRSA"),
        // JWS 의 ECDSA 서명은 R||S 64바이트다 — JDK 기본 SHA256withECDSA 는 DER 을 기대한다.
        ES256("SHA256withECDSAinP1363Format"),
        EdDSA("Ed25519");

        private final String jca;

        Algorithm(String jca) {
            this.jca = jca;
        }

        /** 헤더의 {@code alg} — JOSE 이름은 대소문자를 가린다. */
        static Optional<Algorithm> ofHeader(String alg) {
            for (Algorithm a : values()) {
                if (a.name().equals(alg)) {
                    return Optional.of(a);
                }
            }
            return Optional.empty();
        }
    }

    private record VerificationKey(Algorithm algorithm, PublicKey key) {
    }

    private record Keys(Map<String, VerificationKey> byKid, long fetchedAt) {
    }

    // Ed25519 공개키의 SubjectPublicKeyInfo 머리 — 뒤에 32바이트 x 를 붙이면 X.509 인코딩이다(RFC 8410).
    private static final byte[] ED25519_SPKI_PREFIX = {
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    private final McpOAuthServer oauth;
    private final JsonSource source;
    private final Clock clock;
    private final String issuer;
    private final String configuredJwksUrl;
    private final String userClaim;
    private final Set<Algorithm> algorithms;

    // 조회 스레드만 쓴다(한 번에 하나). 읽는 쪽은 잠그지 않는다.
    private volatile String resolvedJwksUrl;
    private volatile Keys keys;
    private final Object fetchLock = new Object();
    private long lastAttemptMs;                   // fetchLock 안에서만
    private CompletableFuture<Void> inFlight;     // fetchLock 안에서만 — 도는 조회가 없으면 null

    @Autowired
    public McpExternalIssuer(EgressHttpClient egress, McpOAuthServer oauth,
                             @Value("${quvi.oauth.trusted-issuer.url:}") String issuer,
                             @Value("${quvi.oauth.trusted-issuer.jwks-url:}") String jwksUrl,
                             @Value("${quvi.oauth.trusted-issuer.user-claim:email}") String userClaim,
                             @Value("${quvi.oauth.trusted-issuer.algorithms:RS256}") String algorithms) {
        // ET-I3 행 4 결정 전: 지금 동작(플래그가 켜지면 skip)을 그대로 두되, 대상 종류를 숨기지 않고 적는다.
        this(url -> egress.getJson(EgressTarget.CUSTOMER_BOUNDARY, url, Map.of("Accept", "application/json"),
                READ_TIMEOUT_MS), Clock.systemUTC(),
                oauth, issuer, jwksUrl, userClaim, algorithms);
    }

    McpExternalIssuer(JsonSource source, Clock clock, McpOAuthServer oauth, String issuer, String jwksUrl,
                      String userClaim) {
        this(source, clock, oauth, issuer, jwksUrl, userClaim, "RS256");
    }

    McpExternalIssuer(JsonSource source, Clock clock, McpOAuthServer oauth, String issuer, String jwksUrl,
                      String userClaim, String algorithms) {
        this.source = source;
        this.clock = clock;
        this.oauth = oauth;
        String configured = issuer == null ? "" : issuer.strip();
        String problem = configured.isEmpty() ? null : McpOAuthServer.httpUrlProblem(configured);
        Set<Algorithm> allowed = EnumSet.noneOf(Algorithm.class);
        for (String name : (algorithms == null ? "" : algorithms).strip().split("[,\\s]+")) {
            Algorithm algorithm = null;
            for (Algorithm a : Algorithm.values()) {
                if (a.name().equalsIgnoreCase(name)) {
                    algorithm = a;
                }
            }
            if (algorithm != null) {
                allowed.add(algorithm);
            } else if (!name.isEmpty() && problem == null) {
                // 모르는 이름을 건너뛰고 켜면 운영자가 끈 줄 아는 알고리즘이 남거나, 고른 알고리즘 없이 도는 것을 모른다.
                problem = "algorithms 에 모르는 이름 '" + name + "' — "
                        + EnumSet.allOf(Algorithm.class) + " 중에서 고른다";
            }
        }
        if (allowed.isEmpty()) {
            allowed.add(Algorithm.RS256);
        }
        if (problem != null && !configured.isEmpty()) {
            log.warn("quvi.oauth.trusted-issuer 를 켜지 않는다: {}", problem);
            configured = "";
        }
        this.issuer = configured;
        this.algorithms = allowed;
        this.configuredJwksUrl = jwksUrl == null ? "" : jwksUrl.strip();
        this.userClaim = userClaim == null || userClaim.isBlank() ? "email" : userClaim.strip();
    }

    public boolean enabled() {
        return !issuer.isEmpty();
    }

    public String issuer() {
        return issuer;
    }

    /** JWT 모양인가 — {@code qvo.} token 도 API key 도 아닌 {@code eyJ….….…}. 서명은 보지 않는다. */
    public static boolean looksLikeJwt(String token) {
        if (token == null || !token.startsWith("eyJ")) {
            return false;
        }
        int dots = 0;
        for (int i = 0; i < token.length(); i++) {
            if (token.charAt(i) == '.') {
                dots++;
            }
        }
        return dots == 2;
    }

    public Optional<Access> verify(String token, McpSurface surface) {
        if (!enabled() || surface == null || !looksLikeJwt(token)) {
            return Optional.empty();
        }
        try {
            return verifyChecked(token, surface);
        } catch (RuntimeException e) {
            return reject("malformed");
        }
    }

    /**
     * 거절 사유 한 줄 — 운영자가 401 의 원인을 볼 유일한 자리다. 사유 이름만 싣는다: token 값도 claim 값도 호출자가 정한 입력이라
     * 로그에 옮기지 않는다.
     */
    private static Optional<Access> reject(String reason) {
        log.warn("external issuer token rejected: {}", reason);
        return Optional.empty();
    }

    // 만료는 token 수명이 다하면 모든 client 에서 일어나고 client 가 refresh 로 회복한다 — WARN 이면 호출 수만큼 쌓여
    // signature·iss·aud 같은 진짜 이상 신호를 묻는다.
    private static Optional<Access> expired() {
        log.debug("external issuer token rejected: expired");
        return Optional.empty();
    }

    private Optional<Access> verifyChecked(String token, McpSurface surface) {
        String[] parts = token.split("\\.", -1);
        JsonNode header = json(parts[0]);
        JsonNode claims = json(parts[1]);
        Algorithm algorithm = Algorithm.ofHeader(header.path("alg").asText(null))
                .filter(algorithms::contains).orElse(null);
        if (algorithm == null) {
            return reject("alg");
        }
        String headerType = header.path("typ").asText(null);
        if (headerType != null && !"JWT".equalsIgnoreCase(headerType) && !"at+jwt".equalsIgnoreCase(headerType)) {
            return reject("typ");
        }
        String kid = header.path("kid").asText(null);
        if (kid == null || kid.isBlank()) {
            return reject("kid");
        }
        // iss·시간은 서명 전에 본다 — 서명이 없어도 거절할 token(다른 발급자·만료)이 모르는 kid 로 발급자를 다시 읽게 하지 않게.
        long now = clock.millis() / 1000;
        if (!issuer.equals(claims.path("iss").asText(null))) {
            return reject("iss");
        }
        if (!claims.path("exp").isNumber()
                || !claims.path("iat").isNumber() || claims.path("iat").asLong() - SKEW_SECONDS > now
                || (claims.has("nbf") && claims.path("nbf").asLong() - SKEW_SECONDS > now)) {
            return reject("time");
        }
        if (claims.path("exp").asLong() + SKEW_SECONDS < now) {
            return expired();
        }
        VerificationKey key = keyFor(kid);
        if (key == null) {
            return reject("jwks");
        }
        // 키가 알고리즘을 정한다 — RSA 키의 kid 로 ES256 을, EC 키의 kid 로 RS256 을 고르지 못한다.
        if (key.algorithm() != algorithm) {
            return reject("alg");
        }
        if (!signatureValid(parts, key)) {
            return reject("signature");
        }
        if (!audienceMatches(claims.path("aud"), surface)) {
            return reject("aud");
        }
        // access token 이라는 표지가 있어야 한다 — 헤더 typ=at+jwt(RFC 9068) 이거나 claim typ=Bearer(Keycloak). 둘 다 없으면 ID
        // token 일 수 있어 거절한다. claim typ 이 있는데 Bearer 가 아니면(ID·Refresh·Offline) 헤더가 무엇이든 거절한다.
        boolean accessByHeader = "at+jwt".equalsIgnoreCase(headerType);
        boolean accessByClaim = "Bearer".equalsIgnoreCase(claims.path("typ").asText(null));
        if ((claims.has("typ") && !accessByClaim) || (!accessByHeader && !accessByClaim)) {
            return reject("typ");
        }
        String userId = claims.path(userClaim).asText(null);
        if (userId == null || userId.isBlank()) {
            return reject("user");
        }
        if ("email".equals(userClaim) && !claims.path("email_verified").asBoolean(false)) {
            return reject("email_verified");
        }
        String name = claims.path("name").asText(null);
        // 그 token 을 받은 client — 어느 agent 가 그 사람을 대신해 불렀는지는 token 의 client 가 말한다. 기록에만 싣는다.
        String client = textOrNull(claims.path("client_id"));
        if (client == null) {
            client = textOrNull(claims.path("azp"));
        }
        return Optional.of(new Access(userId.strip(), name == null || name.isBlank() ? userId.strip() : name,
                attributesOf(claims), textOrNull(claims.path("jti")), client));
    }

    private static String textOrNull(JsonNode node) {
        return node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
    }

    private boolean audienceMatches(JsonNode aud, McpSurface surface) {
        String expected = McpOAuthServer.normalize(oauth.resourceOf(surface));
        if (expected == null) {
            return false;
        }
        if (aud.isTextual()) {
            return expected.equals(McpOAuthServer.normalize(aud.asText()));
        }
        if (aud.isArray()) {
            for (JsonNode a : aud) {
                if (a.isTextual() && expected.equals(McpOAuthServer.normalize(a.asText()))) {
                    return true;
                }
            }
        }
        return false;
    }

    private String attributesOf(JsonNode claims) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> claim : claims.properties()) {
            String name = claim.getKey();
            JsonNode value = claim.getValue();
            if (PROTOCOL_CLAIMS.contains(name) || value == null || value.isNull()) {
                continue;
            }
            if (value.isArray()) {
                List<String> values = new ArrayList<>();
                for (JsonNode v : value) {
                    if (v.isValueNode() && !v.isNull()) {
                        values.add(v.asText());
                    }
                }
                if (!values.isEmpty()) {
                    attributes.put(name, values);
                }
            } else if (value.isValueNode()) {
                attributes.put(name, value.asText());
            }
        }
        return attributes.isEmpty() ? null : RequestAttributeWire.encode(attributes);
    }

    // ── 키 ──────────────────────────────────────────────────────────────────

    private boolean signatureValid(String[] parts, VerificationKey key) {
        try {
            Signature signature = Signature.getInstance(key.algorithm().jca);
            signature.initVerify(key.key());
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            return signature.verify(Base64.getUrlDecoder().decode(parts[2]));
        } catch (Exception e) {
            return false;
        }
    }

    // 발급자 조회(최악 timeout 몇 번)를 lock 안에서 기다리지 않는다 — 그러면 서명 전의 모르는 kid 하나가 같은 발급자의 정상 검증을
    // 모두 세운다. lock 은 누가 조회할지만 정하고, 캐시가 살아 있는 검증은 그 캐시로 바로 답한다.
    private VerificationKey keyFor(String kid) {
        long now = clock.millis();
        Keys current = keys;
        boolean fresh = current != null && now - current.fetchedAt() < JWKS_TTL_MS;
        boolean known = fresh && current.byKid().containsKey(kid);
        if (known && now - current.fetchedAt() < JWKS_TTL_MS - JWKS_REFRESH_AHEAD_MS) {
            return current.byKid().get(kid);
        }
        CompletableFuture<Void> mine = null;
        CompletableFuture<Void> theirs;
        synchronized (fetchLock) {
            theirs = inFlight;
            if (theirs == null && now - lastAttemptMs >= JWKS_REFETCH_MIN_MS) {
                lastAttemptMs = now;
                mine = new CompletableFuture<>();
                inFlight = mine;
            }
        }
        if (mine != null) {
            fetch(now, mine);
        } else if (!fresh && theirs != null) {
            // 답할 캐시가 없으니 이미 도는 조회를 기다린다.
            theirs.join();
        }
        current = keys;
        // 키를 못 읽어 캐시가 만료됐으면 거절한다 — 오래된 키로 계속 받지 않는다.
        if (current != null && now - current.fetchedAt() < JWKS_TTL_MS) {
            return current.byKid().get(kid);
        }
        return null;
    }

    private void fetch(long now, CompletableFuture<Void> mine) {
        try {
            keys = new Keys(load(), now);
        } catch (IOException | RuntimeException e) {
            log.warn("trusted-issuer 의 키를 읽지 못했다: {}", reasonOf(e));
        } finally {
            synchronized (fetchLock) {
                inFlight = null;
            }
            mine.complete(null);
        }
    }

    // 비-2xx 의 메시지에는 발급자 응답 본문이 통째로 실려 오므로 status 만 남긴다. TLS(PKIX)·DNS 원인은 cause 에 있다.
    private static String reasonOf(Exception e) {
        String reason = e instanceof EgressHttpException http ? "HTTP " + http.statusCode() : e.toString();
        Throwable cause = e.getCause();
        return cause == null ? reason : reason + " (cause: " + cause + ")";
    }

    private Map<String, VerificationKey> load() throws IOException {
        // jwks-url 칸에 서버를 여럿 적으면 이중화다 — 닿는 첫 서버에서 읽는다(EndpointHealth).
        JsonNode jwks = JsonMappers.DEFAULT.readTree(EndpointHealth.shared().call(jwksUrls(), EgressTarget.CUSTOMER_BOUNDARY, source::get));
        Map<String, VerificationKey> byKid = new HashMap<>();
        for (JsonNode k : jwks.path("keys")) {
            String kid = k.path("kid").asText(null);
            Algorithm algorithm = algorithmOf(k);
            if (kid == null || algorithm == null || !algorithms.contains(algorithm)
                    || (k.has("use") && !"sig".equals(k.path("use").asText()))
                    || (k.has("alg") && !algorithm.name().equals(k.path("alg").asText()))) {
                continue;
            }
            try {
                PublicKey key = publicKeyOf(algorithm, k);
                if (key != null) {
                    byKid.put(kid, new VerificationKey(algorithm, key));
                }
            } catch (Exception e) {
                // 읽을 수 없는 키 하나가 나머지를 막지 않는다. 남겨 두지 않으면 그 kid 의 token 은 키 조회 실패와 같은
                // `jwks` 거절로만 보인다.
                log.warn("trusted-issuer 키를 읽지 못해 건너뛴다 (kid={}): {}", kid, e.getClass().getSimpleName());
            }
        }
        // 쓸 키가 하나도 없는 응답(JSON 으로 온 오류 page, 잠시 빈 JWKS)은 읽기 실패다 — 캐시로 받으면 살아 있는 키를 TTL 동안
        // 지워 알려진 kid 의 token 까지 거절한다.
        if (byKid.isEmpty()) {
            throw new IOException("JWKS has no usable key for " + algorithms);
        }
        return byKid;
    }

    private static Algorithm algorithmOf(JsonNode jwk) {
        String crv = jwk.path("crv").asText();
        return switch (jwk.path("kty").asText()) {
            case "RSA" -> Algorithm.RS256;
            case "EC" -> "P-256".equals(crv) ? Algorithm.ES256 : null;
            case "OKP" -> "Ed25519".equals(crv) ? Algorithm.EdDSA : null;
            default -> null;
        };
    }

    /** 쓰지 않을 키(2048 비트 미만의 RSA)는 null. */
    private static PublicKey publicKeyOf(Algorithm algorithm, JsonNode jwk) throws GeneralSecurityException {
        Base64.Decoder b64 = Base64.getUrlDecoder();
        switch (algorithm) {
            case RS256 -> {
                BigInteger n = new BigInteger(1, b64.decode(jwk.path("n").asText()));
                BigInteger e = new BigInteger(1, b64.decode(jwk.path("e").asText()));
                return n.bitLength() < MIN_MODULUS_BITS ? null
                        : KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, e));
            }
            case ES256 -> {
                byte[] x = b64.decode(jwk.path("x").asText());
                byte[] y = b64.decode(jwk.path("y").asText());
                if (x.length != 32 || y.length != 32) {
                    throw new IllegalArgumentException("P-256 coordinates must be 32 bytes");
                }
                AlgorithmParameters p256 = AlgorithmParameters.getInstance("EC");
                p256.init(new ECGenParameterSpec("secp256r1"));
                return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(
                        new ECPoint(new BigInteger(1, x), new BigInteger(1, y)), p256.getParameterSpec(ECParameterSpec.class)));
            }
            case EdDSA -> {
                byte[] x = b64.decode(jwk.path("x").asText());
                if (x.length != 32) {
                    throw new IllegalArgumentException("Ed25519 key must be 32 bytes");
                }
                byte[] spki = new byte[ED25519_SPKI_PREFIX.length + x.length];
                System.arraycopy(ED25519_SPKI_PREFIX, 0, spki, 0, ED25519_SPKI_PREFIX.length);
                System.arraycopy(x, 0, spki, ED25519_SPKI_PREFIX.length, x.length);
                return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(spki));
            }
            default -> throw new IllegalStateException(algorithm.name());
        }
    }

    private List<String> jwksUrls() throws IOException {
        if (!configuredJwksUrl.isEmpty()) {
            return EndpointCandidates.parse(configuredJwksUrl);
        }
        if (resolvedJwksUrl == null) {
            String base = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
            JsonNode metadata = JsonMappers.DEFAULT.readTree(source.get(base + "/.well-known/openid-configuration"));
            // 발급자가 자기 이름을 설정과 같게 말할 때만 믿는다 — 다른 발급자의 키를 읽어 오지 않게.
            String named = metadata.path("issuer").asText(null);
            if (!issuer.equals(named)) {
                throw new IOException("metadata issuer mismatch: configured '" + issuer + "', metadata says '" + named + "'");
            }
            String jwks = metadata.path("jwks_uri").asText(null);
            if (jwks == null || jwks.isBlank()) {
                throw new IOException("metadata has no jwks_uri");
            }
            resolvedJwksUrl = jwks;
        }
        return List.of(resolvedJwksUrl);
    }

    private static JsonNode json(String base64Url) {
        try {
            return JsonMappers.DEFAULT.readTree(Base64.getUrlDecoder().decode(base64Url));
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
