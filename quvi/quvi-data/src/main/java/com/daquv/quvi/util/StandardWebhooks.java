package com.daquv.quvi.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * Standard Webhooks 서명 — 보내는 쪽({@link #sign})과 받는 쪽({@link #verify})이 한 구현을 쓴다.
 * 비밀은 {@code whsec_} + base64 의 꼴이어야 한다. 비밀이 틀린 꼴이면 {@code sign} 은 {@link IllegalStateException} 이다.
 */
public final class StandardWebhooks {

    public static final String SECRET_PREFIX = "whsec_";
    public static final String HEADER_ID = "webhook-id";
    public static final String HEADER_TIMESTAMP = "webhook-timestamp";
    public static final String HEADER_SIGNATURE = "webhook-signature";

    private StandardWebhooks() {
    }

    /** 비밀이 {@code whsec_} + base64(24~64 바이트) 인가. 틀리면 사유, 맞으면 null. */
    public static String secretProblem(String secret) {
        if (secret == null || !secret.startsWith(SECRET_PREFIX)) return "must start with whsec_";
        try {
            int n = Base64.getDecoder().decode(secret.substring(SECRET_PREFIX.length())).length;
            return n < 24 || n > 64 ? "must hold 24 to 64 random bytes" : null;
        } catch (IllegalArgumentException e) {
            return "is not base64 after whsec_";
        }
    }

    /** {@code v1,} + base64(HMAC-SHA256(비밀 바이트, id.timestamp.body)). */
    public static String sign(String secret, String messageId, String timestamp, String body) {
        return sign(secret, messageId, timestamp, body.getBytes(StandardCharsets.UTF_8));
    }

    public static String sign(String secret, String messageId, String timestamp, byte[] body) {
        try {
            byte[] key = Base64.getDecoder().decode(secret.substring(SECRET_PREFIX.length()));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update((messageId + "." + timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return "v1," + Base64.getEncoder().encodeToString(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 받은 {@code webhook-signature}(공백으로 가른 {@code v1,…} 여럿일 수 있다) 가운데 하나라도 이 본문의 서명과 같은가.
     * 비교는 상수 시간이다. 비밀이 쓸 수 없는 꼴이거나 어느 값이 비면 false 이고 예외를 던지지 않는다.
     */
    public static boolean verify(String secret, String messageId, String timestamp, String signatureHeader, byte[] body) {
        if (messageId == null || timestamp == null || signatureHeader == null || secretProblem(secret) != null) {
            return false;
        }
        byte[] expected = sign(secret, messageId, timestamp, body).getBytes(StandardCharsets.UTF_8);
        boolean matched = false;
        for (String candidate : signatureHeader.trim().split("\\s+")) {
            // 하나가 맞아도 나머지를 끝까지 비교한다 — 어느 것이 맞았는지가 시간으로 새지 않게.
            matched |= MessageDigest.isEqual(expected, candidate.getBytes(StandardCharsets.UTF_8));
        }
        return matched;
    }
}
