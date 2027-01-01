package com.daquv.quviagent.atrest;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

/**
 * 배포에 하나씩인 무작위 키 — 처음 쓰일 때 뽑아 봉인해 두고 모든 인스턴스가 같은 값을 쓴다. 여러 인스턴스가 동시에 처음 뽑으면
 * 기본 키가 하나만 남기고 진 쪽은 이긴 값을 다시 읽는다.
 *
 * <p>계약: 돌려주는 바이트는 비밀이다 — 로그·응답에 옮기지 않는다. 용도마다 {@link #derive} 로 갈라 쓴다: 한 키가 두 용도에 쓰이면
 * 한쪽의 서명이 다른 쪽에서 받아들여진다.
 */
@Slf4j
@Component
public class DeploymentSecrets {

    /** 쿠키·2차 인증 단계·OAuth 의 code·client id 를 서명하는 키의 뿌리. 바뀌면 그것들이 모두 무효가 된다. */
    public static final String MAC_ROOT = "macRoot";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final DeploymentSecretRepository repository;
    private final AtRestCipher cipher;
    private final TransactionTemplate newTransaction;
    private final Map<String, byte[]> cache = new ConcurrentHashMap<>();

    DeploymentSecrets(DeploymentSecretRepository repository, AtRestCipher cipher,
                      PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.cipher = cipher;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public byte[] get(String name) {
        return cache.computeIfAbsent(name, this::load).clone();
    }

    /** {@code root} 의 용도 하나 — HMAC-SHA256(뿌리, 용도 이름). */
    public byte[] derive(String root, String purpose) {
        return hmac(get(root), purpose.getBytes(StandardCharsets.UTF_8));
    }

    /** 관리자가 두고 바꾸고 걷는 비밀 한 줄 — 연 값과 둔 시각. */
    public record Kept(String value, LocalDateTime createdAt) {
    }

    /**
     * 관리자가 둔 비밀 — 없으면 비어 있다. {@link #get} 과 달리 쥐어 두지 않는다: 다른 인스턴스가 바꾸거나 걷은 것을 다음 읽기가 본다.
     * {@link #get} 의 이름에 쓰지 않는다.
     */
    public Optional<Kept> kept(String name) {
        return newTransaction.execute(s -> repository.findById(name)
                .map(r -> new Kept(cipher.open(r.getSecretValue()), r.getCreatedAt())));
    }

    /** 봉인해 두거나 갈아 끼운다 — 부르는 쪽의 트랜잭션 밖에서 바로 남는다. */
    public Kept keep(String name, String value) {
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        newTransaction.executeWithoutResult(s -> {
            repository.deleteById(name);
            repository.flush();
            repository.save(DeploymentSecret.builder().secretName(name).secretValue(cipher.seal(value)).createdAt(at)
                    .build());
        });
        return new Kept(value, at);
    }

    /** @return 있던 것을 걷었는가 */
    public boolean drop(String name) {
        Boolean dropped = newTransaction.execute(s -> {
            boolean present = repository.findById(name).isPresent();
            repository.deleteById(name);
            return present;
        });
        return Boolean.TRUE.equals(dropped);
    }

    /** 지금 at-rest 키가 아닌 것으로 봉인된 값을 옮긴다 — 키 교체 뒤 기동 때 부른다. */
    public int resealAll() {
        Integer moved = newTransaction.execute(status -> {
            int n = 0;
            for (DeploymentSecret s : repository.findAll()) {
                if (!cipher.isCurrent(s.getSecretValue())) {
                    s.reseal(cipher.reseal(s.getSecretValue()));
                    repository.save(s);
                    n++;
                }
            }
            return n;
        });
        return moved == null ? 0 : moved;
    }

    private byte[] load(String name) {
        String stored = newTransaction.execute(s -> repository.findById(name).map(DeploymentSecret::getSecretValue)
                .orElse(null));
        if (stored == null) {
            byte[] fresh = new byte[32];
            RANDOM.nextBytes(fresh);
            try {
                newTransaction.executeWithoutResult(s -> repository.saveAndFlush(DeploymentSecret.builder()
                        .secretName(name)
                        .secretValue(cipher.seal(Base64.getEncoder().encodeToString(fresh)))
                        .createdAt(LocalDateTime.now(ZoneOffset.UTC))
                        .build()));
                log.info("deployment secret '{}' drawn", name);
                return fresh;
            } catch (DataIntegrityViolationException e) {
                // 다른 인스턴스가 먼저 넣었다 — 그 값을 쓴다.
                stored = newTransaction.execute(s -> repository.findById(name).map(DeploymentSecret::getSecretValue)
                        .orElseThrow(() -> new IllegalStateException("deployment secret '" + name + "' vanished")));
            }
        }
        return Base64.getDecoder().decode(cipher.open(stored));
    }

    public static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
