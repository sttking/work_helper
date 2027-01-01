package com.daquv.quviagent.mcp.oauth;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 한 사람이 한 MCP 서버의 인가 서버에서 받은 grant — 줄이 있으면 그 사람의 이름으로 그 서버를 부를 수 있다. 두 토큰은 봉인돼 있다.
 * {@code clientId} 는 이 grant 를 받은 client 다: refresh 는 그 client 로만 돈다. {@code createdAt} 은 사람이 마지막으로 동의한 때다.
 */
@Entity
@Table(name = "quring_mcp_client_grant")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringMcpClientGrant extends InsertedRow<String> {

    @Id
    @Column(name = "grant_id", length = 36, nullable = false)
    private String grantId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "server_url", length = 512, nullable = false)
    private String serverUrl;

    @Column(name = "client_id", length = 2048, nullable = false)
    private String clientId;

    @Column(name = "access_token", length = 4000)
    private String accessToken;

    @Column(name = "access_expires_at")
    private LocalDateTime accessExpiresAt;

    @Column(name = "refresh_token", length = 4000)
    private String refreshToken;

    @Column(name = "scopes", length = 2000)
    private String scopes;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringMcpClientGrant(String grantId, String userId, String serverUrl, String clientId, String accessToken,
                           LocalDateTime accessExpiresAt, String refreshToken, String scopes, LocalDateTime now) {
        this.grantId = grantId;
        this.userId = userId;
        this.serverUrl = serverUrl;
        this.clientId = clientId;
        this.accessToken = accessToken;
        this.accessExpiresAt = accessExpiresAt;
        this.refreshToken = refreshToken;
        this.scopes = scopes;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @Override
    public String getId() {
        return grantId;
    }
}
