package com.daquv.quvi.config.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — `PBKDF2PasswordEncoder` 의 정량/crypto 보증 (real 인코더, mock 없음):
 *            (1) encode → `p2$<반복수>$` 태그 + 86-char Base64 (salt 32 + hash 32 bytes).
 *                출력 크기 변경은 DB 컬럼 길이/마이그레이션 영향 (user_pwd 엔티티 길이 100 안).
 *            (2) 같은 평문 두 번 encode → 다른 출력. 랜덤 salt 가 살아 있어야 rainbow table
 *                공격 방어 유효.
 *            (3) matches(raw, encode(raw)) → true / matches(wrong, ...) → false (basic
 *                discrimination property).
 *            (4) 잘못된 encoded 입력 → exception 대신 false (defensive — DB 손상 행이
 *                전체 login flow 를 깨뜨리지 않음).
 *            (5) empty password 도 정상 동작.
 *            (6) 태그 없는 옛 88-char 값(반복수 100,000)도 계속 검증되고 upgradeEncoding=true —
 *                반복수를 올려도 기존 계정이 잠기지 않아야 한다. 현재 반복수 값은 false.
 *            (7) 현재보다 낮은 반복수를 적은 태그 값도 검증되고 upgradeEncoding=true.
 *          알고리즘 / 반복수 / salt 크기 변경 시 동시에 빨강 → 호환성 깨짐을 즉시 감지.
 */
public class PBKDF2PasswordEncoderTest {

    private PBKDF2PasswordEncoder encoder;

    @BeforeEach
    public void setUp() {
        encoder = new PBKDF2PasswordEncoder();
    }

    @Test
    public void testEncode_ValidPassword_ReturnsBase64String() {
        // Given
        String rawPassword = "mySecretPassword123";

        // When
        String encoded = encoder.encode(rawPassword);

        // Then
        assertThat(encoded).isNotNull();
        assertThat(encoded).isNotEmpty();
        // 태그 + salt(32 bytes) + hash(32 bytes) = 64 bytes -> 패딩 없는 Base64 길이는 86
        assertThat(encoded).startsWith("p2$").hasSize(encoded.indexOf('$', 3) + 1 + 86);
        assertThat(encoded.length()).isLessThanOrEqualTo(100);
    }

    @Test
    public void testEncode_SamePasswordTwice_ProducesDifferentHashes() {
        // Given
        String rawPassword = "samePassword";

        // When
        String encoded1 = encoder.encode(rawPassword);
        String encoded2 = encoder.encode(rawPassword);

        // Then - 랜덤 salt로 인해 다른 해시 생성
        assertThat(encoded1).isNotEqualTo(encoded2);
    }

    @Test
    public void testMatches_CorrectPassword_ReturnsTrue() {
        // Given
        String rawPassword = "correctPassword!@#";
        String encoded = encoder.encode(rawPassword);

        // When
        boolean result = encoder.matches(rawPassword, encoded);

        // Then
        assertThat(result).isTrue();
    }

    @Test
    public void testMatches_WrongPassword_ReturnsFalse() {
        // Given
        String rawPassword = "correctPassword";
        String encoded = encoder.encode(rawPassword);

        // When
        boolean result = encoder.matches("wrongPassword", encoded);

        // Then
        assertThat(result).isFalse();
    }

    @Test
    public void testMatches_InvalidEncodedPassword_ReturnsFalse() {
        // Given
        String rawPassword = "testPassword";
        String invalidEncoded = "dGhpcyBpcyBub3QgYSB2YWxpZCBoYXNo"; // 유효하지 않은 길이의 Base64

        // When
        boolean result = encoder.matches(rawPassword, invalidEncoded);

        // Then
        assertThat(result).isFalse();
    }

    @Test
    public void testMatches_EmptyPassword_WorksCorrectly() {
        // Given
        String rawPassword = "";
        String encoded = encoder.encode(rawPassword);

        // When
        boolean matchesCorrect = encoder.matches("", encoded);
        boolean matchesWrong = encoder.matches("notempty", encoded);

        // Then
        assertThat(matchesCorrect).isTrue();
        assertThat(matchesWrong).isFalse();
    }

    @Test
    public void testMatches_UntaggedLegacyHash_StillVerifiesAndAsksForUpgrade() throws Exception {
        String legacy = legacyHash("legacyPassword", 100_000, false);

        assertThat(legacy).hasSize(88);
        assertThat(encoder.matches("legacyPassword", legacy)).isTrue();
        assertThat(encoder.matches("wrongPassword", legacy)).isFalse();
        assertThat(encoder.upgradeEncoding(legacy)).isTrue();
    }

    @Test
    public void testMatches_TaggedLowerIterations_VerifiesAndAsksForUpgrade() throws Exception {
        String lower = legacyHash("lowerPassword", 150_000, true);

        assertThat(encoder.matches("lowerPassword", lower)).isTrue();
        assertThat(encoder.upgradeEncoding(lower)).isTrue();
    }

    @Test
    public void testUpgradeEncoding_FreshHash_ReturnsFalse() {
        assertThat(encoder.upgradeEncoding(encoder.encode("fresh"))).isFalse();
        assertThat(encoder.upgradeEncoding("not-a-hash")).isFalse();
    }

    private static String legacyHash(String raw, int iterations, boolean tagged) throws Exception {
        byte[] salt = new byte[32];
        new SecureRandom().nextBytes(salt);
        byte[] hash = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec(raw.toCharArray(), salt, iterations, 256)).getEncoded();
        byte[] combined = new byte[64];
        System.arraycopy(salt, 0, combined, 0, 32);
        System.arraycopy(hash, 0, combined, 32, 32);
        return tagged
                ? "p2$" + iterations + "$" + Base64.getEncoder().withoutPadding().encodeToString(combined)
                : Base64.getEncoder().encodeToString(combined);
    }
}
