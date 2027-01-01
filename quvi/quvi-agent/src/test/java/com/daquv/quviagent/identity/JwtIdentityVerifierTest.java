package com.daquv.quviagent.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.PrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.time.ZoneId;
import java.util.List;

/**
 * invariant — 서명·iss·aud·exp 가 모두 맞는 access token 만 사람이 되고, 알고리즘은 설정이 허용한 것과 키의 종류가 정하며 헤더가 고르지
 * 못한다. 키를 읽지 못하고 캐시가 만료되면 거절한다.
 */
class JwtIdentityVerifierTest {

    private static final String ISSUER = "https://idp.example/realm";
    private static final String AUDIENCE = "https://agent.example/api";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-15T00:00:00Z"));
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
            return now.get();
        }
    };

    private static KeyPair rsa;
    private static KeyPair ec;
    private final AtomicInteger jwksReads = new AtomicInteger();
    private final AtomicReference<String> jwks = new AtomicReference<>();

    @BeforeAll
    static void keys() throws Exception {
        KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
        rsaGen.initialize(2048);
        rsa = rsaGen.generateKeyPair();
        KeyPairGenerator ecGen = KeyPairGenerator.getInstance("EC");
        ecGen.initialize(new ECGenParameterSpec("secp256r1"));
        ec = ecGen.generateKeyPair();
    }

    @BeforeEach
    void publishTheRsaKey() throws Exception {
        jwks.set(jwksJson("rsa-1", (RSAPublicKey) rsa.getPublic()));
    }

    private JwtIdentityVerifier verifier(EnumSet<JwtAlgorithm> algorithms) {
        TrustedIssuer trusted = new TrustedIssuer(ISSUER, "https://idp.example/jwks", AUDIENCE, algorithms);
        return new JwtIdentityVerifier(trusted, url -> {
            jwksReads.incrementAndGet();
            String body = jwks.get();
            if (body == null) {
                throw new IOException("issuer down");
            }
            return body;
        }, clock);
    }

    private JwtIdentityVerifier verifier() {
        return verifier(EnumSet.of(JwtAlgorithm.RS256));
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String b64(String json) {
        return b64(json.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] unsigned(BigInteger n, int length) {
        byte[] raw = n.toByteArray();
        byte[] out = new byte[length];
        int copy = Math.min(raw.length, length);
        System.arraycopy(raw, raw.length - copy, out, length - copy, copy);
        return out;
    }

    private static String jwksJson(String kid, RSAPublicKey key) throws Exception {
        return JSON.writeValueAsString(Map.of("keys", List.of(Map.of("kty", "RSA", "kid", kid, "use", "sig",
                "n", b64(unsigned(key.getModulus(), 256)), "e", b64(key.getPublicExponent().toByteArray())))));
    }

    private static String ecJwksJson(String kid, ECPublicKey key) throws Exception {
        return JSON.writeValueAsString(Map.of("keys", List.of(Map.of("kty", "EC", "crv", "P-256", "kid", kid,
                "x", b64(unsigned(key.getW().getAffineX(), 32)), "y", b64(unsigned(key.getW().getAffineY(), 32))))));
    }

    private String claims(String iss, String aud, long exp, String extra) {
        return "{\"iss\":\"" + iss + "\",\"sub\":\"ada\",\"aud\":" + aud + ",\"exp\":" + exp + ",\"typ\":\"Bearer\""
                + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private String valid() {
        return claims(ISSUER, "\"" + AUDIENCE + "\"", now.get().plusSeconds(300).getEpochSecond(), "");
    }

    private static String sign(String header, String payload, String alg, PrivateKey key) throws Exception {
        String signingInput = b64(header) + "." + b64(payload);
        Signature signature = Signature.getInstance(alg);
        signature.initSign(key);
        signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + b64(signature.sign());
    }

    private String rs256(String payload) throws Exception {
        return sign("{\"alg\":\"RS256\",\"kid\":\"rsa-1\",\"typ\":\"JWT\"}", payload, "SHA256withRSA", rsa.getPrivate());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void aTokenWithEverythingRightIsThePersonKeyedBySubject() throws Exception {
        Optional<PersonKey> person = verifier().verify(bearer(rs256(valid())));

        assertThat(person).contains(new PersonKey("ada"));
    }

    @Test
    void displayClaimsNeverDecideWho() throws Exception {
        String payload = claims(ISSUER, "\"" + AUDIENCE + "\"", now.get().plusSeconds(300).getEpochSecond(),
                "\"email\":\"mallory@example.com\",\"name\":\"Mallory\",\"locale\":\"ko\"");

        assertThat(verifier().verify(bearer(rs256(payload)))).contains(new PersonKey("ada"));
    }

    @Test
    void anAudienceArrayMayCarryOtherAudiencesButMustHoldThisOne() throws Exception {
        long exp = now.get().plusSeconds(300).getEpochSecond();

        assertThat(verifier().verify(bearer(rs256(claims(ISSUER, "[\"other\",\"" + AUDIENCE + "\"]", exp, "")))))
                .isPresent();
        assertThat(verifier().verify(bearer(rs256(claims(ISSUER, "[\"other\"]", exp, ""))))).isEmpty();
    }

    @Test
    void aTokenForAnotherIssuerOrAudienceOrAnExpiredOneIsRefused() throws Exception {
        long exp = now.get().plusSeconds(300).getEpochSecond();

        assertThat(verifier().verify(bearer(rs256(claims("https://evil.example", "\"" + AUDIENCE + "\"", exp, "")))))
                .isEmpty();
        assertThat(verifier().verify(bearer(rs256(claims(ISSUER, "\"someone-else\"", exp, ""))))).isEmpty();
        assertThat(verifier().verify(bearer(rs256(claims(ISSUER, "\"" + AUDIENCE + "\"",
                now.get().minusSeconds(3600).getEpochSecond(), ""))))).isEmpty();
    }

    @Test
    void aTokenSignedByAnotherKeyOrWithATamperedPayloadIsRefused() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        String forged = sign("{\"alg\":\"RS256\",\"kid\":\"rsa-1\",\"typ\":\"JWT\"}", valid(), "SHA256withRSA",
                gen.generateKeyPair().getPrivate());
        String[] parts = rs256(valid()).split("\\.");
        String tampered = parts[0] + "." + b64(valid().replace("ada", "root")) + "." + parts[2];

        assertThat(verifier().verify(bearer(forged))).isEmpty();
        assertThat(verifier().verify(bearer(tampered))).isEmpty();
    }

    @Test
    void theHeaderAlgCannotPickAnAlgorithm() throws Exception {
        // alg=none 과 HS256 혼동, 그리고 설정이 허용하지 않은 알고리즘.
        String none = b64("{\"alg\":\"none\",\"kid\":\"rsa-1\"}") + "." + b64(valid()) + ".";
        String hs256 = b64("{\"alg\":\"HS256\",\"kid\":\"rsa-1\"}") + "." + b64(valid()) + "." + b64("x");
        String es256OnRsaKid = sign("{\"alg\":\"ES256\",\"kid\":\"rsa-1\"}", valid(), "SHA256withECDSAinP1363Format",
                ec.getPrivate());

        assertThat(verifier().verify(bearer(none))).isEmpty();
        assertThat(verifier().verify(bearer(hs256))).isEmpty();
        assertThat(verifier(EnumSet.of(JwtAlgorithm.RS256, JwtAlgorithm.ES256)).verify(bearer(es256OnRsaKid))).isEmpty();
    }

    @Test
    void anAllowedEllipticCurveKeyVerifiesAndIsRefusedWhenTheDeploymentDoesNotAllowIt() throws Exception {
        jwks.set(ecJwksJson("ec-1", (ECPublicKey) ec.getPublic()));
        String token = sign("{\"alg\":\"ES256\",\"kid\":\"ec-1\",\"typ\":\"JWT\"}", valid(),
                "SHA256withECDSAinP1363Format", ec.getPrivate());

        assertThat(verifier(EnumSet.of(JwtAlgorithm.ES256)).verify(bearer(token))).isPresent();
        assertThat(verifier(EnumSet.of(JwtAlgorithm.RS256)).verify(bearer(token))).isEmpty();
    }

    @Test
    void anIdOrRefreshTokenIsRefusedOnlyAnAccessTokenIsTaken() throws Exception {
        long exp = now.get().plusSeconds(300).getEpochSecond();
        String idToken = "{\"iss\":\"" + ISSUER + "\",\"sub\":\"ada\",\"aud\":\"" + AUDIENCE + "\",\"exp\":" + exp
                + ",\"typ\":\"ID\"}";
        String untyped = "{\"iss\":\"" + ISSUER + "\",\"sub\":\"ada\",\"aud\":\"" + AUDIENCE + "\",\"exp\":" + exp + "}";
        String atJwt = sign("{\"alg\":\"RS256\",\"kid\":\"rsa-1\",\"typ\":\"at+jwt\"}", untyped, "SHA256withRSA",
                rsa.getPrivate());

        assertThat(verifier().verify(bearer(rs256(idToken)))).isEmpty();
        assertThat(verifier().verify(bearer(rs256(untyped)))).isEmpty();
        assertThat(verifier().verify(bearer(atJwt))).isPresent();
    }

    @Test
    void headersThatAreNotABearerJwtAreNobody() {
        JwtIdentityVerifier verifier = verifier();

        assertThat(verifier.verify(null)).isEmpty();
        assertThat(verifier.verify("")).isEmpty();
        assertThat(verifier.verify("Basic abc")).isEmpty();
        assertThat(verifier.verify("Bearer not-a-jwt")).isEmpty();
        assertThat(verifier.verify("Bearer a.b.c")).isEmpty();
    }

    @Test
    void whenTheIssuerKeysCannotBeReadNobodyIsLetIn() throws Exception {
        jwks.set(null);

        assertThat(verifier().verify(bearer(rs256(valid())))).isEmpty();
    }

    @Test
    void keysAreReadOnceWhileTheCacheLivesAndNotReadAgainForAFlood() throws Exception {
        JwtIdentityVerifier verifier = verifier();
        String token = bearer(rs256(valid()));

        verifier.verify(token);
        verifier.verify(token);
        String unknownKid = bearer(sign("{\"alg\":\"RS256\",\"kid\":\"nope\"}", valid(), "SHA256withRSA", rsa.getPrivate()));
        for (int i = 0; i < 20; i++) {
            verifier.verify(unknownKid);
        }

        assertThat(jwksReads.get()).isLessThanOrEqualTo(2);
    }

    @Test
    void anExpiredKeyCacheWithAnUnreadableIssuerRefusesEvenAKnownKid() throws Exception {
        JwtIdentityVerifier verifier = verifier();
        String token = bearer(rs256(valid()));
        assertThat(verifier.verify(token)).isPresent();

        jwks.set(null);
        now.set(now.get().plus(Duration.ofMinutes(11)));
        String later = bearer(rs256(claims(ISSUER, "\"" + AUDIENCE + "\"", now.get().plusSeconds(300).getEpochSecond(), "")));

        assertThat(verifier.verify(later)).isEmpty();
    }
}
