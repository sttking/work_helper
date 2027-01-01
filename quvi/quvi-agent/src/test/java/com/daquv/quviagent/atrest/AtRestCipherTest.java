package com.daquv.quviagent.atrest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;

import org.junit.jupiter.api.Test;

/**
 * invariant — quring 은 at-rest 키 없이 서지 않고, 저장 비밀은 늘 봉인된다. 키를 갈면 옛 키의 값은 열리되 다시 봉인하면 새 키로
 * 옮겨 가고, 오류는 키 값을 말하지 않는다.
 */
class AtRestCipherTest {

    private static final String KEY = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
    private static final String NEXT = Base64.getEncoder().encodeToString("fedcba9876543210fedcba9876543210".getBytes());

    @Test
    void withoutTheKeyTheQuringDoesNotStartAndSaysWhichSettingIsMissing() {
        assertThatThrownBy(() -> new AtRestCipher("", "")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("QUVI_AT_REST_KEY");
        assertThatThrownBy(() -> new AtRestCipher(Base64.getEncoder().encodeToString(new byte[16]), ""))
                .hasMessageContaining("32 bytes");
    }

    @Test
    void aSealedValueOpensAndCarriesNoPlaintext() {
        AtRestCipher cipher = new AtRestCipher(KEY, "");
        String sealed = cipher.seal("totp-secret-value");

        assertThat(sealed).startsWith(AtRestCipher.MARKER).doesNotContain("totp-secret-value");
        assertThat(cipher.open(sealed)).isEqualTo("totp-secret-value");
        assertThatThrownBy(() -> cipher.open("totp-secret-value")).as("a value that was never sealed")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void afterARotationOldValuesOpenAndResealMovesThemToTheNewKey() {
        String old = new AtRestCipher(KEY, "").seal("grant");
        AtRestCipher rotated = new AtRestCipher(NEXT, KEY);

        assertThat(rotated.isCurrent(old)).isFalse();
        String moved = rotated.reseal(old);
        assertThat(rotated.isCurrent(moved)).isTrue();
        assertThat(new AtRestCipher(NEXT, "").open(moved)).isEqualTo("grant");
        assertThatThrownBy(() -> new AtRestCipher(NEXT, "").open(old))
                .hasMessageContaining("QUVI_AT_REST_PREVIOUS_KEYS").hasMessageNotContaining(KEY);
    }
}
