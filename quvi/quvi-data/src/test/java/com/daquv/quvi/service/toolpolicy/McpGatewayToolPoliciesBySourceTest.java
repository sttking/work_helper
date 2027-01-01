package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.mcp.McpToolEntry;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.agent.MainWiring;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — Tool Policy 목록을 출처 하나로 물으면, 전체 목록에서 그 출처의 줄만 고른 것과 같은 줄·같은
 * 정책·같은 기본값이 온다. quvi 자체 tool, 표면 줄, 정책만 남은 이름, 다른 MCP Server 의 tool 은 섞이지 않는다.
 */
class McpGatewayToolPoliciesBySourceTest {

    @Test
    void bySource_equalsTheFullListFilteredToThatSource() {
        RemoteMcpServer crm = server(1L, "crm");
        RemoteMcpServer erp = server(2L, "erp");
        McpToolRegistry registry = new McpToolRegistry(event -> { });
        registry.replaceServer(1L, Map.of("crm__read", new McpToolEntry(crm, "read", null),
                "crm__write", new McpToolEntry(crm, "write", null)));
        registry.replaceServer(2L, Map.of("erp__read", new McpToolEntry(erp, "read", null)));

        ToolPolicyService.Policy onlyAdmins =
                new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(), null);
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.read()).thenReturn(new ToolPolicyService.Document(false,
                Map.of("crm__write", onlyAdmins, "crm__gone", onlyAdmins)));
        ToolMainRepository tools = mock(ToolMainRepository.class);
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findVersionIdsByStatusIn(anyList())).thenReturn(List.of(10L));
        when(tools.findToolNamesByVersionIdInAndStatus(anyList(), any())).thenReturn(List.of("AskData"));
        McpGatewayService gateway = new McpGatewayService(policies, tools, versions, registry,
                mock(RemoteMcpServerRepository.class), mock(McpUserGrantRepository.class), everyToolOnTheAgent());

        McpGatewayService.ToolPolicies full = gateway.toolPolicies();
        McpGatewayService.ToolPolicies mine = gateway.toolPolicies("crm");

        assertThat(mine.defaultAllow()).isEqualTo(full.defaultAllow()).isFalse();
        assertThat(mine.tools()).isEqualTo(full.tools().stream().filter(t -> "crm".equals(t.source())).toList());
        assertThat(mine.tools()).extracting(McpGatewayService.ToolRow::name).containsExactly("crm__read", "crm__write");
        assertThat(gateway.toolPolicies("nobody").tools()).isEmpty();
    }

    private static RemoteMcpServer server(long id, String alias) {
        return RemoteMcpServer.builder().id(id).alias(alias).transport(McpTransport.HTTP)
                .endpoint("http://localhost/" + alias).enabled(true).build();
    }

    private static MainWiring everyToolOnTheAgent() {
        MainWiring wiring = mock(MainWiring.class);
        when(wiring.carriedOnAnyMain()).thenReturn(name -> true);
        return wiring;
    }
}
