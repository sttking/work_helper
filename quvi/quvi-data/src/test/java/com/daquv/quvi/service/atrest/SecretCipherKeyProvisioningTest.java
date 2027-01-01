package com.daquv.quvi.service.atrest;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 마스터 키가 없으면 at-rest 암호화는 비활성이고 평문 저장으로 정상
 * 기동한다. 공개 소스 fallback 키 암호화는 명시 opt-in 으로만 — 암호화는 기능이지 필수가 아니다.
 *
 * <p>키가 없으면 SecretCipher 는 암호화를 끄고 평문 passthrough 로 동작하되, marker 있는 값은 키
 * 분실 신호로 fail-loud 한다는 invariant 를 실행 가능한 형태로 잠근다.
 *
 * Rule: SEC-A1, SEC-A3, SEC-I1, SEC-I7
 */
class SecretCipherKeyProvisioningTest {

    /** 키 미주입 + 플래그 false(기본) → at-rest 암호화 비활성(평문 저장, 정상 기동). */
    @Test
    void missingKey_withoutFlag_disablesEncryption() {
        assertThatCode(() -> new SecretCipher("", false))
                .describedAs("키 없고 fallback 미허용이면 암호화 비활성으로 정상 기동해야 한다(fail-closed 아님)")
                .doesNotThrowAnyException();
        SecretCipher cipher = new SecretCipher("", false);

        // 비활성: 평문을 그대로 저장(암호화 안 함, marker 없음)
        assertThat(cipher.encrypt("pw")).isEqualTo("pw");
        assertThat(SecretCipher.isMarked(cipher.encrypt("pw"))).isFalse();
        // 비활성: marker 없는 평문은 그대로 읽힌다
        assertThat(cipher.decrypt("pw")).isEqualTo("pw");
        // 비활성인데 marker 있는 값 = 키 분실 신호 → fail-loud
        assertThatThrownBy(() -> cipher.decrypt(SecretCipher.MARKER + "abc"))
                .describedAs("암호화 비활성에서 marker 있는 값은 키 분실 신호로 fail-loud 여야 한다")
                .isInstanceOf(IllegalStateException.class);
    }

    /** 키 미주입 + 플래그 true(비-prod) → fallback 키로 기동 허용 + round-trip 정상. */
    @Test
    void missingKey_withFlag_usesFallback() {
        assertThatCode(() -> new SecretCipher("", true))
                .describedAs("비-prod 우회 플래그가 있으면 fallback 키로 기동 가능해야 한다")
                .doesNotThrowAnyException();
        SecretCipher cipher = new SecretCipher("", true);
        assertThat(cipher.decrypt(cipher.encrypt("x"))).isEqualTo("x");
    }

    /** 암호화가 꺼져 있던 때 저장된 평문은 키를 켠 뒤에도 직접 호출자가 읽는다. marker 있는 값의 실패만 시끄럽다. */
    @Test
    void open_toleratesPlaintextStoredWhileOff_butFailsLoudOnMarkedValue() {
        SecretCipher cipher = SecretCipher.withKey("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

        assertThat(cipher.open("legacy-plain-secret")).isEqualTo("legacy-plain-secret");
        assertThat(cipher.open("JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP")).isEqualTo("JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP");
        assertThat(cipher.open(cipher.encrypt("sealed"))).isEqualTo("sealed");
        assertThatThrownBy(() -> cipher.open(SecretCipher.MARKER + "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                .isInstanceOf(IllegalStateException.class);
    }
}
