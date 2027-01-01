package com.daquv.quviagent.account;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.springframework.stereotype.Component;

/**
 * 비밀번호 해시 — quvi-data 와 같은 저장 모양 {@code p2$<반복수>$<base64(salt‖hash), 패딩 없음>}(PBKDF2WithHmacSHA256). S7 에서 넘겨받는
 * quvi-data 의 해시를 그대로 확인한다. 태그 없는 값은 반복수를 적기 전의 것이라 100,000 으로 읽는다.
 *
 * <p>트랩: 비밀번호가 없는 계정·없는 id 도 진짜 확인과 같은 시간을 쓴다({@link #matchesNothing}) — 응답 시간으로 계정이 드러나지
 * 않게.
 */
@Component
public class PasswordHasher {

    static final int ITERATIONS = 600_000;
    private static final int LEGACY_ITERATIONS = 100_000;
    private static final int SALT = 32;
    private static final int HASH = 32;
    private static final String TAG = "p2$";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final int iterations;
    // 시간을 맞추려고 확인하는 값 — 무엇과도 맞지 않는다.
    private final String dummy;

    public PasswordHasher() {
        this(ITERATIONS);
    }

    PasswordHasher(int iterations) {
        this.iterations = iterations;
        this.dummy = TAG + iterations + "$" + Base64.getEncoder().withoutPadding().encodeToString(new byte[SALT + HASH]);
    }

    public String hash(String raw) {
        byte[] salt = new byte[SALT];
        RANDOM.nextBytes(salt);
        byte[] combined = new byte[SALT + HASH];
        System.arraycopy(salt, 0, combined, 0, SALT);
        System.arraycopy(pbkdf2(raw, salt, iterations), 0, combined, SALT, HASH);
        return TAG + iterations + "$" + Base64.getEncoder().withoutPadding().encodeToString(combined);
    }

    public boolean matches(String raw, String stored) {
        if (stored == null || stored.isEmpty()) {
            matchesNothing(raw);
            return false;
        }
        try {
            int iter;
            byte[] combined;
            if (stored.startsWith(TAG)) {
                int split = stored.indexOf('$', TAG.length());
                iter = Integer.parseInt(stored.substring(TAG.length(), split));
                combined = Base64.getDecoder().decode(stored.substring(split + 1));
            } else {
                iter = LEGACY_ITERATIONS;
                combined = Base64.getDecoder().decode(stored);
            }
            if (iter <= 0 || combined.length != SALT + HASH) {
                return false;
            }
            byte[] salt = new byte[SALT];
            byte[] want = new byte[HASH];
            System.arraycopy(combined, 0, salt, 0, SALT);
            System.arraycopy(combined, SALT, want, 0, HASH);
            return MessageDigest.isEqual(want, pbkdf2(raw, salt, iter));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 더 강한 반복수로 다시 쓸 값인가. */
    public boolean needsRehash(String stored) {
        if (stored == null || !stored.startsWith(TAG)) {
            return stored != null && !stored.isEmpty();
        }
        try {
            return Integer.parseInt(stored.substring(TAG.length(), stored.indexOf('$', TAG.length()))) < iterations;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 없는 계정의 확인 — 같은 시간을 쓰고 늘 거짓이다. */
    public void matchesNothing(String raw) {
        matches(raw == null ? "" : raw, dummy);
    }

    private static byte[] pbkdf2(String raw, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(raw.toCharArray(), salt, iterations, HASH * 8);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
