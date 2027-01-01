package com.daquv.quvi.service.notification;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 알림 메일 끝의 [응답하기] 링크 — 그 알림의 근거 표 하나({@code workflowId}·{@code index})를 보이고, 받은 사람이 운영자에게
 * 신고하거나 그 알림을 낸 Conversation Trigger 에 기록을 남기는 화면을 연다.
 *
 * <p>링크만으로는 아무것도 열리지 않는다: 여는 사람은 로그인해야 하고, 그 알림의 Universe 사람이어야 한다(VOC-A5). 링크는 "그 알림을 받았다"는 증표이고, 신고자가 누구인지는 로그인이 정한다.
 *
 * <p>키는 at-rest 키에서 용도를 붙여 파생한다 — 결과 파일 링크와 같은 키로 서명해도 서로 섞이지 않는다. at-rest 키가 없는
 * 배포는 {@link McpOAuthSigningKey} 가 text_store 에 둔 키에서 파생한다. 기동마다 새로 뽑지 않는 것은 수명이 7일이라서다 —
 * 그 사이 재기동·배포가 한 번만 있어도 나간 링크가 모두 닫힌다.
 */
@Component
public class NotificationResponseLink {

    // 받는 사람이 주말을 지나 메일을 열어도 응답할 수 있게.
    public static final Duration TTL = Duration.ofDays(7);
    public static final String PATH = "/notification-response";

    private static final String HMAC = "HmacSHA256";
    private static final String PURPOSE = "quvi-notification-response-link-v1";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    /**
     * @param rows      알림에 실린 근거 표의 행 수. 이 필드가 생기기 전에 낸 링크면 null 이다
     * @param caller    알림을 부른 사람 — 근거 표는 이 사람의 권한으로 본 것이다
     * @param triggerId 기록을 남길 수 있는 Conversation Trigger — 받는 곳이 정해진 Trigger 의 turn 이 낸 알림이다. 아니면 null 이고,
     *                  그 링크로는 기록을 남기지 못한다
     * @param sentByTriggerId 그 알림을 낸 Trigger — 받는 곳을 agent 가 고르는 Trigger 도 든다(그래서 기록은 못 남겨도 신고는
     *                  Trigger 를 이름으로 밝힌다). 이 필드가 생기기 전에 낸 링크면 null 이다
     * @param sentAt    epoch 초
     */
    public record Claims(Long universeId, String workflowId, int index, Integer rows, String recipient, String caller,
                         String triggerId, long sentAt, long expiresAt, String sentByTriggerId) {

        /** 신고가 밝힐 Trigger — 새 칸이 비면(옛 링크) 기록 칸을 따른다. */
        public String reportedTriggerId() {
            return sentByTriggerId != null ? sentByTriggerId : triggerId;
        }

        /**
         * 알림 한 배달(받는 곳·근거 표·보낸 시각)의 key — 보낼 때 여는 QuFeed Issue 와 그 배달의 응답이 이 값 하나로 같은 Issue 를 찾는다.
         * 함정: 꼴을 바꾸면 이미 열린 QuFeed Issue 를 응답이 찾지 못해 새 Issue 를 하나 더 연다.
         */
        public String notificationKey() {
            return workflowId + ":" + index + ":" + sentAt + ":" + recipient;
        }
    }

    private final Supplier<byte[]> keySource;
    private final Clock clock;
    private final String baseUrl;
    private volatile SecretKeySpec key;

    @Autowired
    public NotificationResponseLink(@Value("${quvi.security.at-rest-key:}") String atRestKeyB64,
                                  PublicBaseUrl publicBaseUrl,
                                  McpOAuthSigningKey deploymentKey) {
        // text_store 를 읽는 쪽은 처음 쓸 때까지 미룬다 — 기동 중에 DB 를 건드리지 않는다.
        this(() -> keyFrom(atRestKeyB64, deploymentKey), Clock.systemUTC(), publicBaseUrl);
    }

    public NotificationResponseLink(byte[] key, Clock clock, PublicBaseUrl publicBaseUrl) {
        this(() -> key, clock, publicBaseUrl);
    }

    private NotificationResponseLink(Supplier<byte[]> keySource, Clock clock, PublicBaseUrl publicBaseUrl) {
        this.keySource = keySource;
        this.clock = clock;
        this.baseUrl = publicBaseUrl.value();
    }

    /** @param triggerId null 허용 — 기록을 남길 수 있는 Trigger 의 turn 이 낸 알림이 아니다 */
    public String url(Long universeId, String workflowId, int index, int rows, String recipient, String caller,
                      String triggerId) {
        return url(universeId, workflowId, index, rows, recipient, caller, triggerId, triggerId);
    }

    /** @param sentByTriggerId null 허용 — Trigger 의 turn 이 낸 알림이 아니다 */
    public String url(Long universeId, String workflowId, int index, int rows, String recipient, String caller,
                      String triggerId, String sentByTriggerId) {
        return url(claims(universeId, workflowId, index, rows, recipient, caller, triggerId, sentByTriggerId));
    }

    /** 지금 보내는 배달의 대상 — 서명하지 않는다. 같은 값으로 {@link #url(Claims)} 를 내야 링크와 key 가 같은 보낸 시각을 든다. */
    public Claims claims(Long universeId, String workflowId, int index, int rows, String recipient, String caller,
                         String triggerId, String sentByTriggerId) {
        long now = clock.millis() / 1000;
        return new Claims(universeId, workflowId, index, rows, recipient, caller, triggerId, now, now + TTL.toSeconds(),
                sentByTriggerId);
    }

    public String url(Claims claims) {
        return baseUrl + PATH + "?t=" + sign(claims);
    }

    /** 서명이 맞고 만료 전이면 그 대상. 아니면 empty — 어느 쪽인지 밖에 알리지 않는다. */
    public Optional<Claims> verify(String token) {
        if (token == null) {
            return Optional.empty();
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot == token.length() - 1) {
            return Optional.empty();
        }
        String payload = token.substring(0, dot);
        byte[] given;
        try {
            given = B64D.decode(token.substring(dot + 1));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(mac(payload), given)) {
            return Optional.empty();
        }
        Claims claims;
        try {
            claims = JsonMappers.DEFAULT.readValue(B64D.decode(payload), Claims.class);
        } catch (Exception e) {
            return Optional.empty();
        }
        return clock.millis() / 1000 < claims.expiresAt() ? Optional.of(claims) : Optional.empty();
    }

    private String sign(Claims claims) {
        String payload;
        try {
            payload = B64.encodeToString(JsonMappers.DEFAULT.writeValueAsBytes(claims));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return payload + "." + B64.encodeToString(mac(payload));
    }

    private byte[] mac(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key());
            return mac.doFinal(payload.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private SecretKeySpec key() {
        SecretKeySpec k = key;
        if (k == null) {
            synchronized (this) {
                if (key == null) {
                    key = new SecretKeySpec(keySource.get(), HMAC);
                }
                k = key;
            }
        }
        return k;
    }

    // at-rest 키가 있으면 그 키에서 바로 파생한다 — 이미 나간 링크가 이 변경 뒤에도 열리게.
    private static byte[] keyFrom(String atRestKeyB64, McpOAuthSigningKey deploymentKey) {
        if (atRestKeyB64 == null || atRestKeyB64.isBlank()) {
            return deploymentKey.derive(PURPOSE);
        }
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(atRestKeyB64.trim()), HMAC));
            return mac.doFinal(PURPOSE.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
