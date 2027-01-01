package com.daquv.quviagent.license;

import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;

/**
 * Daquv 가 서명해 건넨 배포의 License — 배포처 이름, 덮는 마지막 날({@code expires}), 설명. 형식의 정본은 control-plane 의
 * 발급 도구다: {@code QVL1.{base64url(payload)}.{base64url(sig)}}, 서명 메시지는 {@code quvi-license:v1:} + payload 바이트.
 *
 * <p>계약: 서명이 인코딩된 바이트를 그대로 덮으므로 payload 를 다시 직렬화해 검증하지 않는다. 접두는 같은 ML-DSA-65 키로 서명한 V3
 * API Key 의 서명이 License 로 읽히지 않게 한다.
 */
public record License(String id, String deployment, LocalDate expires, String issued, String note) {

    static final String PREFIX = "QVL1";
    static final String PUBLIC_KEY_PATH = "keys/daquv-signing-mldsa65.pub";
    private static final byte[] SIGNED_PREFIX = "quvi-license:v1:".getBytes(StandardCharsets.UTF_8);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 받지 않으면 {@link IllegalArgumentException} — 메시지는 기동 로그에 그대로 서는 이유다. */
    public static License read(String text, PublicKey key) {
        String[] parts = text.strip().split("\\.", -1);
        if (parts.length != 3 || !PREFIX.equals(parts[0])) {
            throw new IllegalArgumentException(Words.say("license.badForm", "prefix", PREFIX));
        }
        byte[] payload;
        byte[] signature;
        try {
            payload = Base64.getUrlDecoder().decode(parts[1]);
            signature = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(Words.say("license.notBase64"));
        }
        if (!verifies(key, payload, signature)) {
            throw new IllegalArgumentException(Words.say("license.badSignature"));
        }
        JsonNode body;
        try {
            body = JSON.readTree(payload);
        } catch (IOException e) {
            throw new IllegalArgumentException(Words.say("license.notJson"));
        }
        if (body == null || !body.path("v").isInt() || body.get("v").intValue() != 1) {
            throw new IllegalArgumentException(Words.say("license.unknownVersion", "version", body == null ? null : body.get("v")));
        }
        String id = text(body, "id");
        String deployment = text(body, "deployment");
        String expires = text(body, "expires");
        if (id == null || deployment == null || deployment.isBlank() || expires == null) {
            throw new IllegalArgumentException(Words.say("license.missingField"));
        }
        LocalDate lastDay;
        try {
            lastDay = LocalDate.parse(expires);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(Words.say("license.badDate"));
        }
        return new License(id, deployment, lastDay, text(body, "issued"), text(body, "note"));
    }

    /**
     * 배포물에 든 공급자 공개키 — V3 API Key 와 같은 키다. 읽지 못하면 {@link IllegalStateException}: 공개키가 빠진 배포물이거나
     * ML-DSA 가 없는 JDK(17.0.21 미만)다.
     */
    static PublicKey supplierKey() {
        ClassPathResource resource = new ClassPathResource(PUBLIC_KEY_PATH);
        if (!resource.exists()) {
            throw new IllegalStateException(PUBLIC_KEY_PATH + " 가 배포물에 없다");
        }
        byte[] der;
        try (InputStream in = resource.getInputStream()) {
            der = Base64.getDecoder().decode(new String(in.readAllBytes(), StandardCharsets.UTF_8).trim());
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException(PUBLIC_KEY_PATH + " 를 읽지 못한다", e);
        }
        try {
            return KeyFactory.getInstance("ML-DSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("이 JDK(" + System.getProperty("java.version")
                    + ")에는 ML-DSA 가 없다 — JDK 17.0.21 이상이 필요하다", e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(PUBLIC_KEY_PATH + " 가 ML-DSA-65 공개키가 아니다", e);
        }
    }

    private static boolean verifies(PublicKey key, byte[] payload, byte[] signature) {
        try {
            Signature verifier = Signature.getInstance("ML-DSA");
            verifier.initVerify(key);
            verifier.update(SIGNED_PREFIX);
            verifier.update(payload);
            return verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    private static String text(JsonNode body, String field) {
        JsonNode node = body.get(field);
        return node == null || !node.isTextual() ? null : node.textValue();
    }
}
