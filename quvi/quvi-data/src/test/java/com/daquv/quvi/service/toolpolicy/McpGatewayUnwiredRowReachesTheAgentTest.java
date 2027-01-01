package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.agent.tool.settings.McpGatewayToolPoliciesSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.agent.MainWiring;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — an operator-surface tool that the agent's Node on no Universe's main carries is marked as offered to no
 * one in what the agent reads of the Tool Policies, as on the MCP Gateway screen, so the agent does not tell the operator it
 * is offered.
 *
 * Rule: MSF-ID13
 */
class McpGatewayUnwiredRowReachesTheAgentTest {

    private static final String UNWIRED = "ListContexts";
    private static final String BOT = McpSurface.BOT.getServerName() + ToolPolicyService.SURFACE_SEPARATOR;
    private static final String DATA = McpSurface.DATA.getServerName() + ToolPolicyService.SURFACE_SEPARATOR;

    @Test
    void getSettingsRowsCarryUnwired() {
        McpGatewayToolPoliciesSettingArea area = new McpGatewayToolPoliciesSettingArea(gateway());

        List<Map<String, Object>> rows = rows(area);

        assertThat(row(rows, BOT + UNWIRED)).containsEntry("unwired", true).containsEntry("policy", null);
        assertThat(row(rows, BOT + "ReadResources")).containsEntry("unwired", false);
        assertThat(row(rows, DATA + "ListTables")).containsEntry("unwired", false);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(McpGatewayToolPoliciesSettingArea area) {
        Map<String, Object> value = (Map<String, Object>) area.read(new SettingScope("admin", 1L, 1L));
        return (List<Map<String, Object>>) value.get("tools");
    }

    private static Map<String, Object> row(List<Map<String, Object>> rows, String id) {
        return rows.stream().filter(r -> id.equals(r.get("id"))).findFirst().orElseThrow();
    }

    private static McpGatewayService gateway() {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.read()).thenReturn(new ToolPolicyService.Document(true, Map.of()));
        MainWiring wiring = mock(MainWiring.class);
        when(wiring.carriedOnAnyMain()).thenReturn(name -> !UNWIRED.equalsIgnoreCase(name));
        return new McpGatewayService(policies, mock(ToolMainRepository.class), mock(LayerVersionRepository.class),
                mock(McpToolRegistry.class), mock(RemoteMcpServerRepository.class), mock(McpUserGrantRepository.class),
                wiring);
    }
}
