package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * MCP authorization server 가 내는 값의 서명 — access·refresh token, authorization code, 등록한 client id.
 *
 * <p>모양은 {@code qvo.<payload>.<sig>} 이다. 앞의 {@code qvo.} 가 API key({@code uuid.exp.installationId.sig})와
 * 가르는 표지라, 같은 {@code Authorization: Bearer} 자리에 와도 어느 인증 전략의 것인지 문자열만 보고 안다.
 *
 * <p>서명이 맞아도 그대로 믿지 않는다 — refresh 와 access 는 {@link McpOAuthGrantStore} 의 권한이 살아 있을 때만,
 * code 는 한 번만 쓰인다. 서명은 "quvi 가 냈다" 만 말한다.
 */
@Slf4j
@Component
public class McpOAuthTokens {

    public static final String PREFIX = "qvo.";

    public static final String KIND_ACCESS = "access";
    public static final String KIND_REFRESH = "refresh";
    public static final String KIND_CODE = "code";
    public static final String KIND_CLIENT = "client";

    private static final String HMAC = "HmacSHA256";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    /**
     * 서명된 내용. 종류마다 쓰는 칸이 다르고 나머지는 null 이다 — access·refresh 는 {@code sub}·{@code clientId}·
     * {@code resource}·{@code grantId}, code 는 거기에 {@code redirectUri}·{@code codeChallenge}, client 는
     * {@code clientName}·{@code redirectUris}. {@code exp} 가 0 이면 만료가 없다(client id).
     *
     * <p>{@code attrs} 는 동의할 때 그 사람에게 실려 있던 권한 속성({@code X-Quvi-User-Attributes} 값 그대로)이다 — MCP 호출은
     * 그 사람의 로그인을 거치지 않으므로 Access Rule 이 읽을 값을 token 이 들고 온다. 서명 안에 있어 client 가 바꾸지 못한다.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Claims(String kind, String sub, String clientId, String resource, String grantId,
                         String redirectUri, String codeChallenge, String clientName, List<String> redirectUris,
                         String attrs, String jti, long iat, long exp) {

        // 칸 아홉이 String 이라 생성자를 자리로 부르면 clientId·resource·grantId 가 바뀌어도 컴파일되고 서명도 맞는다 —
        // 만드는 쪽은 종류별 factory 를 쓴다. 생성자는 Jackson 이 읽을 때의 것이다.

        public static Claims access(String sub, String clientId, String resource, String grantId, String attrs,
                                    String jti, long iat, long exp) {
            return new Claims(KIND_ACCESS, sub, clientId, resource, grantId, null, null, null, null, attrs, jti, iat,
                    exp);
        }

        public static Claims refresh(String sub, String clientId, String resource, String grantId, String jti,
                                     long iat, long exp) {
            return new Claims(KIND_REFRESH, sub, clientId, resource, grantId, null, null, null, null, null, jti, iat,
                    exp);
        }

        public static Claims code(String sub, String clientId, String resource, String redirectUri,
                                  String codeChallenge, String clientName, String attrs, String jti, long iat,
                                  long exp) {
            return new Claims(KIND_CODE, sub, clientId, resource, null, redirectUri, codeChallenge, clientName, null,
                    attrs, jti, iat, exp);
        }

        public static Claims client(String clientName, List<String> redirectUris, String jti, long iat) {
            return new Claims(KIND_CLIENT, null, null, null, null, null, null, clientName, redirectUris, null, jti,
                    iat, 0);
        }
    }

    private final McpOAuthSigningKey signingKey;
    private final Clock clock;

    @Autowired
    public McpOAuthTokens(McpOAuthSigningKey signingKey) {
        this(signingKey, Clock.systemUTC());
    }

    McpOAuthTokens(McpOAuthSigningKey signingKey, Clock clock) {
        this.signingKey = signingKey;
        this.clock = clock;
    }

    public long now() {
        return clock.millis() / 1000;
    }

    public static boolean looksLikeOurs(String token) {
        return token != null && token.startsWith(PREFIX);
    }

    public String sign(Claims claims) {
        String payload;
        try {
            payload = B64.encodeToString(JsonMappers.DEFAULT.writeValueAsBytes(claims));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return PREFIX + payload + "." + B64.encodeToString(mac(payload));
    }

    /** 서명이 맞고, 종류가 {@code kind} 이고, 만료 전이면 그 내용. 아니면 empty — 어느 쪽인지 밖에 알리지 않는다. */
    public Optional<Claims> verify(String token, String kind) {
        if (!looksLikeOurs(token)) {
            return Optional.empty();
        }
        String body = token.substring(PREFIX.length());
        int dot = body.indexOf('.');
        if (dot <= 0 || dot == body.length() - 1) {
            return Optional.empty();
        }
        String payload = body.substring(0, dot);
        byte[] given;
        try {
            given = B64D.decode(body.substring(dot + 1));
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
        if (!kind.equals(claims.kind())) {
            return Optional.empty();
        }
        if (claims.exp() != 0 && now() >= claims.exp()) {
            return Optional.empty();
        }
        return Optional.of(claims);
    }

    private byte[] mac(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(signingKey.key(), HMAC));
            return mac.doFinal(payload.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
