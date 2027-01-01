package com.daquv.quvi.service.atrest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Purpose: property — 장수명 비밀(refresh token·SA 키)의 at-rest 암호화 보증.
 * 정량 invariant: (1) encrypt→decrypt round-trip 동치, (2) ciphertext ≠ plaintext, (3) 같은 평문을 두 번
 * 암호화하면 IV 무작위화로 ciphertext 가 매번 다름(결정적 노출 0), (4) null/blank 는 passthrough.
 * dev fallback 키(allow-insecure-fallback-key opt-in)로 동작하며 외부 의존 없음.
 *
 * Rule: SEC-A7
 */
class SecretCipherTest {

    private SecretCipher cipher;

    @BeforeEach
    void setUp() {
        // 키 미주입 시 dev fallback 키는 opt-in(allow-insecure-fallback-key=true) 으로만 켜진다 — 명시 활성화.
        cipher = new SecretCipher("", true);
    }

    @Test
    void encrypt_decrypt_round_trip_은_원문과_동치다() {
        // Given
        String plain = "1//0g-refresh-token-AbC_123.long-secret";

        // When
        String enc = cipher.encrypt(plain);
        String back = cipher.decrypt(enc);

        // Then
        assertThat(back).isEqualTo(plain);
    }

    @Test
    void ciphertext_는_평문을_그대로_담지_않는다() {
        // Given
        String plain = "super-secret-value";

        // When
        String enc = cipher.encrypt(plain);

        // Then — 암호문에 평문이 그대로 보이지 않는다
        assertThat(enc).isNotEqualTo(plain);
        assertThat(enc).doesNotContain(plain);
    }

    @Test
    void 같은_평문도_매번_다른_ciphertext_가_된다() {
        // Given
        String plain = "same-input";

        // When — IV 가 암호화마다 새로 난수 생성됨
        String a = cipher.encrypt(plain);
        String b = cipher.encrypt(plain);

        // Then — 결정적 노출 없음 (두 암호문 상이), 그러나 둘 다 같은 평문으로 복호
        assertThat(a).isNotEqualTo(b);
        assertThat(cipher.decrypt(a)).isEqualTo(plain);
        assertThat(cipher.decrypt(b)).isEqualTo(plain);
    }

    @Test
    void null_과_빈문자열은_그대로_passthrough_한다() {
        // null/blank 는 "저장 안 함"을 의미 — 암호화하지 않고 그대로 반환
        assertThat(cipher.encrypt(null)).isNull();
        assertThat(cipher.encrypt("")).isEqualTo("");
        assertThat(cipher.decrypt(null)).isNull();
        assertThat(cipher.decrypt("")).isEqualTo("");
    }
}
