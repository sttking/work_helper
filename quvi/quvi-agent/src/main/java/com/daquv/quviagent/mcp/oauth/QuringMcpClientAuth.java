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
 * 끝나지 않은 동의 하나 — 두 꼴이 한 표에 산다. 동의 주소가 아직 열리지 않은 대기 줄({@code state} 가 {@link #TICKET_PREFIX} 로
 * 시작하고 client·verifier 가 없다)과, 인가 서버로 간 왕복의 줄({@code state} 가 그 왕복의 state, verifier 는 봉인). 어느 쪽이든
 * 지운 쪽만 이어 간다 — 지운 줄 수로 "한 번만" 을 가른다.
 */
@Entity
@Table(name = "quring_mcp_client_auth")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringMcpClientAuth extends InsertedRow<String> {

    static final String TICKET_PREFIX = "ticket-";

    @Id
    @Column(name = "state", length = 64, nullable = false)
    private String state;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "server_url", length = 512, nullable = false)
    private String serverUrl;

    @Column(name = "client_id", length = 2048)
    private String clientId;

    @Column(name = "code_verifier", length = 256)
    private String codeVerifier;

    // 동의를 물은 대화 — PC 를 거쳐야 닿는 서버의 동의만 갖는다. 인가 서버와의 왕복도 그 대화의 길을 탄다.
    @Column(name = "session_id", length = 255)
    private String sessionId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    QuringMcpClientAuth(String state, String userId, String serverUrl, String clientId, String codeVerifier,
                          String sessionId, LocalDateTime createdAt, LocalDateTime expiresAt) {
        this.state = state;
        this.userId = userId;
        this.serverUrl = serverUrl;
        this.clientId = clientId;
        this.codeVerifier = codeVerifier;
        this.sessionId = sessionId;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    @Override
    public String getId() {
        return state;
    }
}
