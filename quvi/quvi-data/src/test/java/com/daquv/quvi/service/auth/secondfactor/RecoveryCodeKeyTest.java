package com.daquv.quvi.service.auth.secondfactor;

import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.atrest.DeploymentSecrets.Name;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 복구 코드를 해시하는 키는 at-rest 키가 처음 들어오거나 다시 암호화하며 회전해도 같은 값이라, 사람이 받아 둔
 * 복구 코드가 계속 맞는다. 키가 들어오면 평문으로 두었던 그 키는 봉해지고, 다시 암호화하지 않은 회전은 조용히 다른 키를 쓰지
 * 않고 시끄럽게 실패한다. 이 키가 생기기 전에 배포 서명 키에서 파생한 키로 해시한 코드도, 서명 키가 at-rest 키를 따라 바뀐 뒤에
 * 여전히 맞는다. 그 옛 키를 봉해 두고 나면 at-rest 키가 들어온 배포의 DB 에 평문 서명 키가 남지 않고, 키가 없는 배포에서는 그 키가
 * 지금 서명 키라 그대로 남는다.
 *
 * Rule: SEC-I6
 */
class RecoveryCodeKeyTest {

    private static final String LEGACY_PURPOSE = "quvi-second-factor-recovery-v1";
    private final Map<Name, String> rows = new HashMap<>();
    private final DeploymentSecrets store = inMemoryStore();
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    @Test
    void theKeyKeptWhileEncryptionWasOffIsTheSameKeyOnceTheAtRestKeyIsInjectedAndIsThenSealed() {
        byte[] before = recoveryCodeKey(cipher(""), "").key();
        assertThat(SecretCipher.isMarked(stored())).isFalse();

        SecretCipher on = cipher(atRestKey((byte) 1));
        byte[] after = recoveryCodeKey(on, atRestKey((byte) 1)).key();

        assertThat(after).isEqualTo(before);
        assertThat(SecretCipher.isMarked(stored())).as("키가 들어오면 평문으로 둘 수 없다").isTrue();
        assertThat(recoveryCodeKey(on, atRestKey((byte) 1)).key()).isEqualTo(before);
    }

    @Test
    void rotatingTheAtRestKeyWithReEncryptionKeepsTheKeyAndWithoutItFailsLoud() {
        SecretCipher oldKey = cipher(atRestKey((byte) 1));
        SecretCipher newKey = cipher(atRestKey((byte) 2));
        byte[] before = recoveryCodeKey(oldKey, atRestKey((byte) 1)).key();

        assertThatThrownBy(() -> recoveryCodeKey(newKey, atRestKey((byte) 2)).key())
                .isInstanceOf(IllegalStateException.class);

        rows.put(Name.RECOVERY_CODE_KEY, newKey.encrypt(oldKey.decrypt(stored())));
        assertThat(recoveryCodeKey(newKey, atRestKey((byte) 2)).key()).isEqualTo(before);
    }

    @Test
    void theOldCodesKeyTakenUnderOneAtRestKeyStillMatchesAfterARotationWithReEncryption() {
        SecretCipher oldKey = cipher(atRestKey((byte) 1));
        SecretCipher newKey = cipher(atRestKey((byte) 2));
        byte[] issuedUnder = new McpOAuthSigningKey(atRestKey((byte) 1), store).derive(LEGACY_PURPOSE);
        recoveryCodeKey(oldKey, atRestKey((byte) 1)).legacyKeys();

        rows.put(Name.RECOVERY_CODE_LEGACY_KEYS, newKey.encrypt(oldKey.decrypt(rows.get(Name.RECOVERY_CODE_LEGACY_KEYS))));

        assertThat(recoveryCodeKey(newKey, atRestKey((byte) 2)).legacyKeys()).contains(issuedUnder);
    }

    @Test
    void theOldCodesKeyTakenWhileEncryptionWasOffStillMatchesOnceTheAtRestKeyIsInjectedAndIsThenSealed() {
        byte[] issuedUnder = new McpOAuthSigningKey("", store).derive(LEGACY_PURPOSE);
        recoveryCodeKey(cipher(""), "").legacyKeys();
        assertThat(SecretCipher.isMarked(rows.get(Name.RECOVERY_CODE_LEGACY_KEYS))).isFalse();
        assertThat(rows).as("키가 없으면 DB 에 둔 서명 키가 지금 서명 키다").containsKey(Name.MCP_OAUTH_SIGNING_KEY);

        assertThat(recoveryCodeKey(cipher(atRestKey((byte) 1)), atRestKey((byte) 1)).legacyKeys()).contains(issuedUnder);
        assertThat(SecretCipher.isMarked(rows.get(Name.RECOVERY_CODE_LEGACY_KEYS))).as("키가 들어오면 평문으로 둘 수 없다").isTrue();
        assertThat(rows).as("키가 들어오면 평문 서명 키를 남길 수 없다").doesNotContainKey(Name.MCP_OAUTH_SIGNING_KEY);
        assertThat(recoveryCodeKey(cipher(atRestKey((byte) 1)), atRestKey((byte) 1)).legacyKeys()).contains(issuedUnder);
    }

