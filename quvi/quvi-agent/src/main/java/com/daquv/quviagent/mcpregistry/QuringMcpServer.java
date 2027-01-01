package com.daquv.quviagent.mcpregistry;

import java.time.LocalDateTime;

import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.storedvalue.StoredValues;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** quring 에 등록한 MCP Server 한 줄 — 기본 키가 이름 하나를 가른다. */
@Entity
@Table(name = "quring_mcp_server")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringMcpServer extends InsertedRow<String> {

    @Id
    @Column(name = "server_nm", length = 64, nullable = false)
    private String name;

    @Column(name = "address", length = 1000, nullable = false)
    private String address;

    // 1·0 — BOOLEAN 은 DBMS 마다 다른 형이 된다.
    @Column(name = "asks_before_writes", nullable = false)
    private int asksBeforeWrites;

    @Column(name = "quring_issued", nullable = false)
    private int quringIssued;

    // quring 이 스스로 닿지 못해 사람의 PC 를 거쳐 등록한 서버.
    @Column(name = "reached_via_pc", nullable = false)
    private int reachedViaPc;

    @Column(name = "auth_mode", length = 32, nullable = false)
    @StoredCodes(value = {"OAUTH", "SHARED_HEADER", "PERSONAL_KEY", "SERVICE_TOKEN", "NONE"},
            unread = "그 서버에 붙지 않는다")
    private String authMode = McpAuthMode.OAUTH.name();

    @Column(name = "auth_header_name", length = 128)
    private String authHeaderName;

    @Column(name = "auth_header_prefix", length = 64)
    private String authHeaderPrefix;

    @Column(name = "auth_secret_enc", length = 4000)
    private String authSecretEnc;

    @Column(name = "oauth_client_id", length = 512)
    private String oauthClientId;

    @Column(name = "oauth_token_url", length = 1000)
    private String oauthTokenUrl;

    @Column(name = "oauth_scope", length = 512)
    private String oauthScope;

    @Column(name = "registered_by", length = 100, nullable = false)
    private String registeredBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "registered_at", nullable = false)
    private LocalDateTime registeredAt;

    @Builder
    QuringMcpServer(String name, String address, boolean asksBeforeWrites, boolean quringIssued, boolean reachedViaPc,
                    String authMode, String authHeaderName, String authHeaderPrefix, String authSecretEnc,
                    String oauthClientId, String oauthTokenUrl, String oauthScope,
                    String registeredBy, LocalDateTime registeredAt) {
        this.name = name;
        this.address = address;
        this.asksBeforeWrites = asksBeforeWrites ? 1 : 0;
        this.quringIssued = quringIssued ? 1 : 0;
        this.reachedViaPc = reachedViaPc ? 1 : 0;
        this.authMode = authMode == null || authMode.isBlank() ? McpAuthMode.OAUTH.name() : authMode;
        this.authHeaderName = authHeaderName;
        this.authHeaderPrefix = authHeaderPrefix;
        this.authSecretEnc = authSecretEnc;
        this.oauthClientId = oauthClientId;
        this.oauthTokenUrl = oauthTokenUrl;
        this.oauthScope = oauthScope;
        this.registeredBy = registeredBy;
        this.registeredAt = registeredAt;
    }

    boolean asksBeforeWrites() {
        return asksBeforeWrites != 0;
    }

    boolean quringIssued() {
        return quringIssued != 0;
    }

    boolean reachedViaPc() {
        return reachedViaPc != 0;
    }

    McpAuthMode authModeEnum() {
        return authMode == null || authMode.isBlank() ? McpAuthMode.OAUTH : StoredValues.read(McpAuthMode.class, authMode);
    }

    @Override
    public String getId() {
        return name;
    }
}
