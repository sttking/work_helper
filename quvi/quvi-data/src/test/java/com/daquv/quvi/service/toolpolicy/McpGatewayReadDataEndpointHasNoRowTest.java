package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agent.MainWiring;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.server.McpSurface;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP Gateway has a Tool Policy row for each tool of the data surface that has a policy of its own and
 * none for {@code ReadDataEndpoint}, whose policy is {@code CallDataEndpoint}'s: a row for it would take a policy that no
 * call reads.
 *
 * Rule: MSF-IR12
 */
class McpGatewayReadDataEndpointHasNoRowTest {

    @Test
    void theRosterHoldsCallDataEndpointAndNoRowForTheReadThatFollowsIt() {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.read()).thenReturn(new ToolPolicyService.Document(true, Map.of()));
        MainWiring wiring = mock(MainWiring.class);
        when(wiring.carriedOnAnyMain()).thenReturn(name -> true);
        McpGatewayService gateway = new McpGatewayService(policies, mock(ToolMainRepository.class),
                mock(LayerVersionRepository.class), mock(McpToolRegistry.class), mock(RemoteMcpServerRepository.class),
                mock(McpUserGrantRepository.class), wiring);
        String prefix = McpSurface.DATA.getServerName() + ToolPolicyService.SURFACE_SEPARATOR;

        List<String> rows = gateway.toolPolicies().tools().stream().map(McpGatewayService.ToolRow::name)
                .filter(name -> name.startsWith(prefix)).map(name -> name.substring(prefix.length())).toList();

        assertThat(rows).contains("CallDataEndpoint", "ListDataEndpoints").doesNotContain("ReadDataEndpoint");
    }
}
