package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — a screen finds the data tools it calls by the role the server marks them with, so a role names one tool,
 * never reads as a tool's own name, and has the shape no tool name has.
 *
 * Rule: MSF-SC1
 */
class McpToolRolesTest {

    @Test
    void everyRoleNamesOneToolAndNeverReadsAsAToolName() {
        assertThat(new HashSet<>(McpToolRoles.all().values())).hasSize(McpToolRoles.all().size());
        McpToolRoles.all().forEach((tool, role) -> {
            assertThat(role).as(tool).matches("[a-z]+(?:[.-][a-z]+)*");
            assertThat(McpToolRoles.all().keySet()).as(role).noneMatch(role::equalsIgnoreCase);
        });
    }

    @Test
    void theToolsAScreenCallsAreMarked() {
        assertThat(McpToolRoles.of("ExecuteSql")).isEqualTo("sql.execute");
        assertThat(McpToolRoles.of("ListTables")).isEqualTo("tables.list");
        assertThat(McpToolRoles.of(McpSavedSqlTools.SAVE)).isEqualTo("saved-sql.save");
        assertThat(McpToolRoles.of("AskData")).isNull();
    }
}
