package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;

/**
 * {@code <body>.<tag>} — base64url 로 인코딩된 body 에 용도별 키의 HMAC 태그를 붙이고 여는 한 곳. body 의 모양·claim 검사는
 * 부르는 쪽 몫이다. 서로 다른 용도는 키가 달라 서로의 것을 열지 못한다.
 */
final class McpSignedEnvelope {

    static final int FULL_TAG = 32;
    private static final String HMAC = "HmacSHA256";

    private final McpOAuthSigningKey signingKey;
    private final String purpose;
    private final int tagBytes;
    private volatile byte[] key;

    /** @param tagBytes 태그를 앞에서 이만큼만 쓴다 — {@link #FULL_TAG} 면 자르지 않는다 */
    McpSignedEnvelope(McpOAuthSigningKey signingKey, String purpose, int tagBytes) {
        this.signingKey = signingKey;
        this.purpose = purpose;
        this.tagBytes = tagBytes;
    }

    String seal(String encodedBody) {
        return encodedBody + "." + tag(encodedBody);
    }

    /** 태그가 맞으면 body, 아니면 empty. */
    Optional<String> open(String signed) {
        int dot = signed.lastIndexOf('.');
        if (dot <= 0) {
            return Optional.empty();
        }
        String body = signed.substring(0, dot);
        boolean same = MessageDigest.isEqual(tag(body).getBytes(StandardCharsets.US_ASCII),
                signed.substring(dot + 1).getBytes(StandardCharsets.US_ASCII));
        return same ? Optional.of(body) : Optional.empty();
    }

    private String tag(String encodedBody) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key(), HMAC));
            byte[] full = mac.doFinal(encodedBody.getBytes(StandardCharsets.US_ASCII));
            byte[] used = tagBytes >= full.length ? full : Arrays.copyOf(full, tagBytes);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(used);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] key() {
        byte[] k = key;
        if (k == null) {
            k = signingKey.derive(purpose);
            key = k;
        }
        return k;
    }
}
