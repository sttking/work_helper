package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — every path of the MCP server is the one door (ONE), which names no path or server of its own, serves
 * both halves, and hands each tool to its half's policies.
 *
 * Rule: MSF-OD1, MSF-OD3
 */
class McpSurfaceDoorTest {

    @Test
    void everyPathIsTheOneDoor_andAnyOtherPathIsNone() {
        for (String path : List.of(McpServer.ENDPOINT_DATA, McpServer.ENDPOINT_LEGACY)) {
            assertThat(McpServer.surfaceOf(request(path))).contains(McpSurface.ONE);
        }
        assertThat(McpServer.surfaceOf(request("/mcp/oauth/token"))).isEmpty();
    }

    @Test
    void oneServesBothHalves_andEachToolFollowsItsHalf() {
        assertThat(McpSurface.ONE.servesData()).isTrue();
        assertThat(McpSurface.ONE.servesOperations()).isTrue();
        assertThat(McpSurface.ONE.isBranchScoped()).isTrue();
        assertThat(McpSurface.ONE.halfOf(true)).isEqualTo(McpSurface.BOT);
        assertThat(McpSurface.ONE.halfOf(false)).isEqualTo(McpSurface.DATA);
        assertThat(McpSurface.BOT.halfOf(false)).isEqualTo(McpSurface.BOT);
        assertThat(McpSurface.DATA.halfOf(true)).isEqualTo(McpSurface.DATA);
        assertThat(McpSurface.BOT.servesData()).isFalse();
        assertThat(McpSurface.DATA.servesOperations()).isFalse();
    }

    @Test
    void oneNamesTheOperationsSkillInItsInstructions_andTheDataSurfaceDoesNot() {
        assertThat(McpServer.instructionsOf(McpSurface.ONE)).startsWith(McpServer.INSTRUCTIONS_DATA)
                .contains(McpServer.QUVIBOT_SKILL);
        assertThat(McpServer.instructionsOf(McpSurface.DATA)).doesNotContain(McpServer.QUVIBOT_SKILL);
    }

    private static MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        return request;
    }
}
