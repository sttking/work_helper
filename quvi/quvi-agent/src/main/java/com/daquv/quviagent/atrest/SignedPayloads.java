package com.daquv.quviagent.atrest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 서버만 만들 수 있는 짧은 글자 — {@code <prefix>.<base64url(JSON)>.<base64url(HMAC)>}. 용도마다 다른 키(배포 비밀에서 용도
 * 이름으로 갈라 낸 것)로 서명하므로 한 용도의 글자가 다른 용도에서 받아들여지지 않는다. 본문은 서명될 뿐 가려지지 않는다 — 비밀을
 * 싣지 않는다.
 *
 * <p>계약: {@code exp}(epoch 초)를 늘 싣고, 지났거나 서명이 틀리면 비어 있다 — 왜인지는 말하지 않는다.
 */
@Component
public class SignedPayloads {

    private final DeploymentSecrets secrets;
    private final Clock clock;

    @Autowired
    SignedPayloads(DeploymentSecrets secrets) {
        this(secrets, Clock.systemUTC());
    }

    public SignedPayloads(DeploymentSecrets secrets, Clock clock) {
        this.secrets = secrets;
        this.clock = clock;
    }

    /** @param ttlSeconds 0 이면 만료가 없다(서명된 client id 처럼 내용 자체가 값인 것) */
    public String sign(String purpose, ObjectNode body, long ttlSeconds) {
        ObjectNode copy = body.deepCopy();
        copy.put("exp", ttlSeconds == 0 ? 0 : clock.millis() / 1000 + ttlSeconds);
        String payload = b64(copy.toString().getBytes(StandardCharsets.UTF_8));
        return purpose + "." + payload + "." + b64(mac(purpose, payload));
    }

    public Optional<JsonNode> verify(String purpose, String token) {
        return signedBody(purpose, token).filter(body -> {
            long exp = body.path("exp").asLong(-1);
            return exp == 0 || exp > 0 && exp >= clock.millis() / 1000;
        });
    }

    /** 서명만 맞으면 지난 것의 본문도 준다 — 거절을 누구의 것으로 기록할지 정할 때만 쓰고, 자격으로 받지 않는다. */
    public Optional<JsonNode> signedBody(String purpose, String token) {
        if (token == null || token.length() > 8192 || !token.startsWith(purpose + ".")) {
            return Optional.empty();
        }
        String rest = token.substring(purpose.length() + 1);
        int dot = rest.indexOf('.');
        if (dot < 0) {
            return Optional.empty();
        }
        String payload = rest.substring(0, dot);
        byte[] given;
        try {
            given = Base64.getUrlDecoder().decode(rest.substring(dot + 1));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(mac(purpose, payload), given)) {
            return Optional.empty();
        }
        try {
            return Optional.of(JsonMappers.DEFAULT.readTree(Base64.getUrlDecoder().decode(payload)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private byte[] mac(String purpose, String payload) {
        return DeploymentSecrets.hmac(secrets.derive(DeploymentSecrets.MAC_ROOT, "signed-payload:" + purpose),
                payload.getBytes(StandardCharsets.US_ASCII));
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
