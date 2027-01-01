package com.daquv.quvi.service.mcp.oauth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * PKCE (RFC 7636) — authorization-code 가로채기 방지. MCP 인증 스펙이 S256 을 MUST 로 요구한다.
 *
 * <p>verifier = 난수 43~128자(base64url). challenge = base64url(SHA-256(verifier)).
 * 새 의존성 없이 stdlib(SecureRandom·SHA-256)만 사용.
 */
public final class PkceUtil {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();

    private PkceUtil() {}

    /** 32바이트 난수 → base64url verifier (43자). */
    public static String newVerifier() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return B64URL.encodeToString(bytes);
    }

    /** S256 challenge = base64url(SHA-256(verifier)). */
    public static String challengeS256(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return B64URL.encodeToString(hash);
        } catch (Exception e) {
            throw new IllegalStateException("PKCE challenge 생성 실패", e);
        }
    }

    /** state·난수 토큰 (CSRF 방지). */
    public static String newState() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return B64URL.encodeToString(bytes);
    }
}
