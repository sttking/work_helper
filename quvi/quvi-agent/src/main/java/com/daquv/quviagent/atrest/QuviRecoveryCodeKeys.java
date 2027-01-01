package com.daquv.quviagent.atrest;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

/**
 * 복구 코드를 해시하는 quvi-data 의 키 — 복구 코드가 quvi-data 의 표에 있어 web_quvi 와 quring 이 같은 키로 해시해야 서로의 코드가
 * 맞는다. 지금 키로 새 코드를 해시하고, 맞춰 볼 때는 이 키가 생기기 전에 quvi-data 가 쓴 옛 키들도 본다.
 *
 * <p>계약: 읽기만 한다 — 키를 뽑고 봉인을 옮기는 것은 quvi-data 다(기동 때 한다). 그 칸이 아직 없거나 열지 못하면
 * {@link IllegalStateException}. 돌려주는 바이트는 비밀이다 — 로그·응답에 옮기지 않는다.
 */
@Slf4j
@Component
public class QuviRecoveryCodeKeys {

    // quvi-data 가 그 칸에 쓰는 이름 — 그쪽 표에 저장된 키라 바꾸지 않는다.
    static final String KEY = "recoveryCodeKey";
    static final String LEGACY_KEYS = "recoveryCodeLegacyKeys";

    private final QuviDeploymentSecretRepository repository;
    private final AtRestCipher cipher;
    private final TransactionTemplate ownTransaction;
    private volatile byte[] key;
    private volatile List<byte[]> legacyKeys;

    QuviRecoveryCodeKeys(QuviDeploymentSecretRepository repository, AtRestCipher cipher,
                         PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.cipher = cipher;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.ownTransaction.setReadOnly(true);
    }

    public byte[] key() {
        byte[] k = key;
        if (k == null) {
            synchronized (this) {
                if (key == null) {
                    key = decode(cipher.openWrittenByQuviData(stored(KEY).orElseThrow(() -> new IllegalStateException(
                            "quvi-data has not drawn its recovery code key yet: start quvi-data on this DB first"))));
                }
                k = key;
            }
        }
        return k.clone();
    }

    /** 이 키가 생기기 전에 quvi-data 가 낸 복구 코드를 맞춰 볼 키들 — 칸이 아직 없으면 비어 있다. */
    public List<byte[]> legacyKeys() {
        List<byte[]> k = legacyKeys;
        if (k == null) {
            Optional<String> stored = stored(LEGACY_KEYS);
            if (stored.isEmpty()) {
                // 붙잡지 않는다 — quvi-data 가 기동 때 이 칸을 채우면 다음 확인부터 본다.
                return List.of();
            }
            k = Arrays.stream(cipher.openWrittenByQuviData(stored.get()).split(",")).filter(part -> !part.isBlank())
                    .map(QuviRecoveryCodeKeys::decode).toList();
            legacyKeys = k;
        }
        return k.stream().map(byte[]::clone).toList();
    }

    // at-rest 키 없이 도는 quvi-data 는 quring 이 봉인해 둔 2차 인증 비밀을 열지 못한다 — 기동 때 알린다.
    @EventListener(ApplicationReadyEvent.class)
    public void warnWhenQuviDataSealsOtherwise() {
        try {
            Optional<String> stored = stored(KEY);
            if (stored.isEmpty()) {
                log.warn("quvi-data's recovery code key is not there yet: recovery codes cannot be issued or checked"
                        + " until quvi-data has started on this DB");
                return;
            }
            if (!AtRestCipher.isSealed(stored.get())) {
                log.warn("quvi-data keeps its recovery code key unsealed: it runs without QUVI_AT_REST_KEY, so second"
                        + " factors enrolled through quring do not open in web_quvi. Give quvi-data the same"
                        + " QUVI_AT_REST_KEY.");
            }
            key();
        } catch (RuntimeException e) {
            log.warn("quvi-data's recovery code key does not open: give quvi-data and quring-agent the same"
                    + " QUVI_AT_REST_KEY ({})", e.getMessage());
        }
    }

    private Optional<String> stored(String name) {
        return ownTransaction.execute(s -> repository.findById(name).map(QuviDeploymentSecret::getSecretValue)
                .filter(v -> !v.isBlank()));
    }

    private static byte[] decode(String b64) {
        return Base64.getDecoder().decode(b64.strip());
    }
}
