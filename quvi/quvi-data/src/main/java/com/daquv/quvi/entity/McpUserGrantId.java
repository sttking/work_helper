package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link McpUserGrant} 복합 PK (user_id, mcp_server_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class McpUserGrantId implements Serializable {
    private String userId;
    private Long mcpServerId;
}
