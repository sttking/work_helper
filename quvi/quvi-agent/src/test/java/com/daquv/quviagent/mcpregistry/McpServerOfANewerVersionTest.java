package com.daquv.quviagent.mcpregistry;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.mcp.McpServer;

/**
 * invariant — an MCP Server registered with a way to authenticate that this version does not know is not attached, and
 * every other one still is.
 *
 * Rule: DL-I23
 */
@SpringBootTest
class McpServerOfANewerVersionTest {

    @Autowired
    private McpServers servers;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void anUnknownAuthModeLeavesOnlyThatServerOut() {
        add("later-known", "NONE");
        add("later-unknown", "LATER");
        try {
            assertThat(servers.attachable()).extracting(McpServer::name).contains("later-known").doesNotContain("later-unknown");
            assertThat(servers.preRegisteredOAuth("https://later-known.test/mcp")).isEmpty();
        } finally {
            jdbc.update("DELETE FROM quring_mcp_server WHERE server_nm LIKE 'later-%'");
        }
    }

    private void add(String name, String mode) {
        jdbc.update("INSERT INTO quring_mcp_server (server_nm, address, auth_mode, registered_by, registered_at)"
                + " VALUES (?, ?, ?, 'test', CURRENT_TIMESTAMP)", name, "https://" + name + ".test/mcp", mode);
    }
}
