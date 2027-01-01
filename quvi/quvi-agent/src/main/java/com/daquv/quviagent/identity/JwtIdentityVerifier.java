package com.daquv.quviagent.identity;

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
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.contract.Claims;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;

/**
 * JWT 를 신뢰하는 발급자 하나의 키로 검증한다 — {@code Authorization: Bearer} 의 access token 이면 사람의 키(quring 이 찍은
 * 토큰의 {@code sub}, 곧 {@code user_id})를 내고, IdP 로그인의 ID token 이면 claim 을 낸다.
 *
 * <p>불변식: 서명·{@code iss}·{@code aud}·{@code exp} 가 모두 맞는 토큰만 사람이 된다. 알고리즘은 설정이 허용한 것이고 키의 종류가
 * 하나를 정한다 — 헤더 {@code alg} 는 그 알고리즘과 같을 때만 받으니 헤더가 알고리즘을 고르지 못한다. 종류는 부르는 쪽이
 * 정한다({@link Kind}) — access token 으로 부르면 ID·refresh 는 거절한다: 헤더 {@code typ=at+jwt} 이거나 claim
 * {@code typ=Bearer} 일 때만 받는다. {@code name} 은 보일 이름의
 * 사본으로만 읽고 {@code email}·{@code locale} 은 읽지 않는다 — 인가에 쓰지 않는다.
 *
 * <p>트랩: 키를 읽지 못하고 캐시가 만료되면 거절한다(fail-closed). 모르는 {@code kid} 는 짧은 간격으로 제한해 다시 읽는다 — 아무
 * 토큰이나 보내 발급자를 두드리지 못하게. 거절 사유는 이름만 로그에 남기고 토큰·클레임 값은 남기지 않는다.
 */
@Slf4j
public final class JwtIdentityVerifier implements IdentityVerifier {

