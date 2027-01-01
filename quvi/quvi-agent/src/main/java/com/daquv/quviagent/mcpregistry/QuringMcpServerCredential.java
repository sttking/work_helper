package com.daquv.quviagent.mcpregistry;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** PERSONAL_KEY 모드 MCP Server 에 대한 사용자별 API Key (AtRestCipher 봉인). */
@Entity
@Table(name = "quring_mcp_server_credential")
@IdClass(QuringMcpServerCredential.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringMcpServerCredential {

    @Id
    @Column(name = "server_nm", length = 64, nullable = false)
    private String serverName;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "secret_enc", length = 4000, nullable = false)
    private String secretEnc;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringMcpServerCredential(String serverName, String userId, String secretEnc, LocalDateTime updatedAt) {
        this.serverName = serverName;
        this.userId = userId;
        this.secretEnc = secretEnc;
        this.updatedAt = updatedAt;
    }

    void updateSecret(String secretEnc, LocalDateTime updatedAt) {
        this.secretEnc = secretEnc;
        this.updatedAt = updatedAt;
    }

    static class Key implements Serializable {
        private String serverName;
        private String userId;

        Key() {
        }

        Key(String serverName, String userId) {
            this.serverName = serverName;
            this.userId = userId;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Key other)) {
                return false;
            }
            return Objects.equals(serverName, other.serverName) && Objects.equals(userId, other.userId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(serverName, userId);
        }
    }
}
