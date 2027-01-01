package com.daquv.quvi.entity;

import com.daquv.quvi.service.atrest.SecretCipher;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * per-user OAuth grant — (사용자 × MCP Server) 당 1개. "질문한 사용자로서" 외부 도구를 호출할 토큰 보관.
 *
 * <p>{@code refreshTokenEnc}·{@code accessTokenEnc} 는 {@code SecretCipher}(AES-GCM)로 암호화된 token 이다 —
 * 단수명 캐시인 access token 도 만료 전까지는 사용자를 대신하는 bearer 라 같은 경로를 탄다.
 * {@code accessTokenEnc} 는 {@code accessExpiresAt} 지나면 refresh 로 재발급.
 * (무음/Tier 3 도 결국 이 grant 를 채운다.)
 */
@Entity
@Table(name = "quvi_mcp_user_grant")
@IdClass(McpUserGrantId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class McpUserGrant {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "mcp_server_id", nullable = false)
    private Long mcpServerId;

    @Column(name = "refresh_token_enc", length = 4000)
    private String refreshTokenEnc;

    @Column(name = "access_token", length = 4000)
    private String accessTokenEnc;

    @Column(name = "access_expires_at")
    private LocalDateTime accessExpiresAt;

    @Column(name = "scopes", length = 2000)
    private String scopes;

    @Column(name = "resource", length = 512)
    private String resource;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** access token 이 살아있나(만료 60초 여유). */
    public boolean accessTokenValid() {
        return accessTokenEnc != null && !accessTokenEnc.isBlank()
                && accessExpiresAt != null
                && accessExpiresAt.isAfter(LocalDateTime.now().plusSeconds(60));
    }
}
