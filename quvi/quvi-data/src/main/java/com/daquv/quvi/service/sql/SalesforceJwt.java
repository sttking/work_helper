package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;

/**
 * Salesforce OAuth 2.0 JWT bearer 의 assertion — RS256 으로 서명한 JWT 하나. JDK 의 서명만 쓴다.
 *
 * <p>개인 키는 PKCS#8 PEM({@code -----BEGIN PRIVATE KEY-----})만 읽는다. {@code openssl genrsa} 의 PKCS#1
 * ({@code BEGIN RSA PRIVATE KEY})은 {@code openssl pkcs8 -topk8 -nocrypt} 로 바꿔 둔다.
 */
final class SalesforceJwt {

    // Salesforce 는 exp 가 지금부터 3분 안이어야 받는다.
    private static final long LIFETIME_SECONDS = 180;

    private static final Base64.Encoder URL = Base64.getUrlEncoder().withoutPadding();

    private SalesforceJwt() {
    }

    /** sandbox 의 instance 주소(…sandbox.my.salesforce.com)는 test 로그인 서버가 audience 다. 나머지는 production 이다. */
    static String audience(String instanceBase) {
        return instanceBase.toLowerCase(Locale.ROOT).contains(".sandbox.")
                ? "https://test.salesforce.com" : "https://login.salesforce.com";
    }

    static String assertion(String consumerKey, String username, String audience, PrivateKey key, Instant now) {
        String header = URL.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String claims = URL.encodeToString(("{\"iss\":" + json(consumerKey) + ",\"sub\":" + json(username)
                + ",\"aud\":" + json(audience) + ",\"exp\":" + (now.getEpochSecond() + LIFETIME_SECONDS) + "}")
                .getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + claims;
        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(key);
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + URL.encodeToString(signer.sign());
        } catch (GeneralSecurityException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Salesforce JWT 에 서명하지 못했습니다 — 개인 키가 RSA 키인지 확인하세요", e);
        }
    }

    static PrivateKey privateKey(byte[] pem) {
        String text = new String(pem, StandardCharsets.US_ASCII);
        if (text.contains("BEGIN RSA PRIVATE KEY") || text.contains("BEGIN ENCRYPTED PRIVATE KEY")) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Salesforce 개인 키는 암호 없는 PKCS#8 PEM"
                    + "(BEGIN PRIVATE KEY)이어야 합니다 — openssl pkcs8 -topk8 -nocrypt 로 바꿔 두세요");
        }
        String body = text.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Salesforce 개인 키 파일을 읽지 못했습니다 — 암호 없는 PKCS#8 PEM(BEGIN PRIVATE KEY)인지 확인하세요");
        }
    }

    private static String json(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