    /** 시계 오차 허용(초). */
    static final long SKEW_SECONDS = 60;
    static final long JWKS_TTL_MS = 10 * 60_000L;
    static final long JWKS_REFETCH_MIN_MS = 30_000L;
    private static final int MIN_MODULUS_BITS = 2048;
    private static final int MAX_TOKEN_CHARS = 16 * 1024;
    private static final int MAX_DISPLAY_NAME = 255;
    // Ed25519 공개키의 SubjectPublicKeyInfo 머리 — 뒤에 32바이트 x 를 붙이면 X.509 인코딩이다(RFC 8410).
    private static final byte[] ED25519_SPKI_PREFIX = {
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    /** 발급자의 JSON(metadata·JWKS)을 읽는다. 실패는 {@link IOException}. */
    @FunctionalInterface
    public interface JsonSource {
        String get(String url) throws IOException;
    }

    private record VerificationKey(JwtAlgorithm algorithm, PublicKey key) {
    }

    private record Keys(Map<String, VerificationKey> byKid, long fetchedAt) {
    }

    private final TrustedIssuer trusted;
    private final JsonSource source;
    private final Clock clock;
    private final Object fetchLock = new Object();
    private volatile Keys keys;
    private volatile String resolvedJwksUrl;
    private long lastAttemptMs;

    public JwtIdentityVerifier(TrustedIssuer trusted, JsonSource source, Clock clock) {
        this.trusted = trusted;
        this.source = source;
        this.clock = clock;
    }

    /** 무엇으로 받는 토큰인가 — 같은 서명·발급자·시간 검사 위에 종류의 검사만 다르다. */
    public enum Kind {
        /** access token — 헤더 {@code typ=at+jwt} 이거나 claim {@code typ=Bearer}. */
        ACCESS,
        /** OIDC ID token — access token 표시가 있으면 거절한다. {@code aud} 는 이 RP 의 client id 다. */
        ID
    }

    @Override
    public Optional<PersonKey> verify(String authorization) {
        if (authorization == null || authorization.length() > MAX_TOKEN_CHARS + 7
                || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        return verifyClaims(authorization.substring(7).strip(), Kind.ACCESS)
                .map(raw -> new PersonKey(raw.path("sub").asText(), displayName(raw)));
    }

    /** 검증을 모두 통과한 토큰의 claim 전체. 실패하면 비어 있고 이유의 이름만 로그에 남는다. */
    public Optional<JsonNode> verifyClaims(String token, Kind kind) {
        if (token == null || token.length() > MAX_TOKEN_CHARS) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || !token.startsWith("eyJ")) {
            return Optional.empty();
        }
        try {
            return verifyChecked(parts, kind);
        } catch (RuntimeException e) {
            return reject("malformed");
        }
    }

    private Optional<JsonNode> verifyChecked(String[] parts, Kind kind) {
        JsonNode header = json(parts[0]);
        Claims claims = readClaims(parts[1]);
        JwtAlgorithm algorithm = JwtAlgorithm.ofHeader(header.path("alg").asText(null))
                .filter(trusted.algorithms()::contains).orElse(null);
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
        // iss·시간은 서명 전에 본다 — 다른 발급자·만료 토큰의 모르는 kid 가 발급자를 다시 읽게 하지 않는다.
        if (!trusted.issuer().equals(claims.iss())) {
            return reject("iss");
        }
        long now = clock.millis() / 1000;
        if (claims.exp() == null || claims.exp() + SKEW_SECONDS < now) {
            return reject("exp");
        }
        JsonNode raw = json(parts[1]);
        if (raw.has("nbf") && raw.path("nbf").asLong() - SKEW_SECONDS > now) {
            return reject("nbf");
        }
        VerificationKey key = keyFor(kid);
        if (key == null) {
            return reject("jwks");
        }
        if (key.algorithm() != algorithm) {
            return reject("alg");
        }
        if (!signatureValid(parts, key)) {
            return reject("signature");
        }
        if (!audienceMatches(claims.aud())) {
            return reject("aud");
        }
        boolean accessByHeader = "at+jwt".equalsIgnoreCase(headerType);
        boolean accessByClaim = "Bearer".equalsIgnoreCase(raw.path("typ").asText(null));
        if (kind == Kind.ACCESS && ((raw.has("typ") && !accessByClaim) || (!accessByHeader && !accessByClaim))) {
            return reject("typ");
        }
        if (kind == Kind.ID && (accessByHeader || (raw.has("typ") && !"ID".equals(raw.path("typ").asText(null))))) {
            return reject("typ");
        }
        if (claims.sub() == null || claims.sub().isBlank()) {
            return reject("sub");
        }
        return Optional.of(raw);
    }

    // 보일 이름의 사본 — 사람의 같음과 인가에 쓰지 않는다. 글자가 아니거나 너무 길면 없는 것으로 본다.
    private static String displayName(JsonNode raw) {
        String name = raw.path("name").isTextual() ? raw.path("name").asText().strip() : "";
        return name.isEmpty() || name.length() > MAX_DISPLAY_NAME ? null : name;
    }

    private static <T> Optional<T> reject(String reason) {
        log.warn("identity token rejected: {}", reason);
        return Optional.empty();
    }

    private boolean audienceMatches(JsonNode aud) {
        if (aud == null) {
            return false;
        }
        if (aud.isTextual()) {
            return trusted.audience().equals(aud.asText());
        }
        if (aud.isArray()) {
            for (JsonNode a : aud) {
                if (a.isTextual() && trusted.audience().equals(a.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean signatureValid(String[] parts, VerificationKey key) {
        try {
            Signature signature = Signature.getInstance(key.algorithm().jca());
            signature.initVerify(key.key());
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            return signature.verify(Base64.getUrlDecoder().decode(parts[2]));
        } catch (Exception e) {
            return false;
        }
    }

    // ── 키 ──────────────────────────────────────────────────────────────────

    // 조회는 한 번에 한 스레드만 한다. 살아 있는 캐시에 kid 가 있으면 조회를 기다리지 않는다.
    private VerificationKey keyFor(String kid) {
        long now = clock.millis();
        Keys current = keys;
        if (current != null && now - current.fetchedAt() < JWKS_TTL_MS && current.byKid().containsKey(kid)) {
            return current.byKid().get(kid);
        }
        synchronized (fetchLock) {
            current = keys;
            if (current != null && now - current.fetchedAt() < JWKS_TTL_MS && current.byKid().containsKey(kid)) {
                return current.byKid().get(kid);
            }
            if (now - lastAttemptMs >= JWKS_REFETCH_MIN_MS) {
                lastAttemptMs = now;
                try {
                    keys = new Keys(load(), now);
                } catch (IOException | RuntimeException e) {
                    log.warn("identity issuer keys could not be read: {}", e.toString());
                }
            }
            current = keys;
        }
        // 키를 못 읽어 캐시가 만료됐으면 거절한다 — 오래된 키로 계속 받지 않는다.
        if (current != null && now - current.fetchedAt() < JWKS_TTL_MS) {
            return current.byKid().get(kid);
        }
        return null;
    }

    private Map<String, VerificationKey> load() throws IOException {
        JsonNode jwks = JsonMappers.DEFAULT.readTree(source.get(jwksUrl()));
        Map<String, VerificationKey> byKid = new HashMap<>();
        for (JsonNode k : jwks.path("keys")) {
            String kid = k.path("kid").asText(null);
            JwtAlgorithm algorithm = algorithmOf(k);
            if (kid == null || algorithm == null || !trusted.algorithms().contains(algorithm)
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
                log.warn("identity issuer key skipped (kid={}): {}", kid, e.getClass().getSimpleName());
            }
        }
        // 쓸 키가 하나도 없는 응답은 읽기 실패다 — 캐시로 받으면 살아 있는 키를 TTL 동안 지운다.
        if (byKid.isEmpty()) {
            throw new IOException("JWKS has no usable key for " + trusted.algorithms());
        }
        return byKid;
    }

    private String jwksUrl() throws IOException {
        if (!trusted.jwksUrl().isEmpty()) {
            return trusted.jwksUrl();
        }
        if (resolvedJwksUrl == null) {
            String issuer = trusted.issuer();
            String base = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
            JsonNode metadata = JsonMappers.DEFAULT.readTree(source.get(base + "/.well-known/openid-configuration"));
            // 발급자가 자기 이름을 설정과 같게 말할 때만 믿는다 — 다른 발급자의 키를 읽어 오지 않게.
            if (!issuer.equals(metadata.path("issuer").asText(null))) {
                throw new IOException("metadata issuer does not match the configured one");
            }
            String jwks = metadata.path("jwks_uri").asText(null);
            if (jwks == null || jwks.isBlank()) {
                throw new IOException("metadata has no jwks_uri");
            }
            resolvedJwksUrl = jwks;
        }
        return resolvedJwksUrl;
    }

    private static JwtAlgorithm algorithmOf(JsonNode jwk) {
        String crv = jwk.path("crv").asText();
        return switch (jwk.path("kty").asText()) {
            case "RSA" -> JwtAlgorithm.RS256;
            case "EC" -> "P-256".equals(crv) ? JwtAlgorithm.ES256 : null;
            case "OKP" -> "Ed25519".equals(crv) ? JwtAlgorithm.EdDSA : null;
            default -> null;
        };
    }

    /** 쓰지 않을 키(2048 비트 미만의 RSA)는 null. */
    private static PublicKey publicKeyOf(JwtAlgorithm algorithm, JsonNode jwk) throws GeneralSecurityException {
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
                        new ECPoint(new BigInteger(1, x), new BigInteger(1, y)),
                        p256.getParameterSpec(ECParameterSpec.class)));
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

    private static JsonNode json(String base64Url) {
        try {
            return JsonMappers.DEFAULT.readTree(Base64.getUrlDecoder().decode(base64Url));
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static Claims readClaims(String payload) {
        try {
            return JsonMappers.DEFAULT.treeToValue(json(payload), Claims.class);
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
