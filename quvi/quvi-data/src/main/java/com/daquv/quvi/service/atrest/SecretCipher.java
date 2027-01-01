package com.daquv.quvi.service.atrest;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 배포 전체가 하나의 마스터 키로 쓰는 at-rest 대칭 암호화 — DB 에 사는 비밀(db_user_pw, MCP OAuth token·client secret,
 * Webhook 비밀 헤더 값, MCP Event 구독 서명 비밀, 메일 통로 SMTP 비밀번호, 2차 인증 비밀·복구 코드 키)과
 * {@link StoredValueCipher} 가 감싸는 되읽는 저장물(node state, 결과 행, 답변 문장).
 *
 * <p>AES-256-GCM. 키는 배포 환경에서 {@code quvi.security.at-rest-key}(env {@code QUVI_AT_REST_KEY}, base64 32바이트)로 주입한다.
 * air-gap·vendor-neutral DB 제약과 무관하게 앱 레벨에서 동작 — DB 덤프가 유출돼도 키 없이는 복호 불가.
 *
 * <p>출력 포맷: {@code "QVS2:" || base64( keyId(4) || IV(12) || ciphertext||tag )}. keyId 는 그 값을 봉인한 키의
 * SHA-256 앞 4바이트다 — 키 두 개가 한 배포에 공존할 수 있게 한다: 새 키를
 * {@code quvi.security.at-rest-key} 에, 옛 키를 {@code quvi.security.at-rest-previous-keys} 에 두면 옛 키의 값은 그대로
 * 읽히고, 다시 저장되는 값({@link #reseal})은 새 키로 옮겨 간다. 앞선 포맷 {@code "QVS1:" || base64( IV(12) || ciphertext||tag )}
 * 은 keyId 가 없어 지금 키, 이어서 옛 키 순으로 열어 본다(GCM tag 가 맞는 키를 가린다).
 * version marker({@link #MARKER}·{@link #MARKER_V1})는 at-rest 봉투를 self-identifying 하게 만들어, converter 가
 * 'marker 있는데 복호 실패 = 키 회전/손상(fail-loud)' 과 'marker 없음 = legacy 평문(tolerate)' 을 가르게 한다. 두 marker 는
 * 길이가 같다. IV 는 암호화마다 새로 난수 생성. {@link #decrypt}는 marker 없는 legacy 암호문(구 MCP)도 복호한다 — back-compat.
 *
 * <p>at-rest 암호화는 *기능*이지 필수가 아니다 — 키 미설정 시 암호화 없이 평문으로 저장하고 정상
 * 기동한다(encryption disabled, passthrough). {@code quvi.security.allow-insecure-fallback-key=true}
 * (비-prod 전용)면 키 미설정이어도 고정 dev fallback 키로 암호화 경로를 켜되 경고한다(테스트·데모용).
 * 공개 소스 상수 키로 '암호화한 척' 하지 않으려고 fallback 은 명시 opt-in 으로만 둔다.
 */
@Slf4j
@Component
public class SecretCipher {

    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * 지금 쓰는 at-rest 봉투 version marker(keyId 를 담는다). {@code ':'} 는 base64 알파벳에 없어 legacy base64 암호문·평문과
     * 충돌하지 않는다. {@link #MARKER_V1} 과 길이가 같다 — 행 머리만 읽어 marker 를 보는 자리가 이 길이를 쓴다.
     */
    public static final String MARKER = "QVS2:";

    /** keyId 가 없는 앞선 봉투의 marker. 읽기만 한다. */
    public static final String MARKER_V1 = "QVS1:";

    private static final int KEY_ID_BYTES = 4;

    /** dev/test fallback (프로덕션 미사용). 키 미주입 + allow-insecure-fallback-key=true 일 때만 쓰이고 경고. */
    private static final byte[] DEV_FALLBACK_KEY =
            "quvi-dev-mcp-secret-key-32bytes!".getBytes(StandardCharsets.UTF_8); // 정확히 32 bytes

    private final SecretKeySpec key;
    private final byte[] keyId;
    /** 옛 키 — 읽기 전용. 봉인은 늘 {@link #key} 로 한다. */
    private final List<SecretKeySpec> previousKeys;
    private final AtomicBoolean plaintextReadWarned = new AtomicBoolean();

    /**
     * {@code allowInsecureFallbackKey}: 키 미주입 시 공개 dev fallback 키로 암호화 경로를 켤지(비-prod 전용, 테스트·데모).
     * false 면 키 없을 때 암호화 비활성(평문 저장, 정상 기동).
     */
    @Autowired
    public SecretCipher(@Value("${quvi.security.at-rest-key:}") String configuredKeyB64,
                        @Value("${quvi.security.allow-insecure-fallback-key:false}") boolean allowInsecureFallbackKey,
                        @Value("${quvi.security.at-rest-previous-keys:}") String previousKeysB64) {
        this(resolveKey(configuredKeyB64, allowInsecureFallbackKey), parsePreviousKeys(previousKeysB64));
        if (key == null && !previousKeys.isEmpty()) {
            throw new IllegalStateException("quvi.security.at-rest-previous-keys 가 있는데 quvi.security.at-rest-key 가 없습니다 — "
                    + "옛 키는 새 키로 옮겨 가는 동안만 둡니다. 지금 키를 QUVI_AT_REST_KEY 에 넣으세요.");
        }
        if (key != null) {
            log.info("[at-rest] 봉인 키 id={}{}", hex(keyId), previousKeys.isEmpty() ? ""
                    : ", 읽기만 하는 옛 키 id=" + previousKeys.stream().map(k -> hex(keyIdOf(k))).toList());
        }
    }

    public SecretCipher(String configuredKeyB64, boolean allowInsecureFallbackKey) {
        this(configuredKeyB64, allowInsecureFallbackKey, "");
    }

    private SecretCipher(SecretKeySpec key, List<SecretKeySpec> previousKeys) {
        this.key = key;
        this.keyId = key == null ? null : keyIdOf(key);
        this.previousKeys = List.copyOf(previousKeys);
    }

    /** at-rest 설정과 무관하게 늘 켜진 cipher. 키는 정확히 32바이트. */
    public static SecretCipher withKey(byte[] raw) {
        return new SecretCipher(new SecretKeySpec(raw, "AES"), List.of());
    }

    /** 지금 키 {@code raw} 로 봉인하고, {@code previous} 로 봉인된 값도 읽는 cipher. 키는 모두 정확히 32바이트. */
    public static SecretCipher withKeys(byte[] raw, byte[]... previous) {
        return new SecretCipher(new SecretKeySpec(raw, "AES"),
                Arrays.stream(previous).map(p -> new SecretKeySpec(p, "AES")).toList());
    }

    /** at-rest 암호화가 꺼진 cipher — 키 미설정 배포와 같다(평문 passthrough, marker 있는 값은 fail-loud). */
    public static SecretCipher disabled() {
        return new SecretCipher(null, List.of());
    }

    private static List<SecretKeySpec> parsePreviousKeys(String previousKeysB64) {
        List<SecretKeySpec> out = new ArrayList<>();
        if (previousKeysB64 == null || previousKeysB64.isBlank()) {
            return out;
        }
        for (String part : previousKeysB64.split(",")) {
            if (part.isBlank()) {
                continue;
            }
            byte[] raw = Base64.getDecoder().decode(part.trim());
            if (raw.length != 32) {
                throw new IllegalStateException(
                        "quvi.security.at-rest-previous-keys 의 키는 각각 base64 32바이트(AES-256) 여야 합니다. 실제 길이=" + raw.length);
            }
            out.add(new SecretKeySpec(raw, "AES"));
        }
        return out;
    }

    /** 키의 SHA-256 앞 4바이트. 키를 드러내지 않고 어느 키인지 가린다. */
    private static byte[] keyIdOf(SecretKeySpec k) {
        try {
            return Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(k.getEncoded()), KEY_ID_BYTES);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 을 쓸 수 없습니다", e);
        }
    }

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    private static SecretKeySpec resolveKey(String configuredKeyB64, boolean allowInsecureFallbackKey) {
        byte[] raw;
        if (configuredKeyB64 != null && !configuredKeyB64.isBlank()) {
            raw = Base64.getDecoder().decode(configuredKeyB64.trim());
            if (raw.length != 32) {
                throw new IllegalStateException(
                        "quvi.security.at-rest-key 는 base64 32바이트(AES-256) 여야 합니다. 실제 길이=" + raw.length);
            }
        } else if (allowInsecureFallbackKey) {
            log.warn("quvi.security.at-rest-key 미설정 — 공개 dev fallback 키로 암호화 경로 활성화"
                    + "(allow-insecure-fallback-key=true, 비-prod 전용·테스트/데모). 프로덕션에서는 반드시 env 로 주입하세요.");
            raw = DEV_FALLBACK_KEY;
        } else {
            // 키 미설정 + fallback 미허용 = at-rest 암호화 비활성(평문 저장, 정상 기동). 암호화는 *기능*이지
            // 필수가 아니다. 공개 소스 상수 키로 '암호화한 척' 하지 않고 정직하게 평문으로 둔다.
            log.warn("quvi.security.at-rest-key 미설정 — at-rest 암호화 비활성. DB-거주 비밀(MCP 시크릿·Webhook 비밀 header 값·"
                    + "DB Source 비밀번호·Notification 메일 비밀번호·MCP Event 구독 서명 비밀·2차 인증 비밀·복구 코드 키)은 "
                    + "평문으로 저장됩니다. 암호화하려면 QUVI_AT_REST_KEY(base64 32B)를 주입하세요.");
            return null;
        }
        return new SecretKeySpec(raw, "AES");
    }

    /**
     * 평문 → {@code MARKER + base64(IV||cipher)}. null/blank 는 그대로 반환(저장 안 함을 의미).
     * at-rest 암호화 비활성(키 미설정)이면 평문을 그대로 반환한다 — 암호화는 기능이지 필수가 아니다.
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        if (key == null) {
            return plaintext; // at-rest 암호화 비활성 — 평문 저장(marker 없음)
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[KEY_ID_BYTES + iv.length + ct.length];
            System.arraycopy(keyId, 0, out, 0, KEY_ID_BYTES);
            System.arraycopy(iv, 0, out, KEY_ID_BYTES, iv.length);
            System.arraycopy(ct, 0, out, KEY_ID_BYTES + iv.length, ct.length);
            return MARKER + Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("SecretCipher 암호화 실패", e);
        }
    }

    /**
     * 봉투 → 평문. null/blank 는 그대로 반환. {@code QVS2:} 는 keyId 가 가리키는 키(지금 키 또는 옛 키)로, {@code QVS1:} 과
     * marker 없는 legacy 암호문은 지금 키, 이어서 옛 키 순으로 연다. keyId 에 맞는 키가 없으면 fail-loud 이고 그 keyId 를 말한다.
     * at-rest 암호화 비활성(키 미설정)이면: marker 있는 값은 '키 있던 시절 암호문 = 키 분실' 신호로
     * fail-loud, marker 없는 값은 비활성 중 저장된 평문으로 보아 그대로 통과시킨다(MCP 직접 호출·converter 공통).
     */
    public String decrypt(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return encoded;
        }
        if (key == null) {
            if (isMarked(encoded)) {
                throw new IllegalStateException(
                        "SecretCipher 복호화 불가 — marker 있는 암호문이나 at-rest 키가 없습니다"
                        + "(키 분실/제거?). QUVI_AT_REST_KEY 를 복원하세요.");
            }
            return encoded; // 암호화 비활성 중 저장된 평문 → 그대로 반환
        }
        if (encoded.startsWith(MARKER)) {
            byte[] all = decodeBody(encoded.substring(MARKER.length()));
            if (all.length < KEY_ID_BYTES + IV_BYTES) {
                throw new IllegalStateException("SecretCipher 복호화 실패 — 봉투가 짧습니다");
            }
            byte[] id = Arrays.copyOf(all, KEY_ID_BYTES);
            SecretKeySpec k = keyFor(id);
            if (k == null) {
                throw new IllegalStateException("SecretCipher 복호화 불가 — 이 값은 키 id " + hex(id) + " 로 봉인됐는데 그 키가 없습니다"
                        + "(지금 키 id=" + hex(keyId) + "). 옛 키라면 QUVI_AT_REST_PREVIOUS_KEYS 에 넣으세요.");
            }
            try {
                return open(k, all, KEY_ID_BYTES);
            } catch (Exception e) {
                throw new IllegalStateException("SecretCipher 복호화 실패", e);
            }
        }
        // QVS1 과 legacy(marker 없는, 구 MCP) 암호문 — keyId 가 없어 지금 키, 이어서 옛 키 순으로 연다. back-compat.
        byte[] all = decodeBody(encoded.startsWith(MARKER_V1) ? encoded.substring(MARKER_V1.length()) : encoded);
        Exception first = null;
        for (SecretKeySpec k : ring()) {
            try {
                return open(k, all, 0);
            } catch (Exception e) {
                if (first == null) {
                    first = e;
                }
            }
        }
        throw new IllegalStateException("SecretCipher 복호화 실패", first);
    }

    private static byte[] decodeBody(String body) {
        try {
            return Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("SecretCipher 복호화 실패", e);
        }
    }

    private static String open(SecretKeySpec k, byte[] all, int offset) throws Exception {
        if (all.length < offset + IV_BYTES) {
            throw new IllegalArgumentException("봉투가 짧습니다");
        }
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, all, offset, IV_BYTES));
        byte[] pt = cipher.doFinal(all, offset + IV_BYTES, all.length - offset - IV_BYTES);
        return new String(pt, StandardCharsets.UTF_8);
    }

    /** 지금 키, 이어서 옛 키. */
    private List<SecretKeySpec> ring() {
        List<SecretKeySpec> ring = new ArrayList<>(previousKeys.size() + 1);
        ring.add(key);
        ring.addAll(previousKeys);
        return ring;
    }

    private SecretKeySpec keyFor(byte[] id) {
        for (SecretKeySpec k : ring()) {
            if (Arrays.equals(keyIdOf(k), id)) {
                return k;
            }
        }
        return null;
    }

    /**
     * 저장된 비밀을 읽는 직접 호출자의 입구. marker 없는 값은 암호화가 꺼져 있던 때 저장된 평문일 수 있어,
     * 복호를 시도하고 실패하면 원문을 그대로 돌려준다. marker 있는 값의 복호 실패는 키 회전/손상이므로 예외를 그대로 던진다.
     */
    public String open(String stored) {
        if (isMarked(stored)) {
            return decrypt(stored);
        }
        try {
            // marker 없음 = pre-marker 암호문일 수도, 평문일 수도 있다. 단정해 통과시키면 pre-marker 암호문이 새므로 복호를 먼저 시도한다.
            return decrypt(stored);
        } catch (IllegalStateException e) {
            // 키가 없으면 decrypt 가 marker 없는 값을 던지지 않으므로 여기는 암호화가 켜져 있을 때만 온다.
            // 값과 예외 메시지는 비밀을 담을 수 있어 남기지 않는다 — cause 의 class 이름만.
            String cause = e.getCause() == null ? "-" : e.getCause().getClass().getSimpleName();
            if (plaintextReadWarned.compareAndSet(false, true)) {
                log.warn("[at-rest] marker 없는 저장 비밀을 평문으로 읽었다(legacy 평문, 또는 복호 안 되는 pre-marker 암호문 — "
                        + "키 회전/손상?). 그 비밀을 다시 저장하면 암호화된다. 이후 같은 경우는 DEBUG 로만 남긴다. cause={}", cause);
            } else {
                log.debug("[at-rest] marker 없는 저장 비밀을 평문으로 읽었다. cause={}", cause);
            }
            return stored;
        }
    }

    /**
     * 저장된 값을 열지 않고 다시 쓰는 자리의 입구 — 새 입력 없이 이어 쓰는 비밀번호, 다른 값을 고치며 함께 다시 쓰는 값.
     * 암호화가 켜져 있는데 marker 가 없으면 키가 없던 때의 평문이므로 열어 암호화해 돌려준다. 지금 키가 아닌 봉투(QVS1, 옛 키의
     * QVS2)는 열어 지금 키로 다시 봉인한다 — 키 교체가 다시 저장될 때마다 조금씩 진행된다. 열 수 없는 봉투는 받은 그대로 두어
     * 다른 칸의 저장을 막지 않는다(읽는 자리의 fail-loud 는 그대로다). 그 밖에는 받은 그대로다.
     */
    public String reseal(String stored) {
        if (stored == null || stored.isEmpty() || key == null || isCurrent(stored)) {
            return stored;
        }
        if (!isMarked(stored)) {
            return encrypt(open(stored));
        }
        try {
            return encrypt(decrypt(stored));
        } catch (IllegalStateException e) {
            return stored;
        }
    }

    /** 값이 지금 키로 봉인된 {@code QVS2:} 봉투인가. 키 교체 중 아직 옮겨 가지 않은 값을 가린다. */
    public boolean isCurrent(String stored) {
        if (key == null || stored == null || !stored.startsWith(MARKER)) {
            return false;
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(MARKER.length()));
            return all.length >= KEY_ID_BYTES && Arrays.equals(Arrays.copyOf(all, KEY_ID_BYTES), keyId);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** 이 배포가 키를 들고 있어 암호화가 켜져 있는가. 켜져 있어야만 하는 domain 의 기동 가드가 읽는다. */
    public boolean isEnabled() {
        return key != null;
    }

    /**
     * 값이 신규 marker 봉투인지. converter 가 'marker 있는데 복호 실패 = 키 회전/손상 → fail-loud' 와
     * 'marker 없음 = legacy 평문 → tolerate' 를 가르는 데 쓴다.
     */
    public static boolean isMarked(String value) {
        return value != null && (value.startsWith(MARKER) || value.startsWith(MARKER_V1));
    }
}
