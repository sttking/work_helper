package com.daquv.quvi.service.auth.secondfactor;

import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.atrest.DeploymentSecrets.Name;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 복구 코드를 해시하는 배포 키. 한 번 무작위로 뽑아 배포 비밀 table 에 at-rest 키로 봉해 둔다.
 *
 * <p>at-rest 키에서 파생하지 않는다 — 복구 코드는 한 방향이라 해시 키가 바뀌면 저장된 코드를 다시 맞출 길이 없다. 봉한 값은
 * 다른 비밀과 같아서, at-rest 키를 처음 넣어도 봉하지 않은 값으로 열리고 회전은 다시 암호화하면 따라온다. 이 키가 생기기 전에
 * 낸 코드의 키({@link #legacyKeys()})도 같은 칸에 같은 방식으로 봉해 둔다.
 */
@Slf4j
@Component
public class RecoveryCodeKey {

    // 이 키가 생기기 전의 복구 코드는 배포 서명 키에서 파생한 키로 해시했다. 서명 키는 at-rest 키를 처음 넣거나 바꾸면 따라 바뀌므로
    // 그 파생 키를 그대로 쓰면 옛 코드가 맞지 않게 된다 — 한 번 떠서 봉해 두고, 그 뒤로는 서명 키가 아니라 봉한 값으로 맞춘다.
    private static final String LEGACY_PURPOSE = "quvi-second-factor-recovery-v1";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretCipher secretCipher;
    private final DeploymentSecrets secrets;
    private final McpOAuthSigningKey signingKey;
    private final TransactionTemplate ownTransaction;
    private volatile byte[] key;
    private volatile List<byte[]> legacyKeys;

    public RecoveryCodeKey(SecretCipher secretCipher, DeploymentSecrets secrets, McpOAuthSigningKey signingKey,
                           PlatformTransactionManager transactionManager) {
        this.secretCipher = secretCipher;
        this.secrets = secrets;
        this.signingKey = signingKey;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 같은 배포의 instance 는 모두 같은 값을 얻는다. 봉한 값을 지금 at-rest 키로 열지 못하면 {@link IllegalStateException}. */
    byte[] key() {
        byte[] k = key;
        if (k == null) {
            synchronized (this) {
                if (key == null) {
                    key = load();
                }
                k = key;
            }
        }
        return k;
    }

    private byte[] load() {
        return Base64.getDecoder().decode(loadSealed(Name.RECOVERY_CODE_KEY, () -> {
            byte[] random = new byte[32];
            RANDOM.nextBytes(random);
            return Base64.getEncoder().encodeToString(random);
        }));
    }

    /** 이 키가 생기기 전에 낸 복구 코드를 맞춰 볼 키들. 봉한 값을 지금 at-rest 키로 열지 못하면 {@link IllegalStateException}. */
    List<byte[]> legacyKeys() {
        List<byte[]> k = legacyKeys;
        if (k == null) {
            synchronized (this) {
                if (legacyKeys == null) {
                    legacyKeys = Arrays.stream(loadSealed(Name.RECOVERY_CODE_LEGACY_KEYS, this::legacyKeysNow).split(","))
                            .map(Base64.getDecoder()::decode).toList();
                    forgetStoredSigningKey();
                }
                k = legacyKeys;
            }
        }
        return k;
    }

    // 기동 때 떠 둔다 — 첫 복구 코드 확인까지 미루면 그 사이 at-rest 키를 넣거나 바꾼 배포는 이미 다른 서명 키를 뜬다.
    // 이 키도 같이 연다 — 복구 코드를 쓰는 사람이 없는 배포는 평문으로 둔 이 키를 봉할 기회가 없다.
    @EventListener(ApplicationReadyEvent.class)
    public void keepLegacyKeys() {
        try {
            legacyKeys();
        } catch (RuntimeException e) {
            log.warn("복구 코드의 옛 키를 열거나 떠 두지 못했다 — 첫 복구 코드 확인에서 다시 한다: {}", e.getMessage());
        }
        try {
            key();
        } catch (RuntimeException e) {
            log.warn("복구 코드 키를 열지 못했다 — 첫 복구 코드 확인에서 다시 한다: {}", e.getMessage());
        }
    }

    // 지금 서명 키에서 뜬 것과, at-rest 키를 넣기 전 DB 에 둔 서명 키에서 뜬 것 — 옛 코드는 둘 중 하나로 해시됐다.
    private String legacyKeysNow() {
        Set<String> keys = new LinkedHashSet<>();
        keys.add(Base64.getEncoder().encodeToString(signingKey.derive(LEGACY_PURPOSE)));
        signingKey.deriveFromStored(LEGACY_PURPOSE).ifPresent(k -> keys.add(Base64.getEncoder().encodeToString(k)));
        return String.join(",", keys);
    }

    // DB 에 평문으로 남은 서명 키는 옛 키를 뜨는 데만 쓰인다 — 옛 키가 봉해졌으면 at-rest 키가 들어온 배포에 남길 까닭이 없다.
    // 봉한 값이 DB 에 있는지 다시 읽어 본 뒤에만 지운다. 봉하지 못한 채 지우면 다음 기동부터 옛 코드가 맞지 않는다.
    private void forgetStoredSigningKey() {
        if (!secretCipher.isEnabled()
                || !SecretCipher.isMarked(secrets.find(Name.RECOVERY_CODE_LEGACY_KEYS).orElse(null))) {
            return;
        }
        try {
            ownTransaction.executeWithoutResult(status -> signingKey.forgetStored());
        } catch (RuntimeException e) {
            log.warn("at-rest 키를 넣기 전 DB 에 둔 MCP OAuth 서명 키를 지우지 못했다 — 평문으로 남아 있다: {}", e.getMessage());
        }
    }

    private String loadSealed(Name name, Supplier<String> initial) {
        String stored = secrets.find(name).orElse(null);
        if (stored == null || stored.isBlank()) {
            // 덮어쓰지 않는다 — 동시에 처음 뽑은 instance 들이 먼저 들어간 값으로 모인다.
            stored = secrets.insertIfAbsent(name, secretCipher.encrypt(initial.get()));
        }
        String opened = secretCipher.open(stored);
        if (secretCipher.isEnabled() && !secretCipher.isCurrent(stored)) {
            sealUnderCurrentKey(name, opened);
        }
        return opened.trim();
    }

    // at-rest 키가 없던 때 둔 평문, 또는 지금 키가 아닌 키로 봉한 값 — 지금 키로 봉한다. 이 값은 운영자가 다시 저장하는 길이 없어
    // 기동 때 옮기지 않으면 옛 키가 떠날 수 없다. 로그인 트랜잭션에 묶으면 틀린 코드의 rollback 이 봉한 것까지
    // 되돌리므로 따로 커밋한다. 같은 키를 봉할 뿐이라 실패해도 이 instance 의 키는 맞고, 다음 기동이 다시 봉한다.
    private void sealUnderCurrentKey(Name name, String opened) {
        try {
            ownTransaction.executeWithoutResult(status -> secrets.replace(name, secretCipher.encrypt(opened)));
        } catch (RuntimeException e) {
            log.warn("복구 코드 키를 지금 at-rest 키로 봉하지 못했다 — 봉하기 전 값으로 남아 있다: {}", e.getMessage());
        }
    }
}
