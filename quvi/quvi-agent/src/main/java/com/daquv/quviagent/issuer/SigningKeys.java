package com.daquv.quviagent.issuer;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 발급자의 서명 키 — RS256(RSA 2048). 개인 키는 at-rest 키로 봉인해 DB 에 두고 모든 인스턴스가 같은 키를 쓴다.
 *
 * <p>교체: 서명하는 키는 가장 최근의 ACTIVE 하나다. 그 키가 {@code maxAge} 보다 오래되면({@link #maintain}) 새 키를 넣고 옛 키를
 * RETIRED 로 돌린다 — RETIRED 키는 서명하지 않고 그 키로 찍은 토큰이 다 만료될 만큼({@code retiredKept}) JWKS 에 남았다가 지워진다.
 * System Admin 이 당장 갈 수도 있다({@link #rotate}). at-rest 키가 바뀌면 다음 {@link #maintain} 이 개인 키를 지금 키로 다시
 * 봉인한다.
 *
 * <p>트랩: 개인 키·봉인 글자는 로그·응답에 싣지 않는다 — JWKS 는 공개 JWK 칸만 낸다.
 */
@Slf4j
public class SigningKeys {

    static final String ALGORITHM = "RS256";

    private record Signer(String kid, PrivateKey key) {
    }

    private final QuringSigningKeyRepository repository;
    private final AtRestCipher cipher;
    private final SigningKeyPairs pairs;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration maxAge;
    private final Duration retiredKept;
    private volatile Signer signer;
    private volatile String jwks;

    SigningKeys(QuringSigningKeyRepository repository, AtRestCipher cipher, SigningKeyPairs pairs,
                PlatformTransactionManager txm, Clock clock, Duration maxAge, Duration retiredKept) {
        this.repository = repository;
        this.cipher = cipher;
        this.pairs = pairs;
        this.tx = new TransactionTemplate(txm);
        this.clock = clock;
        this.maxAge = maxAge;
        this.retiredKept = retiredKept;
    }

    /** 서명할 키가 없거나 오래됐으면 새로 넣고, 옛 키를 정리하고, 봉인을 지금 at-rest 키로 옮긴 뒤 캐시를 다시 읽는다. */
    public void maintain() {
        tx.executeWithoutResult(s -> {
            LocalDateTime now = now();
            List<QuringSigningKey> keys = repository.findAllByOrderByCreatedAtDesc();
            QuringSigningKey newest = keys.stream().filter(k -> QuringSigningKey.ACTIVE.equals(k.getStatus()))
                    .findFirst().orElse(null);
            if (newest == null || newest.getCreatedAt().plus(maxAge).isBefore(now)) {
                insertNew(keys, now);
            }
            for (QuringSigningKey k : repository.findAllByOrderByCreatedAtDesc()) {
                if (!cipher.isCurrent(k.getPrivateKeyEnc())) {
                    k.reseal(cipher.reseal(k.getPrivateKeyEnc()));
                    repository.save(k);
                }
            }
            repository.deleteRetiredBefore(now.minus(retiredKept));
        });
        reload();
    }

    /** 지금 키를 물리고 새 키로 서명하기 시작한다. */
    public String rotate() {
        tx.executeWithoutResult(s -> insertNew(repository.findAllByOrderByCreatedAtDesc(), now()));
        reload();
        return signer.kid();
    }

    /** 공개 키 집합(JWKS) 의 JSON — ACTIVE 와 아직 남은 RETIRED 키. */
    public String jwks() {
        if (jwks == null) {
            reload();
        }
        return jwks;
    }

    /** DB 에서 다시 읽은 JWKS — 다른 인스턴스가 넣은 키를 받아들이려는 검증기가 모르는 kid 를 만났을 때 부른다. */
    public String freshJwks() {
        reload();
        return jwks;
    }

    /** {@code header.payload.signature} — 헤더의 {@code kid} 는 서명한 키다. */
    public String sign(ObjectNode claims, String typ) {
        Signer current = signer;
        if (current == null) {
            reload();
            current = signer;
        }
        ObjectNode header = JsonMappers.DEFAULT.createObjectNode().put("alg", ALGORITHM).put("typ", typ)
                .put("kid", current.kid());
        String input = b64(header.toString().getBytes(StandardCharsets.UTF_8)) + "."
                + b64(claims.toString().getBytes(StandardCharsets.UTF_8));
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(current.key());
            signature.update(input.getBytes(StandardCharsets.US_ASCII));
            return input + "." + b64(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("token signing failed: " + e.getClass().getSimpleName());
        }
    }

    private void insertNew(List<QuringSigningKey> existing, LocalDateTime now) {
        KeyPair pair = pairs.create();
        RSAPublicKey pub = (RSAPublicKey) pair.getPublic();
        String n = b64(unsigned(pub.getModulus()));
        String e = b64(unsigned(pub.getPublicExponent()));
        String kid = thumbprint(n, e);
        ObjectNode jwk = JsonMappers.DEFAULT.createObjectNode().put("kty", "RSA").put("use", "sig")
                .put("alg", ALGORITHM).put("kid", kid).put("n", n).put("e", e);
        for (QuringSigningKey k : existing) {
            if (QuringSigningKey.ACTIVE.equals(k.getStatus())) {
                k.retire(now);
                repository.save(k);
            }
        }
        repository.save(QuringSigningKey.builder()
                .keyId(kid)
                .algorithm(ALGORITHM)
                .privateKeyEnc(cipher.seal(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded())))
                .publicJwk(jwk.toString())
                .createdAt(now)
                .build());
        log.info("issuer signing key {} is now the one that signs", kid);
    }

    private void reload() {
        List<QuringSigningKey> keys = tx.execute(s -> repository.findAllByOrderByCreatedAtDesc());
        ArrayNode published = JsonMappers.DEFAULT.createArrayNode();
        List<QuringSigningKey> active = new ArrayList<>();
        for (QuringSigningKey k : keys == null ? List.<QuringSigningKey>of() : keys) {
            if (!QuringSigningKey.ACTIVE.equals(k.getStatus()) && !QuringSigningKey.RETIRED.equals(k.getStatus())) {
                log.warn("issuer signing key {} has a status this version does not know; not published", k.getKeyId());
                continue;
            }
            try {
                published.add(JsonMappers.DEFAULT.readTree(k.getPublicJwk()));
            } catch (Exception e) {
                log.warn("issuer signing key {} has an unreadable public key; not published", k.getKeyId());
                continue;
            }
            if (QuringSigningKey.ACTIVE.equals(k.getStatus())) {
                active.add(k);
            }
        }
        ObjectNode set = JsonMappers.DEFAULT.createObjectNode();
        set.set("keys", published);
        jwks = set.toString();
        if (!active.isEmpty()) {
            QuringSigningKey newest = active.get(0);
            try {
                byte[] der = Base64.getDecoder().decode(cipher.open(newest.getPrivateKeyEnc()));
                signer = new Signer(newest.getKeyId(),
                        KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der)));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("issuer signing key " + newest.getKeyId() + " does not load");
            }
        }
    }

    // RFC 7638 — 키가 스스로 정하는 id 라 인스턴스들이 같은 키에 같은 kid 를 준다.
    private static String thumbprint(String n, String e) {
        String canonical = "{\"e\":\"" + e + "\",\"kty\":\"RSA\",\"n\":\"" + n + "\"}";
        try {
            return b64(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] trimmed = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return bytes;
    }

    static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
