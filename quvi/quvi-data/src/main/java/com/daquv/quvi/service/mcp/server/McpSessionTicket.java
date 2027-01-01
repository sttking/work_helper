package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;

/**
 * {@code Mcp-Session-Id} 의 겉모양 — session 을 다시 세우는 데 드는 것을 담아 서명한 문자열이다. 그 session 을 연 적 없는 instance 도
 * 이것으로 같은 연결을 이어 받는다: 배포가 instance 를 바꿔 끼우거나 하나가 죽어도 client 는 다시 {@code initialize} 하지 않는다.
 *
 * <p>계약: 이것은 자격이 아니다 — 받는 쪽은 매 요청의 token 이 세운 사람이 {@link Ticket#isOf 이 session 의 사람}인지 본다. 사람은
 * id 가 아니라 그 해시로 싣는다(client 의 log 에 남는 값이다).
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
class McpSessionTicket {

    static final String PREFIX = "qs1.";
    private static final int TAG_BYTES = 16;

    private final McpSignedEnvelope envelope;

    McpSessionTicket(McpOAuthSigningKey signingKey) {
        this.envelope = new McpSignedEnvelope(signingKey, "quvi-mcp-session-v1", TAG_BYTES);
    }

    /** @param branchNamed 그 연결의 URL 이 부른 Branch 의 이름 그대로 — main 이면 null */
    record Ticket(String sessionId, McpSurface surface, String userHash, Long universeId, String branchNamed,
                  String protocolVersion, McpSession.ClientInfo clientInfo, long createdAtMs) {

        boolean isOf(String userId) {
            return userId != null && userHash.equals(hashOf(userId));
        }
    }

    String issue(McpSession session) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("i", session.getSessionId());
        body.put("s", session.getSurface().name());
        body.put("u", hashOf(session.getUserId()));
        body.put("g", session.getUniverseId());
        body.put("b", session.getReadBranchNamed());
        body.put("v", session.getNegotiatedProtocolVersion());
        if (session.getClientInfo() != null) {
            body.put("n", session.getClientInfo().name());
            body.put("w", session.getClientInfo().version());
        }
        body.put("t", session.getCreatedAtMs());
        return PREFIX + envelope.seal(Base64.getUrlEncoder().withoutPadding()
                .encodeToString(body.toString().getBytes(StandardCharsets.UTF_8)));
    }

    /** 서명이 맞지 않거나 이 모양이 아니면 empty. */
    Optional<Ticket> open(String wireId) {
        if (wireId == null || !wireId.startsWith(PREFIX)) {
            return Optional.empty();
        }
        return envelope.open(wireId.substring(PREFIX.length())).flatMap(McpSessionTicket::read);
    }

    private static Optional<Ticket> read(String encodedBody) {
        try {
            JsonNode b = JsonMappers.DEFAULT.readTree(Base64.getUrlDecoder().decode(encodedBody));
            String name = b.path("n").asText(null);
            String version = b.path("w").asText(null);
            return Optional.of(new Ticket(b.path("i").asText(), McpSurface.valueOf(b.path("s").asText()),
                    b.path("u").asText(), b.hasNonNull("g") ? b.path("g").asLong() : null, b.path("b").asText(null),
                    b.path("v").asText(null),
                    name == null && version == null ? null : new McpSession.ClientInfo(name, version),
                    b.path("t").asLong()));
        } catch (IOException | IllegalArgumentException e) {
            // 서명은 맞는데 읽지 못한다 — 표면 이름이 바뀐 다른 버전이 낸 것이다. 모르는 session 으로 두면 client 가 새로 연다.
            return Optional.empty();
        }
    }

    private static String hashOf(String userId) {
        try {
            byte[] full = MessageDigest.getInstance("SHA-256").digest(String.valueOf(userId).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(full, 12));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
