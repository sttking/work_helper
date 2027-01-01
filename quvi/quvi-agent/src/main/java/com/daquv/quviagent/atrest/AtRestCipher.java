package com.daquv.quviagent.atrest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * quring 의 저장 비밀(2차 인증 비밀·서명 키·배포 비밀)을 봉인하는 AES-256-GCM. 봉투는 quvi-data 의 것과 같다 —
 * {@code "QVS2:" + base64(keyId(4) ‖ IV(12) ‖ ciphertext‖tag)}, keyId 는 키의 SHA-256 앞 4바이트 — 그래서 S7 에서 넘겨받는
 * quvi-data 의 봉인 값을 같은 키로 연다.
 *
 * <p>불변식: 키 없이는 서지 않는다 — 평문으로 저장하는 모드가 없다. 옛 키({@code previous-keys})는 열기만 하고 봉인은 늘 지금 키다.
 * 예외 문구는 키 id 와 설정 이름만 말하고 값은 말하지 않는다.
 */
@Slf4j
@Component
public class AtRestCipher {

    public static final String MARKER = "QVS2:";
    static final String MARKER_V1 = "QVS1:";
    static final String KEY_SETTING = "QUVI_AT_REST_KEY";

    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_ID_BYTES = 4;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;
    private final byte[] keyId;
    private final List<SecretKeySpec> previous;

    public AtRestCipher(@Value("${quvi.agent.at-rest-key:}") String keyB64,
                        @Value("${quvi.agent.at-rest-previous-keys:}") String previousB64) {
        if (keyB64 == null || keyB64.isBlank()) {
            throw new IllegalStateException(KEY_SETTING + " is not set: quring keeps its stored secrets sealed "
                    + "and does not start without it (base64 of 32 bytes)");
        }
        this.key = parse(keyB64, KEY_SETTING);
        this.keyId = keyIdOf(key);
        List<SecretKeySpec> old = new ArrayList<>();
        if (previousB64 != null) {
            for (String part : previousB64.split(",")) {
                if (!part.isBlank()) {
                    old.add(parse(part, "QUVI_AT_REST_PREVIOUS_KEYS"));
                }
            }
        }
        this.previous = List.copyOf(old);
        log.info("[at-rest] sealing key id={}{}", hex(keyId), previous.isEmpty() ? ""
                : ", read-only previous key ids=" + previous.stream().map(k -> hex(keyIdOf(k))).toList());
    }

    /** 시험용 — 키는 정확히 32바이트. */
    public static AtRestCipher withKey(byte[] raw) {
        return new AtRestCipher(Base64.getEncoder().encodeToString(raw), "");
    }

    public String seal(String plaintext) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[KEY_ID_BYTES + IV_BYTES + ct.length];
            System.arraycopy(keyId, 0, out, 0, KEY_ID_BYTES);
            System.arraycopy(iv, 0, out, KEY_ID_BYTES, IV_BYTES);
            System.arraycopy(ct, 0, out, KEY_ID_BYTES + IV_BYTES, ct.length);
            return MARKER + Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("sealing failed: " + e.getClass().getSimpleName());
        }
    }

    /** 봉투가 아니거나 열 키가 없으면 던진다 — 봉인되지 않은 값을 비밀로 받지 않는다. */
    public String open(String sealed) {
        if (sealed == null || !(sealed.startsWith(MARKER) || sealed.startsWith(MARKER_V1))) {
            throw new IllegalStateException("stored secret is not sealed");
        }
        if (sealed.startsWith(MARKER)) {
            byte[] all = body(sealed.substring(MARKER.length()));
            if (all.length < KEY_ID_BYTES + IV_BYTES) {
                throw new IllegalStateException("sealed value is too short");
            }
            byte[] id = Arrays.copyOf(all, KEY_ID_BYTES);
            for (SecretKeySpec k : ring()) {
                if (Arrays.equals(keyIdOf(k), id)) {
                    return decrypt(k, all, KEY_ID_BYTES);
                }
            }
            throw new IllegalStateException("sealed with key id " + hex(id) + ", which is neither "
                    + KEY_SETTING + " nor in QUVI_AT_REST_PREVIOUS_KEYS");
        }
        // QVS1 은 keyId 가 없다 — GCM tag 가 맞는 키를 가린다.
        byte[] all = body(sealed.substring(MARKER_V1.length()));
        for (SecretKeySpec k : ring()) {
            try {
                return decrypt(k, all, 0);
            } catch (IllegalStateException e) {
                // 다음 키
            }
        }
        throw new IllegalStateException("sealed value opens with no configured key");
    }

    /**
     * quvi-data 와 함께 쓰는 표의 값 — at-rest 키 없이 도는 quvi-data 는 봉인하지 않고 적으므로, 봉투가 아니면 적힌 그대로가 값이다.
     * 봉투면 {@link #open} 과 같다.
     */
    public String openWrittenByQuviData(String stored) {
        return isSealed(stored) ? open(stored) : stored;
    }

    public static boolean isSealed(String stored) {
        return stored != null && (stored.startsWith(MARKER) || stored.startsWith(MARKER_V1));
    }

    /** 지금 키로 봉인된 값인가 — 키 교체 중 아직 옮기지 않은 값을 가린다. */
    public boolean isCurrent(String sealed) {
        if (sealed == null || !sealed.startsWith(MARKER)) {
            return false;
        }
        try {
            byte[] all = Base64.getDecoder().decode(sealed.substring(MARKER.length()));
            return all.length >= KEY_ID_BYTES && Arrays.equals(Arrays.copyOf(all, KEY_ID_BYTES), keyId);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** 지금 키가 아니면 열어 지금 키로 다시 봉인한다. */
    public String reseal(String sealed) {
        return isCurrent(sealed) ? sealed : seal(open(sealed));
    }

    private List<SecretKeySpec> ring() {
        List<SecretKeySpec> ring = new ArrayList<>(previous.size() + 1);
        ring.add(key);
        ring.addAll(previous);
        return ring;
    }

    private static String decrypt(SecretKeySpec k, byte[] all, int offset) {
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, all, offset, IV_BYTES));
            return new String(cipher.doFinal(all, offset + IV_BYTES, all.length - offset - IV_BYTES),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("sealed value does not open: " + e.getClass().getSimpleName());
        }
    }

    private static byte[] body(String b64) {
        try {
            return Base64.getDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("sealed value is not base64");
        }
    }

    private static SecretKeySpec parse(String b64, String setting) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(b64.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(setting + " is not base64");
        }
        if (raw.length != 32) {
            throw new IllegalStateException(setting + " must be 32 bytes (AES-256); it has " + raw.length);
        }
        return new SecretKeySpec(raw, "AES");
    }

    private static byte[] keyIdOf(SecretKeySpec k) {
        try {
            return Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(k.getEncoded()), KEY_ID_BYTES);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }
}
