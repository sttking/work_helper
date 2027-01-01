package com.daquv.quviagent.mcpregistry;

import com.daquv.quviagent.support.Ids;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 등록한 MCP Server 가 알린 scope 하나 — {@code scopeCd} 는 서버가 알린 그대로이고 Permission 의 이름은 {@link ServerScopes} 가 정한다. 고치지 않는다. */
@Entity
@Table(name = "quring_mcp_server_scope")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringMcpServerScope extends InsertedRow<Long> {

    @Id
    @Column(name = "mcp_server_scope_id", nullable = false)
    private Long mcpServerScopeId;

    @Column(name = "server_nm", length = 64, nullable = false)
    private String serverName;

    @Column(name = "scope_cd", length = 100, nullable = false)
    private String scopeCd;

    @Builder
    QuringMcpServerScope(String serverName, String scopeCd) {
        this.mcpServerScopeId = Ids.newLong();
        this.serverName = serverName;
        this.scopeCd = scopeCd;
    }

    @Override
    public Long getId() {
        return mcpServerScopeId;
    }
}
