package com.daquv.quvi.config.security;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Base64;

/**
 * 저장 형식은 {@code p2$<반복수>$<Base64(salt+hash), 패딩 없음>} (p2 = PBKDF2WithHmacSHA256) 이다.
 * 태그가 없는 88자 값은 반복수를 적기 전에 저장된 것이라 100,000 으로 읽는다 — 이 읽기는 없애지 않는다.
 */
@Slf4j
public class PBKDF2PasswordEncoder implements PasswordEncoder {

    private static final int ITERATIONS = 600_000;
    private static final int LEGACY_ITERATIONS = 100_000;
    private static final int SALT_LENGTH = 32;
    private static final int HASH_LENGTH = 32;
    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final String TAG = "p2$";

    @Override
    public String encode(CharSequence rawPassword) {
        try {
            // 32바이트 랜덤 salt 생성
            SecureRandom random = new SecureRandom();
            byte[] salt = new byte[SALT_LENGTH];
            random.nextBytes(salt);

            // PBKDF2로 해싱
            byte[] hash = pbkdf2(rawPassword.toString().toCharArray(), salt, ITERATIONS, HASH_LENGTH);

            // salt + hash를 Base64로 인코딩해서 저장
            byte[] combined = new byte[SALT_LENGTH + HASH_LENGTH];
            System.arraycopy(salt, 0, combined, 0, SALT_LENGTH);
            System.arraycopy(hash, 0, combined, SALT_LENGTH, HASH_LENGTH);

            return TAG + ITERATIONS + "$" + Base64.getEncoder().withoutPadding().encodeToString(combined);

        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "비밀번호 인코딩 실패: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        // 로컬 비밀번호가 없는 계정(federated 사용자는 빈 값으로 만든다)은 예상된 거절이다 — 기록은 호출자 몫이라 ERROR 를 남기지 않는다
        if (encodedPassword == null || encodedPassword.isEmpty()) {
            // 바로 false 를 돌려주면 응답 시간으로 이 계정이 로컬 비밀번호가 없는 계정임이 드러난다 — 없는 id 와 같은 시간을 쓴다.
            return UnknownUserPassword.check(this, rawPassword);
        }
        try {
            Stored stored = Stored.parse(encodedPassword);
            byte[] combined = stored.combined();

            if (combined.length != SALT_LENGTH + HASH_LENGTH) {
                log.warn("해시 길이가 올바르지 않음. 예상: {}, 실제: {}", SALT_LENGTH + HASH_LENGTH, combined.length);
                return false;
            }

            // salt와 저장된 hash 분리 (첫 32바이트 = salt, 나머지 32바이트 = hash)
            byte[] salt = new byte[SALT_LENGTH];
            byte[] storedHash = new byte[HASH_LENGTH];
            System.arraycopy(combined, 0, salt, 0, SALT_LENGTH);
            System.arraycopy(combined, SALT_LENGTH, storedHash, 0, HASH_LENGTH);

            // 입력된 비밀번호를 같은 salt·반복수로 해싱
            byte[] computedHash = pbkdf2(rawPassword.toString().toCharArray(), salt, stored.iterations(), HASH_LENGTH);

            return MessageDigest.isEqual(storedHash, computedHash);

        } catch (Exception e) {
            log.error("비밀번호 검증 중 오류 발생", e);
            return false;
        }
    }

    @Override
    public boolean upgradeEncoding(String encodedPassword) {
        try {
            return Stored.parse(encodedPassword).iterations() < ITERATIONS;
        } catch (Exception e) {
            return false;
        }
    }

    private record Stored(int iterations, byte[] combined) {

        static Stored parse(String encoded) {
            if (!encoded.startsWith(TAG)) {
                return new Stored(LEGACY_ITERATIONS, Base64.getDecoder().decode(encoded));
            }
            int split = encoded.indexOf('$', TAG.length());
            int iterations = Integer.parseInt(encoded.substring(TAG.length(), split));
            if (iterations <= 0) {
                throw new IllegalArgumentException("반복수가 올바르지 않음: " + iterations);
            }
            return new Stored(iterations, Base64.getDecoder().decode(encoded.substring(split + 1)));
        }
    }

    /**
     * PBKDF2 해싱 수행
     */
    private byte[] pbkdf2(char[] password, byte[] salt, int iterations, int keyLength)
            throws NoSuchAlgorithmException, InvalidKeySpecException {

        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, keyLength * 8);
        SecretKeyFactory skf = SecretKeyFactory.getInstance(ALGORITHM);
        return skf.generateSecret(spec).getEncoded();
    }
}