    @Test
    void codesIssuedWhileEncryptionWasOffStillMatchWhenTheAtRestKeyArrivesBeforeTheirKeyWasTaken() {
        byte[] issuedUnder = new McpOAuthSigningKey("", store).derive(LEGACY_PURPOSE);

        assertThat(recoveryCodeKey(cipher(atRestKey((byte) 1)), atRestKey((byte) 1)).legacyKeys()).contains(issuedUnder);
        assertThat(rows).as("키가 들어오면 평문 서명 키를 남길 수 없다").doesNotContainKey(Name.MCP_OAUTH_SIGNING_KEY);
        assertThat(recoveryCodeKey(cipher(atRestKey((byte) 1)), atRestKey((byte) 1)).legacyKeys()).contains(issuedUnder);
    }

    @Test
    void theSigningKeyKeptWhileEncryptionWasOffStaysWhenTheOldCodesKeyCouldNotBeSealed() {
        new McpOAuthSigningKey("", store).derive(LEGACY_PURPOSE);
        SecretCipher on = cipher(atRestKey((byte) 1));
        recoveryCodeKey(cipher(""), "").legacyKeys();
        doAnswer(inv -> {
            throw new IllegalStateException("write failed");
        }).when(store).replace(any(Name.class), anyString());

        recoveryCodeKey(on, atRestKey((byte) 1)).legacyKeys();

        assertThat(SecretCipher.isMarked(rows.get(Name.RECOVERY_CODE_LEGACY_KEYS))).isFalse();
        assertThat(rows).as("봉하지 못한 옛 키를 뜰 서명 키는 남는다").containsKey(Name.MCP_OAUTH_SIGNING_KEY);
    }

    @Test
    void theKeyKeptWhileEncryptionWasOffIsSealedAtStartupEvenIfNoRecoveryCodeIsEverUsed() {
        byte[] before = recoveryCodeKey(cipher(""), "").key();
        assertThat(SecretCipher.isMarked(stored())).isFalse();

        recoveryCodeKey(cipher(atRestKey((byte) 1)), atRestKey((byte) 1)).keepLegacyKeys();

        assertThat(SecretCipher.isMarked(stored())).as("기동만으로 평문으로 둔 키가 봉해진다").isTrue();
        assertThat(recoveryCodeKey(cipher(atRestKey((byte) 1)), atRestKey((byte) 1)).key()).isEqualTo(before);
    }

    @Test
    void valuesSealedUnderAPreviousKeyMoveToTheCurrentKeyAtStartupSoThePreviousKeyCanLeave() {
        SecretCipher oldKey = cipher(atRestKey((byte) 1));
        SecretCipher newKey = new SecretCipher(atRestKey((byte) 2), false);
        byte[] before = recoveryCodeKey(oldKey, atRestKey((byte) 1)).key();
        recoveryCodeKey(oldKey, atRestKey((byte) 1)).legacyKeys();
        assertThat(oldKey.isCurrent(stored())).isTrue();
        SecretCipher rotated = SecretCipher.withKeys(raw((byte) 2), raw((byte) 1));

        recoveryCodeKey(rotated, atRestKey((byte) 2)).keepLegacyKeys();

        assertThat(rotated.isCurrent(stored())).as("옛 키로 봉한 복구 코드 키가 지금 키로 옮겨 간다").isTrue();
        assertThat(rotated.isCurrent(rows.get(Name.RECOVERY_CODE_LEGACY_KEYS))).isTrue();
        assertThat(recoveryCodeKey(newKey, atRestKey((byte) 2)).key()).isEqualTo(before);
    }

    private RecoveryCodeKey recoveryCodeKey(SecretCipher cipher, String atRestKeyB64) {
        return new RecoveryCodeKey(cipher, store, new McpOAuthSigningKey(atRestKeyB64, store), transactionManager);
    }

    private String stored() {
        return rows.get(Name.RECOVERY_CODE_KEY);
    }

    private static String atRestKey(byte fill) {
        byte[] raw = new byte[32];
        Arrays.fill(raw, fill);
        return Base64.getEncoder().encodeToString(raw);
    }

    private static byte[] raw(byte fill) {
        byte[] raw = new byte[32];
        Arrays.fill(raw, fill);
        return raw;
    }

    private static SecretCipher cipher(String atRestKeyB64) {
        return new SecretCipher(atRestKeyB64, false);
    }

    private DeploymentSecrets inMemoryStore() {
        DeploymentSecrets mock = mock(DeploymentSecrets.class);
        when(mock.find(any(Name.class))).thenAnswer(inv -> Optional.ofNullable(rows.get(inv.<Name>getArgument(0))));
        when(mock.insertIfAbsent(any(Name.class), anyString()))
                .thenAnswer(inv -> rows.computeIfAbsent(inv.getArgument(0), k -> inv.getArgument(1)));
        doAnswer(inv -> rows.put(inv.getArgument(0), inv.getArgument(1)))
                .when(mock).replace(any(Name.class), anyString());
        when(mock.delete(any(Name.class))).thenAnswer(inv -> rows.remove(inv.<Name>getArgument(0)) != null);
        return mock;
    }
}
