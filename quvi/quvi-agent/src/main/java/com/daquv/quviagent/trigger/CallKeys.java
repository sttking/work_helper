package com.daquv.quviagent.trigger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * {@link TriggerSourceKind#CALL} 트리거의 호출 key — 원문은 만들거나 바꾼 카드에서 그 사람에게 한 번 보이고, 저장되는 것은 SHA-256 hex 와 끝 4자뿐이다.
 * quvi-data 의 Conversation Trigger key 와 같은 꼴이다.
 *
 * <p>why SHA-256 이고 느린 KDF 가 아닌가: key 는 사람이 고르지 않은 256bit 난수라 추측으로 맞힐 크기가 아니고, 호출마다 저장본의
 * 해시와 대조하므로 결정적이어야 한다.
 */
final class CallKeys {

    static final String PREFIX = "qtk_";
    private static final SecureRandom RANDOM = new SecureRandom();
    // issue() 가 만드는 꼴 그대로 — 32 byte 를 패딩 없는 base64url 로 쓰면 43자다.
    private static final Pattern WELL_FORMED = Pattern.compile(Pattern.quote(PREFIX) + "[A-Za-z0-9_-]{43}");

    private CallKeys() {
    }

    record Issued(String key, String hash, String last4) {

        // 원문이 로그·예외에 새지 않게.
        @Override
        public String toString() {
            return "Issued[key=***, last4=" + last4 + "]";
        }
    }

    // 접두는 어느 key 인지 사람이 알아보게 할 뿐이다. 점(.)이 없어야 한다 — 점 둘이면 앞단 인증이 JWT 로 읽는다.
    static Issued issue() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String key = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new Issued(key, hash(key), key.substring(key.length() - 4));
    }

    /** 꼴이 맞지 않는 key 는 어느 트리거의 것도 아니다 — 해시를 셈하지 않는다. */
    static boolean wellFormed(String key) {
        return key != null && WELL_FORMED.matcher(key).matches();
    }

    static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean matches(String key, String storedHash) {
        if (!wellFormed(key) || storedHash == null) {
            return false;
        }
        return MessageDigest.isEqual(hash(key).getBytes(StandardCharsets.US_ASCII),
                storedHash.getBytes(StandardCharsets.US_ASCII));
    }
}
