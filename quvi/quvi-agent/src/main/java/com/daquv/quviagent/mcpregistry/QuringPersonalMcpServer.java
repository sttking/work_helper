package com.daquv.quviagent.mcpregistry;

import java.io.Serializable;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.Objects;

import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 사람이 자기 대화에만 쓰려고 등록한 MCP Server 하나. 이름은 {@code my_} 를 뗀 것이다. */
@Entity
@Table(name = "quring_personal_mcp_server")
@IdClass(QuringPersonalMcpServer.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringPersonalMcpServer extends InsertedRow<QuringPersonalMcpServer.Key> {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "server_nm", length = 64, nullable = false)
    private String serverName;

    @Column(name = "address", length = 500, nullable = false)
    private String address;

    @Column(name = "sign_in", length = 32, nullable = false)
    @StoredCodes(value = {"OAUTH", "PERSONAL_KEY", "NONE"}, unread = "그 서버에 붙지 않는다")
    private String signIn;

    // 키로 붙는 서버만 있다.
    @Column(name = "secret_enc", length = 4000)
    private String secretEnc;

    @Column(name = "registered_at", nullable = false)
    private LocalDateTime registeredAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    QuringPersonalMcpServer(String userId, String serverName, String address, McpAuthMode signIn, String secretEnc,
                            LocalDateTime at) {
        this.userId = userId;
        this.serverName = serverName;
        this.address = address;
        this.signIn = signIn.name();
        this.secretEnc = secretEnc;
        this.registeredAt = at;
        this.updatedAt = at;
    }

    @Override
    public Key getId() {
        return new Key(userId, serverName);
    }

    URI url() {
        return URI.create(address);
    }

    McpAuthMode mode() {
        return switch (signIn) {
            case "OAUTH" -> McpAuthMode.OAUTH;
            case "PERSONAL_KEY" -> McpAuthMode.PERSONAL_KEY;
            case "NONE" -> McpAuthMode.NONE;
            default -> McpAuthMode.UNREAD;
        };
    }

    static class Key implements Serializable {
        private String userId;
        private String serverName;

        Key() {
        }

        Key(String userId, String serverName) {
            this.userId = userId;
            this.serverName = serverName;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key other && Objects.equals(userId, other.userId) && Objects.equals(serverName, other.serverName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, serverName);
        }
    }
}
