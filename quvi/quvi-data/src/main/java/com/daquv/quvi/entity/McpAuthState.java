package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * consent bootstrap 의 pending state — authorization-code 흐름에서 {@code authorize}→{@code callback}
 * 사이를 잇는다. 단기 TTL. HA 에서 두 호출이 다른 인스턴스로 가도 되도록 DB 에 둔다(in-memory 아님).
 *
 * <p>{@code state} 는 CSRF 방지 난수이자 callback 바인딩 키. {@code codeVerifier} 는 PKCE(S256).
 */
@Entity
@Table(name = "quvi_mcp_auth_state")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class McpAuthState {

    @Id
    @Column(name = "state", length = 128, nullable = false)
    private String state;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "mcp_server_id", nullable = false)
    private Long mcpServerId;

    @Column(name = "code_verifier", length = 255, nullable = false)
    private String codeVerifier;

    @Column(name = "redirect_uri", length = 512, nullable = false)
    private String redirectUri;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    public boolean expired() {
        return expiresAt == null || expiresAt.isBefore(LocalDateTime.now());
    }
}
