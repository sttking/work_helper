package com.daquv.quviagent.atrest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * invariant — quring hashes recovery codes with the key quvi-data drew, as quvi-data stored it: sealed under the
 * shared at-rest key, or in the clear by a quvi-data without one. It never draws one itself, and the old keys quvi-data
 * keeps are read once quvi-data has stored them.
 *
 * Rule: PID-A1
 */
class QuviRecoveryCodeKeysTest {

    private static final byte[] AT_REST = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final byte[] KEY = "recovery-code-key-for-tests-0001".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OLD = "legacy-recovery-key-for-tests-01".getBytes(StandardCharsets.UTF_8);

    private final QuviDeploymentSecretRepository repository = mock(QuviDeploymentSecretRepository.class);
    private final AtRestCipher cipher = AtRestCipher.withKey(AT_REST);
    private final QuviRecoveryCodeKeys keys = new QuviRecoveryCodeKeys(repository, cipher,
            mock(PlatformTransactionManager.class));

    @Test
    void aKeyQuviDataSealedOrLeftInTheClearOpensToTheSameBytes() {
        stored(QuviRecoveryCodeKeys.KEY, cipher.seal(b64(KEY)));
        assertThat(keys.key()).isEqualTo(KEY);

        QuviRecoveryCodeKeys keyless = new QuviRecoveryCodeKeys(repository, cipher,
                mock(PlatformTransactionManager.class));
        stored(QuviRecoveryCodeKeys.KEY, b64(KEY));
        assertThat(keyless.key()).isEqualTo(KEY);
    }

    @Test
    void beforeQuviDataDrewItThereIsNoKeyAndNoneIsMade() {
        when(repository.findById(QuviRecoveryCodeKeys.KEY)).thenReturn(Optional.empty());

        assertThatThrownBy(keys::key).isInstanceOf(IllegalStateException.class).hasMessageContaining("quvi-data");
    }

    @Test
    void oldKeysAreReadOnceQuviDataHasStoredThem() {
        when(repository.findById(QuviRecoveryCodeKeys.LEGACY_KEYS)).thenReturn(Optional.empty());
        assertThat(keys.legacyKeys()).isEmpty();

        stored(QuviRecoveryCodeKeys.LEGACY_KEYS, cipher.seal(b64(OLD) + "," + b64(KEY)));
        assertThat(keys.legacyKeys()).containsExactly(OLD, KEY);
    }

    private void stored(String name, String value) {
        QuviDeploymentSecret row = new QuviDeploymentSecret();
        ReflectionTestUtils.setField(row, "secretName", name);
        ReflectionTestUtils.setField(row, "secretValue", value);
        when(repository.findById(name)).thenReturn(Optional.of(row));
    }

    private static String b64(byte[] raw) {
        return Base64.getEncoder().encodeToString(raw);
    }
}
