package com.daquv.quvi.service.download;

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
 * 결과 파일 링크의 서명 — 링크는 대상 하나를 가리킬 뿐 권한이 아니다. 여는 사람은 로그인해야 하고, 무엇을 내줄지는 그
 * 사람의 권한으로 정한다. 서명도 검증도 quvi-data 만 한다.
 *
 * <p>키는 at-rest 키에서 용도를 붙여 파생한다 — 배포에 새 비밀을 더하지 않는다. at-rest 키가 없는 배포는
 * {@link McpOAuthSigningKey} 가 text_store 에 둔 키에서 파생한다 — {@link #TTL} 이 7일이라, 기동마다 새로 뽑으면 그 사이
 * 재기동·배포 한 번에 나간 링크가 모두 닫힌다.
 */
@Component
public class DownloadLinkSigner {

    // 로그인이 지키므로 새는 것보다 받는 사람이 늦게 여는 것이 기준이다 — 주말을 지나 열어도 받게.
    public static final Duration TTL = Duration.ofDays(7);

    public static final String KIND_ROWS = "rows";
    public static final String KIND_WORKSPACE = "workspace";
    public static final String KIND_NOTIFIED = "notified";

    private static final String HMAC = "HmacSHA256";
    // 용도 표지 — 같은 at-rest 키로 다른 서명을 만들 일이 생겨도 이 링크와 섞이지 않는다.
    private static final byte[] PURPOSE = "quvi-download-link-v1".getBytes(StandardCharsets.UTF_8);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    /**
     * 링크가 가리키는 대상. {@code rows} 는 응답 항목 하나의 행 파일({@code workflowId}·{@code index}·{@code format}),
     * {@code workspace} 는 {@code userId} 의 작업 공간({@code sessionId})에 있는 파일 하나({@code file})다. {@code notified} 는 알림에 실은 작업 공간 파일이다 —
     * 그 알림의 Universe({@code universeId}) 사람에게, 보낸 때의 그 파일({@code sizeBytes}·{@code modifiedAtMs})만 연다.
     *
     * <p>{@code reportId} 는 더 쓰지 않지만 뺄 수 없다 — 나간 링크의 payload 에 실려 있어, 칸이 없으면 읽는 쪽이 모르는 속성으로
     * 거절해 7일 안의 링크가 모두 닫힌다.
     */
    public record Claims(String kind, String workflowId, Integer index, String format, Long reportId,
                         String userId, String sessionId, String file, long expiresAt,
                         Long universeId, Long sizeBytes, Long modifiedAtMs) {
    }

    private final Supplier<byte[]> keySource;
    private final Clock clock;
    private volatile SecretKeySpec key;

    @Autowired
    public DownloadLinkSigner(@Value("${quvi.security.at-rest-key:}") String atRestKeyB64,
                              McpOAuthSigningKey deploymentKey) {
        // text_store 를 읽는 쪽은 처음 쓸 때까지 미룬다 — 기동 중에 DB 를 건드리지 않는다.
        this(() -> keyFrom(atRestKeyB64, deploymentKey), Clock.systemUTC());
    }

    public DownloadLinkSigner(byte[] key, Clock clock) {
        this(() -> key, clock);
    }

    private DownloadLinkSigner(Supplier<byte[]> keySource, Clock clock) {
        this.keySource = keySource;
        this.clock = clock;
    }

    public String rowsToken(String workflowId, int index, String format) {
        return sign(new Claims(KIND_ROWS, workflowId, index, format, null, null, null, null, expiry(), null, null, null));
    }

    public String workspaceToken(String userId, String sessionId, String file) {
        return sign(new Claims(KIND_WORKSPACE, null, null, null, null, userId, sessionId, file, expiry(), null, null, null));
    }

    /** @param modifiedAtMs 보낸 때의 수정 시각 — 그 뒤에 다시 쓴 파일은 이 링크로 열리지 않는다 */
    public String notifiedToken(Long universeId, String userId, String sessionId, String file, long sizeBytes,
                                long modifiedAtMs) {
        return sign(new Claims(KIND_NOTIFIED, null, null, null, null, userId, sessionId, file, expiry(), universeId,
                sizeBytes, modifiedAtMs));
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

    private long expiry() {
        return clock.millis() / 1000 + TTL.toSeconds();
    }

    // at-rest 키가 있으면 그 키에서 바로 파생한다 — 이미 나간 링크가 이 변경 뒤에도 열리게.
    private static byte[] keyFrom(String atRestKeyB64, McpOAuthSigningKey deploymentKey) {
        if (atRestKeyB64 == null || atRestKeyB64.isBlank()) {
            return deploymentKey.derive(new String(PURPOSE, StandardCharsets.UTF_8));
        }
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(atRestKeyB64.trim()), HMAC));
            return mac.doFinal(PURPOSE);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
