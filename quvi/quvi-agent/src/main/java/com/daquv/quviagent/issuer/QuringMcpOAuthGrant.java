package com.daquv.quviagent.issuer;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 살아 있는 grant(사람 × 클라이언트) — {@code refreshJti} 가 지금 유효한 refresh token 하나다. */
@Entity
@Table(name = "quring_mcp_oauth_grant")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringMcpOAuthGrant extends InsertedRow<String> {

    @Id
    @Column(name = "grant_id", length = 36, nullable = false)
    private String grantId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "refresh_jti", length = 36, nullable = false)
    private String refreshJti;

    // 이 열이 생기기 전의 grant 는 셋 다 비어 있다.
    @Column(name = "client_nm", length = 200)
    private String clientNm;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    QuringMcpOAuthGrant(String grantId, String userId, String refreshJti, String clientNm, LocalDateTime createdAt) {
        this.grantId = grantId;
        this.userId = userId;
        this.refreshJti = refreshJti;
        this.clientNm = clientNm;
        this.createdAt = createdAt;
    }

    @Override
    public String getId() {
        return grantId;
    }
}
